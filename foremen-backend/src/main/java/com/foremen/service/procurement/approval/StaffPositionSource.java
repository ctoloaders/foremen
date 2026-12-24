package com.foremen.service.procurement.approval;

import com.foremen.dao.model.AwaitingParty;
import com.foremen.dao.model.PositionOrigin;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.SourcingPath;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * FOR-11-02 (design 4): projection of a position for the staff view. Unlike {@link ClientPositionSource}
 * it carries purchase-side values; it must only be turned into a DTO by {@code StaffViewAssembler}
 * after the {@code STAFF_FULL} audience check. The item is the position's current one (actual material
 * when set, else planned).
 */
public record StaffPositionSource(Long positionId, Integer blockNo, PositionStatus status,
                                  SourcingPath sourcingPath, BigDecimal quantity,
                                  String unitNameRu, String unitNamePl,
                                  BigDecimal salePrice, BigDecimal plannedPurchasePrice,
                                  BigDecimal actualPurchasePrice, BigDecimal deliveryCostShare,
                                  LocalDate needByDate, LocalDate orderByDate, LocalDate plannedDeliveryDate,
                                  LocalDate decisionDeadline,
                                  Long requestId, String requestReference,
                                  Long materialId, String model, String sku,
                                  String producerNameRu, String producerNamePl, String link,
                                  String sellerNameRu, String sellerNamePl,
                                  String photo, String typeNameRu, String typeNamePl,
                                  boolean fromEstimate, boolean estimateChanged, boolean estimateRemoved,
                                  boolean clientUnpaid, Long typeId,
                                  PositionOrigin origin, AwaitingParty awaitingParty, String awaitingNote) {
    /** Source without the origin and the awaited party (FOR-11-02 Round 7 added them). */
    public StaffPositionSource(Long positionId, Integer blockNo, PositionStatus status, SourcingPath sourcingPath,
                               BigDecimal quantity, String unitNameRu, String unitNamePl, BigDecimal salePrice,
                               BigDecimal plannedPurchasePrice, BigDecimal actualPurchasePrice,
                               BigDecimal deliveryCostShare, LocalDate needByDate, LocalDate orderByDate,
                               LocalDate plannedDeliveryDate, LocalDate decisionDeadline, Long requestId,
                               String requestReference, Long materialId, String model, String sku,
                               String producerNameRu, String producerNamePl, String link, String sellerNameRu,
                               String sellerNamePl, String photo, String typeNameRu, String typeNamePl,
                               boolean fromEstimate, boolean estimateChanged, boolean estimateRemoved,
                               boolean clientUnpaid, Long typeId) {
        this(positionId, blockNo, status, sourcingPath, quantity, unitNameRu, unitNamePl, salePrice,
                plannedPurchasePrice, actualPurchasePrice, deliveryCostShare, needByDate, orderByDate,
                plannedDeliveryDate, decisionDeadline, requestId, requestReference, materialId, model, sku,
                producerNameRu, producerNamePl, link, sellerNameRu, sellerNamePl, photo, typeNameRu, typeNamePl,
                fromEstimate, estimateChanged, estimateRemoved, clientUnpaid, typeId, null, null, null);
    }


    /** Source without the type id (FOR-11-07b R26.8 added it for the type-filtered picker). */
    public StaffPositionSource(Long positionId, Integer blockNo, PositionStatus status, SourcingPath sourcingPath,
                               BigDecimal quantity, String unitNameRu, String unitNamePl, BigDecimal salePrice,
                               BigDecimal plannedPurchasePrice, BigDecimal actualPurchasePrice,
                               BigDecimal deliveryCostShare, LocalDate needByDate, LocalDate orderByDate,
                               LocalDate plannedDeliveryDate, LocalDate decisionDeadline, Long requestId,
                               String requestReference, Long materialId, String model, String sku,
                               String producerNameRu, String producerNamePl, String link, String sellerNameRu,
                               String sellerNamePl, String photo, String typeNameRu, String typeNamePl,
                               boolean fromEstimate, boolean estimateChanged, boolean estimateRemoved,
                               boolean clientUnpaid) {
        this(positionId, blockNo, status, sourcingPath, quantity, unitNameRu, unitNamePl, salePrice,
                plannedPurchasePrice, actualPurchasePrice, deliveryCostShare, needByDate, orderByDate,
                plannedDeliveryDate, decisionDeadline, requestId, requestReference, materialId, model, sku,
                producerNameRu, producerNamePl, link, sellerNameRu, sellerNamePl, photo, typeNameRu, typeNamePl,
                fromEstimate, estimateChanged, estimateRemoved, clientUnpaid, null, null, null, null);
    }
}
