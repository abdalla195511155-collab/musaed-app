package dev.musaed.app.data.reconcile

/**
 * The one place the two files are brought to the same meaning.
 *
 * A bank balance moves in one direction only: money in raises it, money out lowers it. Each file
 * says that in its own words, and the two are mirrors of each other. A statement prints a debit
 * (مدين) when money leaves the account and a credit (دائن) when it arrives, and its running balance
 * proves it. A ledger keeps the bank account from the books' side, where the account is debited
 * when money arrives. Both are right, and comparing a statement's credit to a ledger's credit is
 * comparing two different questions - which is how a file pair with 1,200 matching rows reported
 * `matched: 0 pair(s)`.
 *
 * So nothing compares a raw column any more. Every amount becomes the movement it makes on the
 * bank balance, and the two movements are compared. Which way a particular ledger prints the money
 * is read from the file (see [LedgerConvention]) rather than assumed here.
 */
internal object BankMovement {

    /** A statement: credit is money in, debit is money out. */
    fun ofStatement(debit: Double, credit: Double): Double = Money.round2(credit - debit)

    /** A ledger: which column is money in depends on how the file prints it. */
    fun ofLedger(debit: Double, credit: Double, convention: LedgerConvention): Double =
        Money.round2(
            when (convention) {
                LedgerConvention.DEBITS_MONEY_IN -> debit - credit
                LedgerConvention.CREDITS_MONEY_IN -> credit - debit
            }
        )
}

/**
 * Which side of a ledger carries money into the bank account.
 *
 * A bank account in a ledger is an asset, so money in is a debit - that is the accounting default
 * and what [DEBITS_MONEY_IN] means. Some exports print the bank's own side instead, where money in
 * is a credit, which is what a statement does. The difference cannot be assumed and it cannot be
 * decided from one row: it is a property of the file, so it is read from the file, and the
 * reconciliation reports which one it used.
 */
internal enum class LedgerConvention {
    DEBITS_MONEY_IN,
    CREDITS_MONEY_IN
}
