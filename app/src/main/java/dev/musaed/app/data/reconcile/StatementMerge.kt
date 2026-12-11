package dev.musaed.app.data.reconcile

/**
 * Two statements of the same account, joined into one month.
 *
 * Why this exists: a bank prints a statement in chunks, and a busy month does not fit in one. Each
 * document repeats the movements the other one already printed, so concatenating them double counts
 * every shared row and a plain dedupe cannot say which copy to keep or whether the join is real.
 *
 * The running balance answers both. Every row prints the balance after it, so a row's predecessor
 * is the row whose balance equals this row's balance minus this row's amount. The merge walks that
 * chain from the newest movement down, taking whichever document still has the next row, and drops a
 * row that has already been seen with the same date, amount and balance. Two rows that print the
 * same balance after the same amount on the same day are the same movement; anything else is a
 * different one, however similar it looks.
 *
 * The result says what it did: how many documents, how many rows were repeats, and how many times
 * the balance did not follow from the row above. A join that cannot prove its continuity is not a
 * merge, it is a concatenation with a nicer name, so the count of breaks is the proof.
 */
object StatementMerge {

    /** What the merge did, kept separate from the table so the report can state it. */
    data class Report(
        val documents: Int,
        val rowsRead: Int,
        val repeatsDropped: Int,
        val rows: Int,
        val chainBreaks: Int,
        val accounts: List<String>
    ) {
        val joined: Boolean get() = documents > 1
        val sameAccount: Boolean get() = accounts.size <= 1
    }

    data class Result(val table: StatementTable, val report: Report)

    /**
     * Merges the documents in the order they were given. The first one decides nothing except the
     * order of equally old rows; the chain decides the rest.
     */
    fun merge(documents: List<StatementTable>): Result {
        val usable = documents.filter { it.rows.isNotEmpty() }
        if (usable.isEmpty()) {
            return Result(documents.firstOrNull() ?: emptyStatement(), Report(0, 0, 0, 0, 0, emptyList()))
        }
        if (usable.size == 1) {
            val only = usable.first()
            return Result(
                only,
                Report(
                    documents = 1,
                    rowsRead = only.rows.size,
                    repeatsDropped = 0,
                    rows = only.rows.size,
                    chainBreaks = only.chainBreaks,
                    accounts = listOfNotNull(only.account)
                )
            )
        }

        val rowsRead = usable.sumOf { it.rows.size }
        val seen = HashSet<String>()
        var repeats = 0
        val queues = usable.map { document ->
            document.rows.filter { row ->
                if (seen.add(identity(row))) true else { repeats += 1; false }
            }.toMutableList()
        }

        val merged = ArrayList<StatementRow>(rowsRead - repeats)
        var breaks = 0
        var current: StatementRow? = null

        while (queues.any { it.isNotEmpty() }) {
            val expected = current?.let { Money.cents(it.balance) - Money.cents(it.amount) }
            val heads = queues.withIndex().mapNotNull { (queue, rows) ->
                rows.firstOrNull()?.let { queue to it }
            }
            if (heads.isEmpty()) break
            val chosen = heads.firstOrNull { (_, row) ->
                expected != null && Money.cents(row.balance) == expected
            } ?: heads.maxWithOrNull(
                compareBy({ it.second.date }, { it.second.time }, { it.second.balance })
            )
            if (chosen == null) break
            if (expected != null && Money.cents(chosen.second.balance) != expected) breaks += 1
            merged += chosen.second
            queues[chosen.first].removeAt(0)
            current = chosen.second
        }

        // A row still sitting in a queue was never reachable from the chain: it is kept, at the end,
        // because dropping a transaction silently is the one thing a reconciliation may not do.
        val orphans = queues.flatMap { it.toList() }
        merged += orphans

        val rows = merged.mapIndexed { position, row -> row.copy(index = position + 1) }
        val closing = rows.firstOrNull()?.balance
        val opening = rows.lastOrNull()?.let { Money.round2(it.balance - it.amount) }

        val table = StatementTable(
            rows = rows,
            problems = usable.flatMap { it.problems },
            pageCount = usable.sumOf { it.pageCount },
            headerLinesDropped = usable.sumOf { it.headerLinesDropped },
            account = usable.mapNotNull { it.account }.firstOrNull(),
            periodFrom = rows.minOfOrNull { it.date },
            periodTo = rows.maxOfOrNull { it.date },
            chainBreaks = breaks,
            openingBalance = opening,
            closingBalance = closing
        )
        return Result(
            table,
            Report(
                documents = usable.size,
                rowsRead = rowsRead,
                repeatsDropped = repeats,
                rows = rows.size,
                chainBreaks = breaks,
                accounts = usable.mapNotNull { it.account }.distinct()
            )
        )
    }

    /**
     * What makes two printed rows the same movement: the same day, the same amount and the same
     * balance after it. The time is left out on purpose, because the two documents do not always
     * print it the same way for the same movement.
     */
    private fun identity(row: StatementRow): String =
        row.date + "|" + Money.cents(row.amount) + "|" + Money.cents(row.balance)

    private fun emptyStatement(): StatementTable = StatementTable(
        rows = emptyList(),
        problems = emptyList(),
        pageCount = 0,
        headerLinesDropped = 0,
        account = null,
        periodFrom = null,
        periodTo = null,
        chainBreaks = 0,
        openingBalance = null,
        closingBalance = null
    )
}
