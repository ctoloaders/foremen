package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.foremen.dao.EstimateAmendmentDao;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.PaymentScheduleDao;
import com.foremen.dao.PaymentTrancheDao;
import com.foremen.dao.ProcurementDocumentDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.ProjectScheduleBarDao;
import com.foremen.dao.ProjectScheduleDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.PurchaseRequestDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkReportDao;
import com.foremen.dao.model.EstimateAmendmentEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProcurementLineEntity;
import com.foremen.dao.model.ProjectScheduleBarEntity;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.WorkReportEntity;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialRow;
import com.foremen.service.gdriveimport.parse.ParseModel.Payment;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;

/**
 * FOR-05-04c task 9.3 (design A12, Requirement 17.3) - one {@link NaturalKeyIndex} per section. Each class has a
 * plain constructor over already-extracted keys (unit-testable without a database) and a {@code load} factory
 * that reads the project's existing rows through the DAOs the section writer already uses. The {@code load}
 * factories touch lazy associations, so they must run inside a transaction (the writers wrap them in their
 * {@code TransactionTemplate}).
 *
 * <p>Items that need a resolution only the writer can do (work item id, user id, work category id, member id,
 * report period) are passed in already resolved. The index never creates, updates or deletes anything.
 */
public final class NaturalKeyIndexes {

    private NaturalKeyIndexes() {
    }

    // ------------------------------------------------------------------ ROOMS

    /** {@code ROOMS}: the normalized room name. */
    public static final class Rooms implements NaturalKeyIndex<Room> {
        private final Set<String> names = new HashSet<>();

        public Rooms(Collection<String> existingLabels) {
            existingLabels.forEach(l -> names.add(WorkMatcher.normalizeName(l)));
        }

        public static Rooms load(RoomDao roomDao, Long projectId) {
            return new Rooms(roomDao.findByProjectId(projectId).stream().map(RoomEntity::getLabel).toList());
        }

        @Override
        public boolean exists(Room item) {
            return names.contains(WorkMatcher.normalizeName(item.name()));
        }
    }

    // ------------------------------------------------------------------ ESTIMATE

    /** {@code ESTIMATE}: the work item id (already matched to the catalog by the writer). */
    public static final class Estimate implements NaturalKeyIndex<Long> {
        private final Set<Long> workItemIds;

        public Estimate(Collection<Long> existingWorkItemIds) {
            this.workItemIds = Set.copyOf(existingWorkItemIds);
        }

        public static Estimate load(EstimateLineDao lineDao, Long projectId) {
            return new Estimate(lineDao.findByProjectIdWithWorkItemCategoryAndUnit(projectId).stream()
                    .map(EstimateLineEntity::getWorkItem).filter(Objects::nonNull).map(w -> w.getId()).toList());
        }

        @Override
        public boolean exists(Long workItemId) {
            return workItemId != null && workItemIds.contains(workItemId);
        }
    }

    // ------------------------------------------------------------------ ANNEXES

    /**
     * {@code ANNEXES}: the annex number. The annex writer stores it in the amendment note
     * ({@code "Dodatkowe: annex N"}), which is where the index reads it back from.
     */
    public static final class Annexes implements NaturalKeyIndex<Annex> {
        private static final Pattern NOTE = Pattern.compile("annex\\s+(\\d+)\\s*$", Pattern.CASE_INSENSITIVE);
        private final Set<Integer> numbers = new HashSet<>();

        public Annexes(Collection<String> existingNotes) {
            for (String note : existingNotes) {
                if (note == null) {
                    continue;
                }
                Matcher m = NOTE.matcher(note.strip());
                if (m.find()) {
                    numbers.add(Integer.parseInt(m.group(1)));
                }
            }
        }

        public static Annexes load(EstimateAmendmentDao amendmentDao, Long projectId) {
            return new Annexes(amendmentDao.findByProjectIdOrderBySeqNoAsc(projectId).stream()
                    .map(EstimateAmendmentEntity::getNote).toList());
        }

        @Override
        public boolean exists(Annex item) {
            return item.no() != null && numbers.contains(item.no());
        }
    }

    // ------------------------------------------------------------------ TEAM

    /** {@code TEAM}: the resolved user id of the worker, present when that user is a member of the project. */
    public static final class Team implements NaturalKeyIndex<Long> {
        private final Set<Long> userIds;

        public Team(Collection<Long> memberUserIds) {
            this.userIds = Set.copyOf(memberUserIds);
        }

        public static Team load(ProjectMemberDao memberDao, Long projectId) {
            return new Team(memberDao.findByProjectId(projectId).stream()
                    .map(m -> m.getUser().getId()).toList());
        }

        @Override
        public boolean exists(Long userId) {
            return userId != null && userIds.contains(userId);
        }
    }

    // ------------------------------------------------------------------ SCHEDULE

    /** An item of the {@code SCHEDULE} section: a category bar, or a worker assignment to a category bar. */
    public sealed interface ScheduleItem permits BarItem, AssignmentItem {
    }

    /** A bar, identified by its work category. */
    public record BarItem(Long workCategoryId) implements ScheduleItem {
    }

    /** An assignment, identified by the bar (its work category) and the project member. */
    public record AssignmentItem(Long workCategoryId, Long memberId) implements ScheduleItem {
    }

    /** {@code SCHEDULE}: work category id for a bar, (bar, member) for an assignment. */
    public static final class Schedule implements NaturalKeyIndex<ScheduleItem> {
        private final Set<Long> categories = new HashSet<>();
        private final Set<AssignmentItem> assignments = new HashSet<>();

        /** @param existingBars (work category id, member id or {@code null}) of every bar of the schedule */
        public Schedule(Collection<AssignmentItem> existingBars) {
            for (AssignmentItem bar : existingBars) {
                categories.add(bar.workCategoryId());
                if (bar.memberId() != null) {
                    assignments.add(bar);
                }
            }
        }

        public static Schedule load(ProjectScheduleDao scheduleDao, ProjectScheduleBarDao barDao, Long projectId) {
            return new Schedule(scheduleDao.findByProjectId(projectId)
                    .map(s -> barDao.findByScheduleId(s.getId()).stream().map(Schedule::toKey).toList())
                    .orElse(java.util.List.of()));
        }

        private static AssignmentItem toKey(ProjectScheduleBarEntity bar) {
            return new AssignmentItem(bar.getWorkCategory().getId(),
                    bar.getProjectMember() == null ? null : bar.getProjectMember().getId());
        }

        @Override
        public boolean exists(ScheduleItem item) {
            if (item instanceof BarItem bar) {
                return bar.workCategoryId() != null && categories.contains(bar.workCategoryId());
            }
            return assignments.contains((AssignmentItem) item);
        }
    }

    // ------------------------------------------------------------------ WORK_REPORTS

    /** The identity of a work report: worker, work item and the period it covers. */
    public record WorkReportKey(Long workerId, Long workItemId, LocalDate from, LocalDate to) {
        public static WorkReportKey of(WorkReportEntity r) {
            return new WorkReportKey(r.getWorker() == null ? null : r.getWorker().getId(),
                    r.getWorkItem() == null ? null : r.getWorkItem().getId(), r.getPerformedFrom(),
                    r.getPerformedTo());
        }
    }

    /** {@code WORK_REPORTS}: (worker, work item, period). */
    public static final class WorkReports implements NaturalKeyIndex<WorkReportKey> {
        private final Set<WorkReportKey> keys;

        public WorkReports(Collection<WorkReportKey> existing) {
            this.keys = Set.copyOf(existing);
        }

        public static WorkReports load(WorkReportDao reportDao, Long projectId) {
            return new WorkReports(reportDao.findAll((root, query, cb) ->
                    cb.equal(root.get("project").get("id"), projectId)).stream().map(WorkReportKey::of).toList());
        }

        @Override
        public boolean exists(WorkReportKey key) {
            return keys.contains(key);
        }
    }

    // ------------------------------------------------------------------ MATERIALS

    /** The source row of a purchase document, reduced to its comparable form. */
    record MaterialKey(String supplier, LocalDate date, BigDecimal gross, String description) {
        static MaterialKey of(String supplier, LocalDate date, BigDecimal gross, String description) {
            return new MaterialKey(WorkMatcher.normalizeName(supplier), date,
                    gross == null ? null : gross.setScale(2, RoundingMode.HALF_UP),
                    WorkMatcher.normalizeName(description));
        }
    }

    /**
     * {@code MATERIALS}: (supplier, date, gross total, description). A row without a date is stored with a
     * fallback date, so the index compares it under the same fallback.
     */
    public static final class Materials implements NaturalKeyIndex<MaterialRow> {
        private final Set<MaterialKey> keys = new HashSet<>();
        private final LocalDate fallbackDate;

        /**
         * @param existing     the stored documents
         * @param fallbackDate the date the writer gives a row without a date (project start, else today)
         */
        public Materials(Collection<ProcurementDocumentEntity> existing, LocalDate fallbackDate) {
            this.fallbackDate = fallbackDate;
            for (ProcurementDocumentEntity doc : existing) {
                String description = doc.getLines().isEmpty() ? null : firstLine(doc).getRawName();
                keys.add(MaterialKey.of(doc.getSupplierName(), doc.getInvoiceDate(), doc.getDocumentTotal(),
                        description));
            }
        }

        public static Materials load(ProcurementDocumentDao documentDao, Long projectId, LocalDate fallbackDate) {
            return new Materials(documentDao.findAll((root, query, cb) ->
                    cb.equal(root.get("project").get("id"), projectId)), fallbackDate);
        }

        private static ProcurementLineEntity firstLine(ProcurementDocumentEntity doc) {
            return doc.getLines().get(0);
        }

        @Override
        public boolean exists(MaterialRow row) {
            return keys.contains(MaterialKey.of(row.shop(), row.date() != null ? row.date() : fallbackDate,
                    row.purchaseGross(), lineName(row)));
        }

        /** The text the writer stores as the line name: description, else the shop, else {@code "-"}. */
        static String lineName(MaterialRow row) {
            if (row.description() != null && !row.description().isBlank()) {
                return row.description();
            }
            return row.shop() != null && !row.shop().isBlank() ? row.shop() : "-";
        }
    }

    // ------------------------------------------------------------------ PAYMENTS

    /**
     * {@code PAYMENTS}: the tranche label. A tranche keeps its label inside the tranche note
     * ({@code PaymentsSectionWriter.note}), so a row matches a tranche whose note equals the row's note. A row
     * whose note is empty has no label to match and is never reported as existing.
     */
    public static final class Payments implements NaturalKeyIndex<Payment> {
        private final Set<String> notes = new HashSet<>();

        public Payments(Collection<String> existingTrancheNotes) {
            existingTrancheNotes.stream().filter(Objects::nonNull).map(WorkMatcher::normalizeName)
                    .filter(n -> !n.isEmpty()).forEach(notes::add);
        }

        public static Payments load(PaymentScheduleDao scheduleDao, PaymentTrancheDao trancheDao, Long projectId) {
            return new Payments(scheduleDao.findByProjectId(projectId)
                    .map(s -> trancheDao.findByScheduleIdOrderBySeqNoAsc(s.getId()).stream()
                            .map(t -> t.getPayment() == null ? null : t.getPayment().getNote())
                            .filter(Objects::nonNull).toList())
                    .orElse(java.util.List.of()));
        }

        @Override
        public boolean exists(Payment row) {
            String note = PaymentsSectionWriter.note(row);
            if (note == null) {
                return false;
            }
            String normalized = WorkMatcher.normalizeName(note);
            return !normalized.isEmpty() && notes.contains(normalized);
        }
    }

    // ------------------------------------------------------------------ DELIVERIES

    /** (order key, product/model) of a delivery position. */
    record DeliveryKey(String orderKey, String material) {
    }

    /** {@code DELIVERIES}: (order reference, product/model) within the project's purchase requests. */
    public static final class Deliveries implements NaturalKeyIndex<DeliveryRow> {
        private final Set<DeliveryKey> keys = new HashSet<>();

        /** @param existing (order reference, material model) of every position of every request */
        Deliveries(Collection<DeliveryKey> existing) {
            this.keys.addAll(existing);
        }

        /** Builds the index from (order reference, material model) pairs. */
        public static Deliveries of(Collection<String[]> orderAndMaterial) {
            return new Deliveries(orderAndMaterial.stream()
                    .map(p -> new DeliveryKey(DeliveriesSectionWriter.orderKey(p[0]), normalize(p[1]))).toList());
        }

        /**
         * Reads every position of the project, with or without a purchase request (the writer stores a row
         * without an order name as a position without a request). The writer stores the product/model as the
         * planned material's {@code model}, which is what is read back here.
         */
        public static Deliveries load(PurchaseRequestDao requestDao, PurchasePositionDao positionDao,
                                      Long projectId) {
            List<String[]> pairs = new ArrayList<>();
            for (PurchasePositionEntity position : positionDao.findAll((root, query, cb) ->
                    cb.equal(root.get("project").get("id"), projectId))) {
                PurchaseRequestEntity request = position.getPurchaseRequest();
                String model = position.getPlannedMaterial() == null ? null
                        : position.getPlannedMaterial().getModel();
                pairs.add(new String[] {request == null ? null : request.getReferenceNumber(), model});
            }
            return of(pairs);
        }

        /**
         * The writer stores the order reference cut to {@link DeliveriesSectionWriter#MAX_REFERENCE} and the
         * material model cut to {@link DeliveriesSectionWriter#MAX_MODEL}; the row is compared in that stored
         * form, so a long cell still matches the position it produced.
         */
        @Override
        public boolean exists(DeliveryRow row) {
            String reference = trim(row.orderRef());
            if (reference != null && reference.length() > DeliveriesSectionWriter.MAX_REFERENCE) {
                reference = reference.substring(0, DeliveriesSectionWriter.MAX_REFERENCE);
            }
            String name = materialName(row);
            if (name != null && name.length() > DeliveriesSectionWriter.MAX_MODEL) {
                name = name.substring(0, DeliveriesSectionWriter.MAX_MODEL);
            }
            return keys.contains(new DeliveryKey(DeliveriesSectionWriter.orderKey(reference), normalize(name)));
        }

        /** The product and model as the writer joins them into the material name. */
        static String materialName(DeliveryRow row) {
            String product = trim(row.product());
            String model = trim(row.model());
            if (product == null) {
                return model;
            }
            return model == null || model.equalsIgnoreCase(product) ? product : product + " " + model;
        }

        private static String trim(String s) {
            return s == null || s.isBlank() ? null : s.trim();
        }

        private static String normalize(String s) {
            return WorkMatcher.normalizeName(s);
        }
    }

    /**
     * FOR-05-04d 4.2, {@code DELIVERIES} planned materials: (room, finishing type) of every position of the
     * project that has no product yet and hangs on a finishing estimate line, whoever created it.
     */
    public static final class PlannedPositions implements NaturalKeyIndex<PlannedPositionPlanner.Key> {
        private final Set<PlannedPositionPlanner.Key> keys = new HashSet<>();

        PlannedPositions(Collection<PlannedPositionPlanner.Key> existing) {
            this.keys.addAll(existing);
        }

        /** Reads the project's positions without a planned material that reference an estimate line. */
        static PlannedPositions load(PurchasePositionDao positionDao, Long projectId) {
            List<PlannedPositionPlanner.Key> keys = new ArrayList<>();
            for (PurchasePositionEntity position : positionDao.findAll((root, query, cb) -> cb.and(
                    cb.equal(root.get("project").get("id"), projectId),
                    cb.isNull(root.get("plannedMaterial")),
                    cb.isNotNull(root.get("estimateReference"))))) {
                var bom = position.getEstimateReference();
                if (bom.getRoomQty() != null && bom.getRoomQty().getRoom() != null
                        && bom.getFinishingType() != null) {
                    keys.add(new PlannedPositionPlanner.Key(bom.getRoomQty().getRoom().getId(),
                            bom.getFinishingType().getId()));
                }
            }
            return new PlannedPositions(keys);
        }

        @Override
        public boolean exists(PlannedPositionPlanner.Key item) {
            return keys.contains(item);
        }
    }
}
