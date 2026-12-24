package com.foremen.service.procurement.approval;

/** FOR-11-02 (R4.7): actions staff may be offered on a position row. */
public enum StaffAction {
    SEND,
    SEND_CHOICE,
    PROPOSE_ANALOG,
    WITHDRAW,
    CHANGE_DEADLINE,
    DECIDE_ON_BEHALF,
    RESOLVE_SUGGESTION,
    /** FOR-11-02 Round 7: take a client addition into work. */
    CONFIRM_ADDITION,
    /** FOR-11-02 Round 7: return a client addition with a reason. */
    DECLINE_ADDITION
}
