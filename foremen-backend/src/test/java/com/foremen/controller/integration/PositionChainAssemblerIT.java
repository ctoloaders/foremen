package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.planner.PositionChainAssembler;
import com.foremen.service.procurement.planner.PositionChainDto;

import jakarta.persistence.EntityManagerFactory;

/**
 * FOR-11-07 task 2.8 (R13.4): {@link PositionChainAssembler} resolves the chain of a page with a constant number
 * of statements (one per relation), whatever the page size.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction.
 *
 * <p>Validates Requirements 13.4, 15.2.
 */
class PositionChainAssemblerIT extends ProcurementIntegrationTestBase {

    @Autowired
    private PositionChainAssembler assembler;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    @DisplayName("statement count is independent of the page size (100 positions vs 10)")
    void statementCountDoesNotGrowWithPageSize() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        FinishingMaterialEntity material = material(project);
        PurchaseRequestEntity request = request(project);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            PurchasePositionEntity p = position(project, material, SourcingPath.AGREED, PositionStatus.WITH_BUYER);
            if (i % 2 == 0) {
                p.setPurchaseRequest(request);
            }
            ids.add(p.getId());
        }
        em.flush();
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);

        assembler.assemble(ids); // warm-up
        long small = measure(stats, ids.subList(0, 10));
        long large = measure(stats, ids);

        assertThat(large).as("statements for 100 positions equal statements for 10").isEqualTo(small);
        assertThat(large).as("one statement per relation").isLessThanOrEqualTo(6);
    }

    @Test
    @DisplayName("a position with a request gets its number; one without any document gets an all-null chain")
    void resolvesRequestAndEmptyChain() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        PurchaseRequestEntity request = request(project);
        PurchasePositionEntity withRequest = position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER);
        PurchasePositionEntity bare = position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER);
        attach(withRequest, request);
        em.flush();
        em.clear();

        Map<Long, PositionChainDto> chains = assembler.assemble(List.of(withRequest.getId(), bare.getId()));

        assertThat(chains.get(withRequest.getId()).requestId()).isEqualTo(request.getId());
        assertThat(chains.get(withRequest.getId()).requestNumber()).isEqualTo(request.getReferenceNumber());
        assertThat(chains.get(bare.getId())).isEqualTo(new PositionChainDto(null, null, null, null, null,
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, false));
        assertThat(assembler.assemble(List.of())).isEmpty();
    }

    private long measure(Statistics stats, List<Long> ids) {
        em.flush();
        em.clear();
        stats.clear();
        assembler.assemble(ids);
        return stats.getPrepareStatementCount();
    }
}
