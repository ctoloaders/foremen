package com.foremen.dao.model;

/**
 * FOR-07-04 (Requirement 27.2): the business source of a {@link LedgerOrigin#SYSTEM} cash line
 * ({@code bank_transactions.system_source}, {@code varchar(32)}). Together with
 * {@code system_source_id} (payout id / document id) it is partially UNIQUE, so one source produces at
 * most one SYSTEM line.
 */
public enum SystemSource {
    PAYROLL_PAYOUT,
    PROCUREMENT_CASH,
    /** FOR-11-07 bug-report R1 #1: a cash payment of a client proforma (source id = the cash payment id). */
    PROFORMA_CASH,
    /** FOR-11-07 bug-report R2 #5: a proforma payment awaiting its bank line (source id = the payment row id). */
    PROFORMA_BANK_EXPECTED,
    /** FOR-11-03 bug-report R6 #9: an external order paid in cash (source id = the order id). */
    EXTERNAL_ORDER_CASH
}
