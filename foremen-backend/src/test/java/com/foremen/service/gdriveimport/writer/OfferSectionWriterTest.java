package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.OfferEntity;
import com.foremen.service.gdriveimport.ImportLifecycleService;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.UnitOutcome;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

/**
 * FOR-05-04c task 10.3 - delete of the tagged offer, the unconditional refusal of {@code IMPORT_AND_ADD} and
 * the tagging of the created offer.
 *
 * <p>Validates: Requirements 12.1, 13.2, 16.1, 17.5
 */
class OfferSectionWriterTest {

    private static final Long JOB = 7L;
    private static final Long PROJECT = 3L;
    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    private ImportLifecycleService lifecycle;
    private OfferDao offerDao;
    private GdriveImportJobDao jobDao;
    private EntityManager em;
    private Query query;
    private OfferSectionWriter writer;
    private SectionContext ctx;

    @BeforeEach
    void setUp() {
        lifecycle = mock(ImportLifecycleService.class);
        offerDao = mock(OfferDao.class);
        jobDao = mock(GdriveImportJobDao.class);
        em = mock(EntityManager.class);
        query = mock(Query.class);
        when(em.createQuery(any(String.class))).thenReturn(query);
        when(query.setParameter(any(String.class), any())).thenReturn(query);
        writer = new OfferSectionWriter(lifecycle, offerDao, mock(ProjectDao.class), jobDao, em,
                activeResolver(), mock(PlatformTransactionManager.class));
        ctx = new SectionContext(JOB, PROJECT, 1L, null, null, null, null, () -> false);
        job(JOB, GdriveImportMode.INITIAL_IMPORT, FINISHED);
    }

    private void job(Long id, GdriveImportMode mode, LocalDateTime finishedAt) {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setEffectiveMode(mode);
        job.setFinishedAt(finishedAt);
        when(jobDao.findById(id)).thenReturn(Optional.of(job));
    }

    private static com.foremen.service.gdriveimport.status.ImportProjectStatusResolver activeResolver() {
        var resolver = mock(com.foremen.service.gdriveimport.status.ImportProjectStatusResolver.class);
        when(resolver.forJob(any(Long.class)))
                .thenReturn(com.foremen.service.gdriveimport.status.ImportProjectStatus.ACTIVE);
        return resolver;
    }

    private static OfferEntity offer(long id, Long jobId, String section, LocalDateTime updated) {
        OfferEntity o = new OfferEntity();
        o.setId(id);
        o.setImportJobId(jobId);
        o.setImportSectionCode(section);
        o.setUpdatedDate(updated);
        return o;
    }

    @Test
    void taggedUneditedOfferIsDeleted() {
        when(offerDao.findByProjectIdOrderByIdAsc(PROJECT))
                .thenReturn(List.of(offer(11L, JOB, "OFFER", FINISHED.minusMinutes(1))));
        DeletePlan plan = writer.delete(ctx);
        assertThat(plan.toDelete()).isEqualTo(1);
        assertThat(plan.kept()).isZero();
        assertThat(plan.deleteUnit().apply(0)).isEqualTo(UnitOutcome.SUCCEEDED);
        verify(offerDao).deleteById(11L);
    }

    @Test
    void offerEditedAfterImportIsKeptAndReported() {
        when(offerDao.findByProjectIdOrderByIdAsc(PROJECT))
                .thenReturn(List.of(offer(11L, JOB, "OFFER", FINISHED.plusMinutes(1))));
        DeletePlan plan = writer.delete(ctx);
        assertThat(plan.toDelete()).isZero();
        assertThat(plan.kept()).isEqualTo(1);
        assertThat(plan.keptRecords().get(0).code()).isEqualTo(DeletePlan.EDITED_AFTER_IMPORT);
        assertThat(plan.keptRecords().get(0).params().get("id")).isEqualTo(11L);
        verify(offerDao, never()).deleteById(anyLong());
    }

    @Test
    void untaggedAndOtherSectionOffersAreNeverCandidates() {
        when(offerDao.findByProjectIdOrderByIdAsc(PROJECT)).thenReturn(List.of(
                offer(1L, null, null, FINISHED.minusDays(1)),
                offer(2L, JOB, "ESTIMATE", FINISHED.minusDays(1))));
        DeletePlan plan = writer.delete(ctx);
        assertThat(plan.toDelete()).isZero();
        assertThat(plan.kept()).isZero();
    }

    @Test
    void importAndAddIsRefusedByParseAndWriteWithoutCreatingAnOffer() {
        job(JOB, GdriveImportMode.IMPORT_AND_ADD, FINISHED);
        assertThatThrownBy(() -> writer.parse(ctx)).isInstanceOf(SectionFailedException.class)
                .extracting(e -> ((SectionFailedException) e).failureCode())
                .isEqualTo(OfferSectionWriter.ADD_NOT_SUPPORTED);
        assertThatThrownBy(() -> writer.writeUnit(ctx, new OfferSectionWriter.Plan(), 0))
                .isInstanceOf(SectionFailedException.class);
        verify(lifecycle, never()).createApprovedOffer(any(), any());
    }

    @Test
    void importOnlyStillCreatesAndTagsTheOffer() {
        job(JOB, GdriveImportMode.IMPORT_ONLY, FINISHED);
        OfferEntity created = offer(21L, null, null, null);
        when(lifecycle.createApprovedOffer(PROJECT, null)).thenReturn(created);
        assertThat(writer.parse(ctx)).isNotNull();
        assertThat(writer.writeUnit(ctx, new OfferSectionWriter.Plan(), 0)).isEqualTo(UnitOutcome.SUCCEEDED);
        assertThat(created.getImportJobId()).isEqualTo(JOB);
        assertThat(created.getImportSectionCode()).isEqualTo("OFFER");
        verify(query).setParameter("id", 21L);
        verify(query).executeUpdate();
    }

    @Test
    void initialImportIsUnchanged() {
        OfferEntity created = offer(22L, null, null, null);
        when(lifecycle.createApprovedOffer(PROJECT, null)).thenReturn(created);
        assertThat(writer.total(writer.parse(ctx))).isEqualTo(2);
        writer.writeUnit(ctx, new OfferSectionWriter.Plan(), 0);
        writer.writeUnit(ctx, new OfferSectionWriter.Plan(), 1);
        verify(lifecycle).activateProject(PROJECT);
    }
}
