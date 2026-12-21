package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.UserEntity;

/**
 * FOR-11-08 tasks 4.1, 4.2 - the catalog price of a PACKAGE position is on the planner row and the board card
 * of the staff caller only; the site (FOREMAN) and the client get no money block at all.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction.
 *
 * <p>Validates Requirements 5.1-5.3, 6.1, 6.2.
 */
class PackageCatalogPriceViewIntegrationTest extends ProcurementIntegrationTestBase {

    private final ObjectMapper json = new ObjectMapper();

    private JsonNode fetch(UserEntity caller, String role, String url) throws Exception {
        MvcResult result = mockMvc.perform(get(url).with(as(caller, role))).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private PurchasePositionEntity packagePosition(ProjectEntity project, PositionStatus status) {
        FinishingMaterialEntity m = material(project);
        m.setRetailGross(new BigDecimal("12.30"));
        em.flush();
        return position(project, m, SourcingPath.PACKAGE, status);
    }

    private static JsonNode row(JsonNode page, long positionId) {
        for (JsonNode r : page.get("content")) {
            if (r.get("positionId").asLong() == positionId) {
                return r;
            }
        }
        throw new AssertionError("no row " + positionId);
    }

    @Test
    @DisplayName("planner row: the manager sees the catalog unit price and total; FOREMAN and CLIENT see no money")
    void plannerRowCatalogPrice() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity manager = memberUser("MANAGER", project);
        UserEntity foreman = memberUser("FOREMAN", project);
        UserEntity client = memberUser("CLIENT", project);
        PurchasePositionEntity pkg = packagePosition(project, PositionStatus.ACCEPTED);
        PurchasePositionEntity agreed = position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
        em.flush();
        em.clear();
        String url = POSITIONS + "/planner?projectId=" + project.getId();

        JsonNode money = row(fetch(manager, "MANAGER", url), pkg.getId()).get("money");
        assertThat(money.get("catalogUnitPrice").decimalValue()).isEqualByComparingTo("12.30");
        assertThat(money.get("catalogTotal").decimalValue()).isEqualByComparingTo("61.50"); // x 5
        assertThat(money.get("plannedPurchasePrice").decimalValue()).isEqualByComparingTo("80.00");
        assertThat(row(fetch(manager, "MANAGER", url), agreed.getId()).get("money").get("catalogUnitPrice").isNull())
                .isTrue();

        assertThat(row(fetch(foreman, "FOREMAN", url), pkg.getId()).get("money").isNull()).isTrue();
        assertThat(row(fetch(client, "CLIENT", url), pkg.getId()).get("money").isNull()).isTrue();
    }

    @Test
    @DisplayName("board card: the manager sees the catalog price of a PACKAGE card; FOREMAN gets no money")
    void boardCardCatalogPrice() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity manager = memberUser("MANAGER", project);
        UserEntity foreman = memberUser("FOREMAN", project);
        PurchasePositionEntity pkg = packagePosition(project, PositionStatus.WITH_BUYER);
        em.flush();
        em.clear();
        String url = POSITIONS + "/board?projectId=" + project.getId();

        JsonNode card = firstCard(fetch(manager, "MANAGER", url), "WITH_BUYER");
        assertThat(card.get("positionId").asLong()).isEqualTo(pkg.getId());
        assertThat(card.get("sourcingPath").asText()).isEqualTo("PACKAGE");
        assertThat(card.get("money").get("catalogUnitPrice").decimalValue()).isEqualByComparingTo("12.30");
        assertThat(card.get("money").get("catalogTotal").decimalValue()).isEqualByComparingTo("61.50");

        assertThat(firstCard(fetch(foreman, "FOREMAN", url), "WITH_BUYER").get("money").isNull()).isTrue();
    }

    private static JsonNode firstCard(JsonNode board, String column) {
        for (JsonNode c : board.get("columns")) {
            if (column.equals(c.get("status").asText())) {
                return c.get("cards").get(0);
            }
        }
        throw new AssertionError("no column " + column);
    }
}
