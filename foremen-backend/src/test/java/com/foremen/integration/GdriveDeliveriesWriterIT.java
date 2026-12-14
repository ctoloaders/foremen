package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.PurchaseRequestService;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.DeliveriesSectionWriter;
import com.foremen.service.model.PurchasePositionServiceExtendedModel;
import com.foremen.service.model.PurchaseRequestServiceExtendedModel;

/**
 * FOR-05-04b task 4.11 - the DELIVERIES section writer against the real schema on both workbook layouts
 * (A: {@code lok254}, B: {@code noakowskiego}) with the real parser script.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job under the per-instance
 * run id; nothing is shared between tests.
 *
 * <p>Validates: Requirements 13.1, 13.2, 13.3, 13.4, 13.5, 13.6, 3.3
 */
class GdriveDeliveriesWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private DeliveriesSectionWriter writer;
    @Autowired private PurchaseRequestService requestService;
    @Autowired private PurchasePositionService positionService;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    @BeforeEach
    void admin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                String.valueOf(user("ADMIN").getId()), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private Run start(String fixture) {
        Path workbook = FIXTURES.resolve(fixture);
        assumeTrue(Files.exists(workbook), "fixture " + fixture + " is missing (run tools/make_fixtures.py)");
        long projectId = createProject("gdrive-4.11");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName(fixture);
            job.setStatus(GdriveImportStatus.RUNNING);
            return jobDao.save(job).getId();
        });
        ImportReportBuilder report = new ImportReportBuilder();
        ParseCache cache = new ParseCache(group -> scriptRunner.run(group, workbook));
        SectionContext ctx = new SectionContext(jobId, projectId, user("ADMIN").getId(), workbook, cache,
                new SectionProgress(s -> { }, 20), report, () -> false);
        return new Run(projectId, jobId, report, ctx);
    }

    private List<UnitOutcome> runSection(Run run, List<SectionWriter.Checkpoint> cps) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            DeliveriesSectionWriter.Plan plan = writer.parse(run.ctx());
            for (int i = 0; i < writer.total(plan); i++) {
                outcomes.add(writer.writeUnit(run.ctx(), plan, i));
            }
            cps.addAll(writer.checkpoints(run.ctx(), plan));
        }
        return outcomes;
    }

    private List<PurchasePositionEntity> positions(long projectId) {
        return tx().execute(s -> {
            List<PurchasePositionEntity> list = entityManager.createQuery(
                    "select p from PurchasePositionEntity p where p.project.id = :id order by p.id",
                    PurchasePositionEntity.class).setParameter("id", projectId).getResultList();
            list.forEach(p -> {
                p.getPlannedMaterial().getModel(); // initialize inside the transaction
                p.getUnit().getCode();
                if (p.getPurchaseRequest() != null) {
                    p.getPurchaseRequest().getId();
                }
            });
            return list;
        });
    }

    private List<PurchaseRequestEntity> requests(long projectId) {
        return tx().execute(s -> entityManager.createQuery(
                "select r from PurchaseRequestEntity r where r.project.id = :id order by r.id",
                PurchaseRequestEntity.class).setParameter("id", projectId).getResultList());
    }

    private long count(String sql, long projectId) {
        return jdbc.queryForObject(sql, Long.class, projectId);
    }

    private void assertNothingReceivedIntoStock(long projectId) {
        assertThat(count("SELECT count(*) FROM goods_receipts WHERE project_id = ?", projectId)).isZero();
        assertThat(count("SELECT count(*) FROM shipments WHERE project_id = ?", projectId)).isZero();
        assertThat(count("SELECT count(*) FROM shipment_lines sl JOIN purchase_positions p ON p.id = sl.position_id "
                + "WHERE p.project_id = ?", projectId)).isZero();
    }

    private static Map<String, SectionWriter.Checkpoint> byCode(List<SectionWriter.Checkpoint> cps) {
        Map<String, SectionWriter.Checkpoint> m = new java.util.HashMap<>();
        cps.forEach(c -> m.put(c.code(), c));
        return m;
    }

    @Test
    void layoutAGroupsRowsByOrderAndMapsStatusQuantitiesAndLinks() {
        Run run = start("lok254.xlsx");
        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        List<UnitOutcome> outcomes = runSection(run, cps);

        List<PurchasePositionEntity> positions = positions(run.projectId());
        List<PurchaseRequestEntity> requests = requests(run.projectId());
        assertThat(outcomes).hasSize(36).doesNotContain(UnitOutcome.SKIPPED);
        assertThat(positions).hasSize(36);
        // Zamówienie 1..11; the last row has no order name and so no request.
        assertThat(requests).hasSize(11).extracting(PurchaseRequestEntity::getReferenceNumber)
                .contains("Zamówienie 1", "Zamówienie 2", "Zamówienie 11");
        assertThat(positions.stream().filter(p -> p.getPurchaseRequest() == null)).hasSize(1);
        assertThat(positions.stream().filter(p -> p.getPurchaseRequest() != null
                && p.getPurchaseRequest().getId().equals(requestOf(requests, "Zamówienie 1").getId()))).hasSize(7);

        // R13.2: delivery/order date and the first link of the order.
        PurchaseRequestEntity order4 = requestOf(requests, "Zamówienie 4");
        assertThat(order4.getExpectedDeliveryDate()).isEqualTo(LocalDate.of(2026, 10, 22));
        assertThat(order4.getReferenceLink()).startsWith("https://emultimax.pl/");
        assertThat(requestOf(requests, "Zamówienie 6").getExpectedDeliveryDate()).isNull();

        // R13.4: the status map.
        assertThat(positions).filteredOn(p -> p.getStatus() == PositionStatus.CANCELLED).hasSize(1);
        assertThat(positions).filteredOn(p -> p.getStatus() == PositionStatus.ORDERED).hasSize(16);
        assertThat(positions).filteredOn(p -> p.getStatus() == PositionStatus.RECEIVED).hasSize(13);
        assertThat(positions).filteredOn(p -> p.getStatus() == PositionStatus.PLANNED).hasSize(6);
        PurchasePositionEntity received = positions.stream().filter(p -> p.getStatus() == PositionStatus.RECEIVED)
                .filter(p -> p.getQuantity().compareTo(new java.math.BigDecimal("4.5")) == 0).findFirst()
                .orElseThrow();
        assertThat(received.getAcceptedQuantity()).isEqualByComparingTo("4.5");
        assertThat(received.getOrderedQuantity()).isEqualByComparingTo("4.5");
        assertThat(received.getUnit().getCode()).isEqualTo("m2");
        assertThat(received.getNotes()).contains("m2 +zapas");
        assertThat(received.getPlannedMaterial().getLink()).startsWith("https://www.tubadzin.pl/");
        assertThat(received.getPlannedMaterial().getProject().getId()).isEqualTo(run.projectId());
        assertThat(received.getPlannedPurchasePrice()).isEqualByComparingTo("162.50");
        assertThat(received.getPlannedDeliveryDate()).isEqualTo(LocalDate.of(2026, 10, 19));

        // R13.3: a quantity without a number is 1 with a warning.
        ImportReport report = run.report().build();
        assertThat(report.lists().get(ReportCodes.DELIVERY_QUANTITY_UNPARSED)).hasSize(3);
        assertThat(report.lists().get(ReportCodes.DELIVERY_STATUS_UNKNOWN)).isNull();
        assertThat(outcomes.stream().filter(o -> o == UnitOutcome.WARNED)).hasSize(3);

        Map<String, SectionWriter.Checkpoint> cp = byCode(cps);
        assertThat(cp.get("positionsCreated").passed()).isEqualTo(36);
        assertThat(cp.get("requestsCreated").passed()).isEqualTo(11);
        assertThat(cp.get("requestsCreated").total()).isEqualTo(11);
        assertThat(cp.get("statusesRecognized").result()).isEqualTo("PASSED");
        assertThat(cp.get("quantitiesParsed").passed()).isEqualTo(33);
        assertThat(cp.get("quantitiesParsed").result()).isEqualTo("WARNED");

        // R13.6: nothing is received into stock.
        assertNothingReceivedIntoStock(run.projectId());
    }

    @Test
    void layoutBNumericOrderNumbersFormRequestsAndNewMeansPlanned() {
        Run run = start("noakowskiego.xlsx");
        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        runSection(run, cps);

        List<PurchasePositionEntity> positions = positions(run.projectId());
        List<PurchaseRequestEntity> requests = requests(run.projectId());
        assertThat(positions).hasSize(18);
        assertThat(requests).hasSize(5).extracting(PurchaseRequestEntity::getReferenceNumber)
                .containsExactlyInAnyOrder("1", "2", "3", "4", "5");
        assertThat(requestOf(requests, "4").getExpectedDeliveryDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(positions).filteredOn(p -> p.getStatus() == PositionStatus.ORDERED).hasSize(9);
        assertThat(positions).filteredOn(p -> p.getStatus() == PositionStatus.PLANNED).hasSize(9);
        assertThat(positions).noneMatch(p -> p.getStatus() == PositionStatus.RECEIVED);
        // no price in the sheet: the position keeps no price; the 99.0 gross row is taken back to net
        assertThat(positions).filteredOn(p -> p.getPlannedPurchasePrice() != null).hasSize(1);
        PurchasePositionEntity panels = positions.stream().filter(p -> p.getPlannedPurchasePrice() != null)
                .findFirst().orElseThrow();
        assertThat(panels.getPlannedPurchasePrice()).isEqualByComparingTo("80.49");
        assertThat(panels.getUnit().getCode()).isEqualTo("m2");
        assertThat(panels.getQuantity()).isEqualByComparingTo("120");
        // R13.5: links are kept as given
        assertThat(positions).filteredOn(p -> p.getPlannedMaterial().getLink() != null).hasSize(17);

        assertThat(byCode(cps).get("positionsCreated").passed()).isEqualTo(18);
        assertThat(byCode(cps).get("requestsCreated").passed()).isEqualTo(5);
        assertNothingReceivedIntoStock(run.projectId());
    }

    @Test
    void importedPositionsAreLockedForManualWritesWhileTheJobRuns() {
        Run run = start("noakowskiego.xlsx");
        runSection(run, new ArrayList<>());
        Long positionId = positions(run.projectId()).get(0).getId();

        PurchasePositionServiceExtendedModel position = new PurchasePositionServiceExtendedModel();
        position.setProjectId(run.projectId());
        assertThatThrownBy(() -> positionService.create(position))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.LOCKED));
        PurchaseRequestServiceExtendedModel request = new PurchaseRequestServiceExtendedModel();
        request.setProjectId(run.projectId());
        assertThatThrownBy(() -> requestService.create(request))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.LOCKED));
        assertThatThrownBy(() -> positionService.deleteById(positionId))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.LOCKED));
        Long requestId = requests(run.projectId()).get(0).getId();
        assertThatThrownBy(() -> requestService.deleteById(requestId))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.LOCKED));
        // the import's own state write is refused outside the bypass scope
        assertThatThrownBy(() -> positionService.applyImportedState(positionId, null, PositionStatus.RECEIVED, null,
                null)).isInstanceOf(ForemenApiException.class);
    }

    private static PurchaseRequestEntity requestOf(List<PurchaseRequestEntity> requests, String reference) {
        return requests.stream().filter(r -> reference.equals(r.getReferenceNumber())).findFirst().orElseThrow();
    }
}
