package dev.musaed.app.data.reconcile

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One line of the answer's table: the statement's four columns, already formatted. */
@Serializable
data class PreviewRow(
    val date: String,
    val description: String,
    val debit: String,
    val credit: String
)

/**
 * The few rows the chat draws under a reconciliation answer, taken from the reconciliation itself.
 *
 * The model's prose says what was matched; the numbers are the tool's. This is a projection of the
 * [Reconciliation] the tool already built, carried on the message so the chat can draw a table
 * without parsing the answer's text and without trusting a number the model typed. It holds the
 * first few statement rows and their totals: enough to see the month's shape, with the workbook
 * holding the rest.
 *
 * Stored as JSON on the message, so it survives a cold start and an old answer still draws its
 * table.
 */
@Serializable
data class ReconcilePreview(
    val label: String = "",
    val rows: List<PreviewRow> = emptyList(),
    val debitTotal: String = "",
    val creditTotal: String = "",
    val caption: String = ""
) {

    fun encode(): String = Json.encodeToString(serializer(), this)

    companion object {

        /** How many rows the answer shows before the file takes over. */
        const val MAX_ROWS = 4

        /** What an empty side of a row prints, as the bank's own statement does. */
        const val NONE = "—"

        const val CAPTION = "الملف الكامل فيه كل الصفوف والتسويات."

        fun decode(raw: String): ReconcilePreview? =
            runCatching { Json.decodeFromString(serializer(), raw) }.getOrNull()

        /**
         * The first rows of the statement, oldest first, with the totals of exactly the rows shown.
         *
         * Oldest first because that is how a month reads; the totals are of the shown rows and not
         * of the month, so the number under the column adds up to what is above it.
         */
        fun of(reconciliation: Reconciliation, maxRows: Int = MAX_ROWS): ReconcilePreview =
            of(reconciliation.statement.rows, maxRows)

        /** The same projection from statement rows alone, so it can be read without a ledger. */
        fun of(statementRows: List<StatementRow>, maxRows: Int = MAX_ROWS): ReconcilePreview {
            val rows = statementRows
                .sortedWith(compareBy({ it.date }, { it.index }))
                .take(maxRows)
            if (rows.isEmpty()) return ReconcilePreview(caption = CAPTION)

            val debit = Money.round2(rows.filter { it.amount < 0 }.sumOf { -it.amount })
            val credit = Money.round2(rows.filter { it.amount > 0 }.sumOf { it.amount })
            return ReconcilePreview(
                label = "أول ${rows.size} عمليات",
                rows = rows.map { row ->
                    PreviewRow(
                        date = day(row.date),
                        description = row.description.ifBlank { row.reference },
                        debit = if (row.amount < 0) money(-row.amount) else NONE,
                        credit = if (row.amount >= 0) money(row.amount) else NONE
                    )
                },
                debitTotal = money(debit),
                creditTotal = money(credit),
                caption = CAPTION
            )
        }

        /** `18400.0` → `18,400.00`: grouped, two decimals, the way a statement prints it. */
        fun money(value: Double): String =
            String.format(Locale.ROOT, "%,.2f", Money.round2(value))

        /** `2026-01-02` → `02/01`, which is what the statement's own column shows. */
        fun day(iso: String): String {
            val parts = iso.split('-')
            return if (parts.size == 3) "${parts[2]}/${parts[1]}" else iso
        }
    }
}
