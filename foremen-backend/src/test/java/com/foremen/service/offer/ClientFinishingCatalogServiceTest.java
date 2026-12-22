package com.foremen.service.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomMaterialEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialTypeEntity;
import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.exception.ForemenApiException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

/** FOR-05-15 (N1 of the e2e run 2): the client-safe finishing catalog of one offer row. */
class ClientFinishingCatalogServiceTest {

    private final EntityManager em = mock(EntityManager.class);
    private final com.foremen.service.image.ImageStorage imageStorage = mock(com.foremen.service.image.ImageStorage.class);
    private final ClientFinishingCatalogService service = new ClientFinishingCatalogService(em, imageStorage);
    private OfferEntity offer;
    private FinishingMaterialEntity product;

    @BeforeEach
    void setUp() {
        ProjectEntity project = new ProjectEntity();
        project.setId(3L);
        EstimateEntity estimate = new EstimateEntity();
        estimate.setId(100L);
        estimate.setProject(project);
        offer = new OfferEntity();
        offer.setId(7L);
        offer.setProject(project);
        offer.setEstimate(estimate);
        when(em.find(OfferEntity.class, 7L)).thenReturn(offer);
        product = new FinishingMaterialEntity();
        product.setId(70L);
        product.setModel("Cielo e Terra");
        product.setRetailNet(new BigDecimal("52.30"));
        queries();
    }

    @SuppressWarnings("unchecked")
    private void queries() {
        TypedQuery<Long> count = mock(TypedQuery.class);
        when(count.setParameter(anyString(), any())).thenReturn(count);
        when(count.getSingleResult()).thenReturn(1L);
        TypedQuery<FinishingMaterialEntity> list = mock(TypedQuery.class);
        when(list.setParameter(anyString(), any())).thenReturn(list);
        when(list.setFirstResult(anyInt())).thenReturn(list);
        when(list.setMaxResults(anyInt())).thenReturn(list);
        when(list.getResultList()).thenReturn(List.of(product));
        when(em.createQuery(org.mockito.ArgumentMatchers.startsWith("SELECT COUNT"), eq(Long.class))).thenReturn(count);
        when(em.createQuery(org.mockito.ArgumentMatchers.startsWith("SELECT m "), eq(FinishingMaterialEntity.class)))
                .thenReturn(list);
    }

    private EstimateLineRoomMaterialEntity row(long id, boolean fromPackage, long estimateId) {
        EstimateEntity estimate = new EstimateEntity();
        estimate.setId(estimateId);
        EstimateLineEntity line = new EstimateLineEntity();
        line.setEstimate(estimate);
        EstimateLineRoomQtyEntity qty = new EstimateLineRoomQtyEntity();
        qty.setLine(line);
        MaterialTypeEntity type = new MaterialTypeEntity();
        type.setId(37L);
        EstimateLineRoomMaterialEntity row = new EstimateLineRoomMaterialEntity();
        row.setId(id);
        row.setRoomQty(qty);
        row.setBranch(ConsumptionBranch.finishing);
        row.setFinishingType(type);
        row.setAppliedFromPackage(fromPackage);
        when(em.find(EstimateLineRoomMaterialEntity.class, id)).thenReturn(row);
        return row;
    }

    @Test
    @DisplayName("a package row lists the catalog WITHOUT prices (R4.2)")
    void packageRowHasNoPrices() {
        row(1L, true, 100L);
        ClientFinishingCatalogService.OptionPage page = service.page(7L, 1L, "name~ct~cie", 0, 20, Locale.ENGLISH);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().get(0).model()).isEqualTo("Cielo e Terra");
        assertThat(page.content().get(0).retailNet()).isNull();
        assertThat(page.last()).isTrue();
        assertThat(page.totalElements()).isEqualTo(1);
    }

    @Test
    @DisplayName("an over-package row lists the catalog WITH the retail net (R4.4)")
    void overPackageRowHasPrices() {
        row(2L, false, 100L);
        ClientFinishingCatalogService.OptionPage page = service.page(7L, 2L, null, 0, 20, Locale.ENGLISH);
        assertThat(page.content().get(0).retailNet()).isEqualByComparingTo("52.30");
    }

    @Test
    @DisplayName("R9.2: every option carries the resolved photo URL for the picker thumbnail, package rows included")
    void optionsCarryThePhotoUrl() {
        product.setPhoto("materials/70.jpg");
        when(imageStorage.readableUrl("materials/70.jpg")).thenReturn("https://cdn.test/materials/70.jpg");
        row(3L, true, 100L);
        ClientFinishingCatalogService.OptionPage page = service.page(7L, 3L, null, 0, 20, Locale.ENGLISH);
        assertThat(page.content().get(0).photoUrl()).isEqualTo("https://cdn.test/materials/70.jpg");
        assertThat(page.content().get(0).retailNet()).isNull();
    }

    @Test
    @DisplayName("a row of another estimate is a 404, not a leak of the catalog")
    void foreignRowIsNotFound() {
        row(3L, false, 999L);
        ForemenApiException ex = catchThrowableOfType(
                () -> service.page(7L, 3L, null, 0, 20, Locale.ENGLISH), ForemenApiException.class);
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("a construction row is rejected (R4.8)")
    void constructionRowIsRejected() {
        row(4L, false, 100L).setBranch(ConsumptionBranch.construction);
        ForemenApiException ex = catchThrowableOfType(
                () -> service.page(7L, 4L, null, 0, 20, Locale.ENGLISH), ForemenApiException.class);
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
