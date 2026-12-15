package com.foremen.service.gdriveimport.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.foremen.service.gdriveimport.parse.ParseGroup;

/**
 * FOR-05-04c (design H1, Requirement 27.4) - the signals found in a workbook and the groups that were
 * read. A group that failed to parse is not in {@code groupsRead} and gives no signal.
 */
public record StatusSignals(
        boolean s1Progress,
        boolean s2MoneyReceived,
        boolean s3ActiveAnnex,
        boolean s4PurchasesMade,
        boolean s5DeliveriesReceived,
        boolean w1ScheduleExists,
        boolean w2WorkersAssigned,
        boolean w3EstimateApproved,
        boolean w4PaymentDated,
        List<ParseGroup> groupsRead) {

    /** The groups that carry a signal; the others are never read. */
    public static final Set<ParseGroup> SIGNAL_GROUPS = Set.of(ParseGroup.WORKERS, ParseGroup.OFERTA,
            ParseGroup.ROZLICZENIE, ParseGroup.DODATKOWE, ParseGroup.MATERIALS, ParseGroup.DOSTAW,
            ParseGroup.HARMONOGRAM_PRAC);

    public StatusSignals {
        groupsRead = groupsRead == null ? List.of() : List.copyOf(groupsRead);
    }

    /** No signal, nothing read. */
    public static StatusSignals none() {
        return new StatusSignals(false, false, false, false, false, false, false, false, false, List.of());
    }

    public int strongCount() {
        return (s1Progress ? 1 : 0) + (s2MoneyReceived ? 1 : 0) + (s3ActiveAnnex ? 1 : 0)
                + (s4PurchasesMade ? 1 : 0) + (s5DeliveriesReceived ? 1 : 0);
    }

    public int weakCount() {
        return (w1ScheduleExists ? 1 : 0) + (w2WorkersAssigned ? 1 : 0) + (w3EstimateApproved ? 1 : 0)
                + (w4PaymentDated ? 1 : 0);
    }

    /** The codes of the signals that are present, in a fixed order (S1..S5, W1..W4). */
    public List<String> codes() {
        List<String> out = new ArrayList<>();
        if (s1Progress) out.add("S1");
        if (s2MoneyReceived) out.add("S2");
        if (s3ActiveAnnex) out.add("S3");
        if (s4PurchasesMade) out.add("S4");
        if (s5DeliveriesReceived) out.add("S5");
        if (w1ScheduleExists) out.add("W1");
        if (w2WorkersAssigned) out.add("W2");
        if (w3EstimateApproved) out.add("W3");
        if (w4PaymentDated) out.add("W4");
        return out;
    }
}
