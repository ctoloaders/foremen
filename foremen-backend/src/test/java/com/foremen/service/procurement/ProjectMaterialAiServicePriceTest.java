package com.foremen.service.procurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialCategoryEntity;
import com.foremen.dao.model.MaterialEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.dao.model.ProjectEntity;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

/** FOR-11-02 Round 8 #1: an imported shop price is the gross; the material stores the net and keeps the gross. */
class ProjectMaterialAiServicePriceTest {

    @SuppressWarnings({"unchecked", "rawtypes"})
    private EntityManager entityManager() {
        EntityManager em = mock(EntityManager.class);
        when(em.find(ProjectEntity.class, 3L)).thenReturn(new ProjectEntity());
        when(em.createQuery(anyString(), any(Class.class))).thenAnswer(inv -> {
            Class<?> type = inv.getArgument(1);
            TypedQuery q = mock(TypedQuery.class);
            when(q.setParameter(anyString(), any())).thenReturn(q);
            when(q.setMaxResults(anyInt())).thenReturn(q);
            Object row = type == MaterialCategoryEntity.class ? new MaterialCategoryEntity()
                    : type == MaterialEntity.class ? new MaterialEntity()
                    : type == MeasurementUnitEntity.class ? new MeasurementUnitEntity() : null;
            when(q.getResultList()).thenReturn(row == null ? List.of() : List.of(row));
            return q;
        });
        return em;
    }

    @Test
    @DisplayName("typed gross 499,95: purchasePrice, costNet and retailNet are 406,46, retailGross keeps 499,95")
    void manualImportStoresTheNetAndKeepsTheGross() {
        EntityManager em = entityManager();
        ProjectMaterialAiService service = new ProjectMaterialAiService(em, null, null);

        ProjectMaterialAiService.Imported imported = service.importManual(3L, null, "Płytka", "Obi",
                new BigDecimal("499.95"));

        ArgumentCaptor<Object> persisted = ArgumentCaptor.forClass(Object.class);
        verify(em, atLeastOnce()).persist(persisted.capture());
        FinishingMaterialEntity material = persisted.getAllValues().stream()
                .filter(FinishingMaterialEntity.class::isInstance).map(FinishingMaterialEntity.class::cast)
                .findFirst().orElseThrow();
        assertThat(material.getPurchasePrice()).isEqualByComparingTo("406.46");
        assertThat(material.getCostNet()).isEqualByComparingTo("406.46");
        assertThat(material.getRetailNet()).isEqualByComparingTo("406.46");
        assertThat(material.getRetailGross()).isEqualByComparingTo("499.95");
        assertThat(imported.price()).as("the screen keeps showing what the shop printed").isEqualByComparingTo("499.95");
    }

    @Test
    @DisplayName("no price: nothing is stored as retail, the price fields stay zero")
    void importWithoutPrice() {
        EntityManager em = entityManager();
        ProjectMaterialAiService service = new ProjectMaterialAiService(em, null, null);
        service.importManual(3L, null, "Płytka", "Obi", null);
        ArgumentCaptor<Object> persisted = ArgumentCaptor.forClass(Object.class);
        verify(em, atLeastOnce()).persist(persisted.capture());
        FinishingMaterialEntity material = persisted.getAllValues().stream()
                .filter(FinishingMaterialEntity.class::isInstance).map(FinishingMaterialEntity.class::cast)
                .findFirst().orElseThrow();
        assertThat(material.getPurchasePrice()).isEqualByComparingTo("0");
        assertThat(material.getRetailGross()).isNull();
    }

    @Test
    @DisplayName("a schema.org offer with valueAddedTaxIncluded=false is a net price; the default is gross")
    void netMarkup() throws Exception {
        ObjectMapper json = new ObjectMapper();
        var net = json.readTree("{\"offers\":{\"price\":\"100\",\"priceSpecification\":{\"valueAddedTaxIncluded\":false}}}");
        var gross = json.readTree("{\"offers\":{\"price\":\"123\",\"priceSpecification\":{\"valueAddedTaxIncluded\":true}}}");
        var plain = json.readTree("{\"offers\":{\"price\":\"123\"}}");
        assertThat(ProjectMaterialAiService.pageShowsNetPrice(net, "<html></html>")).isTrue();
        assertThat(ProjectMaterialAiService.pageShowsNetPrice(gross, "<html></html>")).isFalse();
        assertThat(ProjectMaterialAiService.pageShowsNetPrice(plain, "<p>100,00 zł netto</p>")).isTrue();
        assertThat(ProjectMaterialAiService.pageShowsNetPrice(plain, "<p>100,00 zł netto 123,00 zł brutto</p>"))
                .isFalse();
        assertThat(ProjectMaterialAiService.pageShowsNetPrice(null, "<p>123,00 zł</p>")).isFalse();
    }
}
