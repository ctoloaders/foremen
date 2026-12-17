package com.foremen.service.gdriveimport.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.foremen.dao.model.PositionStatus;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.parse.ParseModel.DostawData;
import com.foremen.service.gdriveimport.parse.ParseModel.HarmonogramPracData;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialRow;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialsData;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialsSheet;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.ParseData;
import com.foremen.service.gdriveimport.parse.ParseModel.Payment;
import com.foremen.service.gdriveimport.parse.ParseModel.RozliczenieData;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkersData;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.section.JobCancelledException;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.validate.OfertaVsSumaTotal;
import com.foremen.service.gdriveimport.writer.DeliveryStatusMap;

/**
 * FOR-05-04c (design H1, Requirement 27.4) - reads the signal groups through {@link SectionContext#detectOutcome} (no AI)
 * and turns them into {@link StatusSignals}. Each group is read in its own try block: a group that fails to
 * parse is left out of {@code groupsRead} and gives no signal. Reading never fails the section.
 */
@Component
public class StatusSignalReader {

    public StatusSignals read(SectionContext context, LocalDate referenceDate) {
        List<ParseGroup> read = new ArrayList<>();
        Group<WorkersData> workers = load(context, ParseGroup.WORKERS, WorkersData.class, read);
        Group<OfertaData> oferta = load(context, ParseGroup.OFERTA, OfertaData.class, read);
        Group<RozliczenieData> rozliczenie = load(context, ParseGroup.ROZLICZENIE, RozliczenieData.class, read);
        Group<DodatkoweData> dodatkowe = load(context, ParseGroup.DODATKOWE, DodatkoweData.class, read);
        Group<MaterialsData> materials = load(context, ParseGroup.MATERIALS, MaterialsData.class, read);
        Group<DostawData> dostaw = load(context, ParseGroup.DOSTAW, DostawData.class, read);
        Group<HarmonogramPracData> schedule =
                load(context, ParseGroup.HARMONOGRAM_PRAC, HarmonogramPracData.class, read);

        boolean s1 = workers.data().map(StatusSignalReader::workerQtyPositive).orElse(false)
                || oferta.data().map(StatusSignalReader::ofertaProgress).orElse(false);
        boolean s2 = rozliczenie.data().map(StatusSignalReader::moneyReceived).orElse(false);
        boolean s3 = dodatkowe.data().map(StatusSignalReader::activeAnnex).orElse(false);
        boolean s4 = materials.data().map(d -> purchasesMade(d, referenceDate)).orElse(false);
        boolean s5 = dostaw.data().map(StatusSignalReader::deliveryReceived).orElse(false);

        boolean w1 = schedule.data().map(d -> scheduleStarted(d, referenceDate)).orElse(false);
        boolean w2 = workers.data().map(StatusSignalReader::workerAssigned).orElse(false);
        boolean w3 = estimateApproved(rozliczenie, oferta);
        boolean w4 = rozliczenie.data().map(d -> paymentDated(d, referenceDate)).orElse(false);

        return new StatusSignals(s1, s2, s3, s4, s5, w1, w2, w3, w4, read);
    }

    // ------------------------------------------------------------------ loading

    private record Group<T extends ParseData>(Optional<T> data, Optional<ParseOutcome> outcome) {
        static <T extends ParseData> Group<T> empty() {
            return new Group<>(Optional.empty(), Optional.empty());
        }
    }

    private static <T extends ParseData> Group<T> load(SectionContext context, ParseGroup group, Class<T> type,
                                                       List<ParseGroup> read) {
        context.throwIfCancelled(); // FOR-05-04d: before each group, the remaining groups are not read
        try {
            ParseOutcome outcome = context.detectOutcome(group);
            if (outcome == null || outcome.result() == null || !outcome.result().ok()
                    || outcome.result().data() == null) {
                return Group.empty();
            }
            T data = outcome.result().dataAs(type);
            read.add(group);
            return new Group<>(Optional.of(data), Optional.of(outcome));
        } catch (JobCancelledException e) {
            throw e;
        } catch (RuntimeException e) {
            return Group.empty();
        }
    }

    // ------------------------------------------------------------------ strong signals

    private static boolean workerQtyPositive(WorkersData d) {
        for (Worker w : d.workers()) {
            for (WorkerLine l : w.lines()) {
                if (positive(l.qty())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean ofertaProgress(OfertaData d) {
        if (positive(d.progressTotal())) {
            return true;
        }
        for (OfertaLine l : d.lines()) {
            if (positive(l.progressQty())) {
                return true;
            }
        }
        return false;
    }

    private static boolean moneyReceived(RozliczenieData d) {
        if (d.summary() != null && positive(d.summary().settled())) {
            return true;
        }
        for (Payment p : d.payments()) {
            if (paidAmount(p.paid())) {
                return true;
            }
        }
        return false;
    }

    /** A paid amount above zero; a bare flag is not an amount. */
    private static boolean paidAmount(Object paid) {
        if (paid instanceof Number n) {
            return new BigDecimal(n.toString()).signum() > 0;
        }
        if (paid instanceof String s) {
            try {
                return new BigDecimal(s.trim().replace(',', '.')).signum() > 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    private static boolean activeAnnex(DodatkoweData d) {
        for (Annex a : d.annexes()) {
            if (!Boolean.TRUE.equals(a.active())) {
                continue;
            }
            boolean nonZero = a.lines().stream()
                    .anyMatch(l -> l.value() != null ? l.value().signum() != 0
                            : l.qty() != null && l.price() != null && l.qty().multiply(l.price()).signum() != 0);
            if (nonZero) {
                return true;
            }
        }
        return false;
    }

    private static boolean purchasesMade(MaterialsData d, LocalDate reference) {
        for (MaterialsSheet sheet : d.sheets()) {
            for (MaterialRow r : sheet.rows()) {
                if (positive(r.purchaseGross()) && r.date() != null && !r.date().isAfter(reference)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean deliveryReceived(DostawData d) {
        for (DeliveryRow r : d.rows()) {
            DeliveryStatusMap.Mapped m = DeliveryStatusMap.map(r.status());
            if (m.recognized() && m.status() == PositionStatus.RECEIVED) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ weak signals

    private static boolean scheduleStarted(HarmonogramPracData d, LocalDate reference) {
        LocalDate earliest = null;
        for (ScheduleCategory c : d.categories()) {
            if (c.start() != null && (earliest == null || c.start().isBefore(earliest))) {
                earliest = c.start();
            }
        }
        return earliest != null && !earliest.isAfter(reference);
    }

    private static boolean workerAssigned(WorkersData d) {
        for (Worker w : d.workers()) {
            if (w.name() != null && !w.name().isBlank() && !w.lines().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean estimateApproved(Group<RozliczenieData> rozliczenie, Group<OfertaData> oferta) {
        boolean contract = rozliczenie.data().map(RozliczenieData::summary)
                .map(s -> positive(s.contract())).orElse(false);
        boolean total = oferta.data().map(o -> positive(o.contractTotal())).orElse(false);
        if (!contract || !total) {
            return false;
        }
        boolean failed = oferta.outcome().map(ParseOutcome::validators).orElse(List.of()).stream()
                .anyMatch(v -> OfertaVsSumaTotal.CODE.equals(v.code()) && v.failed());
        return !failed;
    }

    private static boolean paymentDated(RozliczenieData d, LocalDate reference) {
        for (Payment p : d.payments()) {
            if (p.issueDate() != null && !p.issueDate().isAfter(reference)) {
                return true;
            }
        }
        return false;
    }

    private static boolean positive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }
}
