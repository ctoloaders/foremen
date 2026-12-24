package com.foremen.service.procurement.approval;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.controller.model.client.ClientCatalogItemDto;
import com.foremen.controller.model.client.ClientMoneyDto;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialTypeEntity;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.image.ImageStorage;
import com.foremen.service.procurement.ProjectVatDefaults;
import com.foremen.service.procurement.ShopPriceMath;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * FOR-11-07b R26.4: the catalog a client may pick the model of a slot from. Only active global and project
 * materials of the slot's finishing type; the price is indicative: the shop net (gross / 1.23, the shop's 23 % VAT,
 * {@link ShopPriceMath}) to which the sale VAT of the position (the project VAT by default) is added for the client.
 */
@Service
@RequiredArgsConstructor
public class SlotCatalog {

    private static final int MAX_RESULTS = 50;

    private final EntityManager entityManager;
    private final ImageStorage imageStorage;

    /** Finishing type of a slot, taken from its estimate row; {@code null} when the position has none. */
    public static Long slotTypeId(PurchasePositionEntity p) {
        MaterialTypeEntity type = p.getEstimateReference() == null ? null : p.getEstimateReference().getFinishingType();
        return type == null ? null : type.getId();
    }

    /** Indicative net unit price of a catalog material, or {@code null} when it has no price. */
    public static BigDecimal indicativeNet(FinishingMaterialEntity m) {
        if (m.getRetailGross() != null && m.getRetailGross().signum() > 0) {
            return ShopPriceMath.netFromShopGross(m.getRetailGross());
        }
        if (m.getRetailNet() != null && m.getRetailNet().signum() > 0) {
            return m.getRetailNet().setScale(2, RoundingMode.HALF_UP);
        }
        return null;
    }

    @Transactional(readOnly = true)
    public List<ClientCatalogItemDto> list(Long positionId, String query, Locale locale) {
        PurchasePositionEntity position = entityManager.find(PurchasePositionEntity.class, positionId);
        if (position == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, PositionApprovalService.ERROR_ROUND_NOT_FOUND);
        }
        Long typeId = slotTypeId(position);
        if (typeId == null) {
            return List.of();
        }
        boolean pl = locale != null && "pl".equalsIgnoreCase(locale.getLanguage());
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<FinishingMaterialEntity> materials = entityManager.createQuery(
                "SELECT m FROM FinishingMaterialEntity m LEFT JOIN FETCH m.producer pr "
                        + "WHERE m.active = true AND m.type.id = :typeId "
                        + "AND (m.project IS NULL OR m.project.id = :projectId) "
                        + "AND (:q = '' OR LOWER(m.model) LIKE :like OR LOWER(COALESCE(pr.namePL, '')) LIKE :like "
                        + "OR LOWER(COALESCE(pr.nameRU, '')) LIKE :like) "
                        + "ORDER BY m.model, m.id", FinishingMaterialEntity.class)
                .setParameter("typeId", typeId)
                .setParameter("projectId", position.getProject().getId())
                .setParameter("q", q)
                .setParameter("like", "%" + q + "%")
                .setMaxResults(MAX_RESULTS)
                .getResultList();
        BigDecimal saleVat = position.getSaleVatRate() != null && position.getSaleVatRate().getRate() != null
                ? position.getSaleVatRate().getRate() : ProjectVatDefaults.saleVat(position.getProject());
        List<ClientCatalogItemDto> result = new ArrayList<>(materials.size());
        for (FinishingMaterialEntity m : materials) {
            ClientMoneyCalculator.Money money = ClientMoneyCalculator.calculate(indicativeNet(m), saleVat,
                    position.getQuantity());
            String producer = m.getProducer() == null ? null : pl ? m.getProducer().getNamePL() : m.getProducer().getNameRU();
            result.add(new ClientCatalogItemDto(m.getId(), m.getModel(), m.getSku(), producer, m.getLink(),
                    imageStorage.readableUrl(m.getPhoto()),
                    money == null ? null : new ClientMoneyDto(money.unitNet(), money.vatRatePercent(),
                            money.unitGross(), money.lineNet(), money.lineGross())));
        }
        return result;
    }
}
