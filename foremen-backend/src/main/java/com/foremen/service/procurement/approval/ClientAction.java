package com.foremen.service.procurement.approval;

/** FOR-11-02 (R4.7): actions the client may be offered on a position row. */
public enum ClientAction {
    ACCEPT,
    REJECT,
    CLIENT_OWN,
    SUGGEST_LINK,
    /** FOR-11-07b R26.3: pick a catalog material of the slot type while a model choice round is open. */
    PICK_CATALOG,
    /** FOR-11-02 Round 7: send a position the manager returned to the manager again. */
    SEND_AGAIN
}
