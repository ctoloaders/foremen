package com.foremen.service.procurement.approval;

import com.foremen.dao.model.SourcingPath;

/**
 * FOR-11-02 (R5.2, R14.2): list filters, all applied in the database query. {@code overdue} and
 * {@code sourcingPath} are used by the staff view; the client endpoint passes {@code false} / {@code null}.
 * {@code bought} (FOR-11-02 Round 8 #6, the client tab "Bought") keeps the positions that were ordered and are not
 * yet fully received; it is a filter only, {@link ClientStatus} and the chips do not change.
 */
public record ApprovalFilter(ClientStatus status, boolean onlyPending, Integer blockNo, boolean overdue,
                             SourcingPath sourcingPath, boolean bought) {

    /** Without the {@code bought} stage filter. */
    public ApprovalFilter(ClientStatus status, boolean onlyPending, Integer blockNo, boolean overdue,
                          SourcingPath sourcingPath) {
        this(status, onlyPending, blockNo, overdue, sourcingPath, false);
    }

    public static ApprovalFilter none() {
        return new ApprovalFilter(null, false, null, false, null);
    }
}
