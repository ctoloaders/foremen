package com.foremen.service.procurement.approval;

import com.foremen.dao.model.AwaitingParty;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.SourcingPath;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * FOR-11-02 (design 4): narrowed projection of a position for the client view. Only sale-side columns
 * are selected by {@code ApprovalQueryService}; there is no purchase price, VAT, delivery, seller,
 * request or date field here, so the client assembler cannot leak one by mistake.
 *
 * <p>The item is the position's current one (actual material when set, else planned).
 * {@code awaitingParty} and {@code awaitingNote} (Round 7) say who has to confirm and why it was returned.
 */
public record ClientPositionSource(Long positionId, Integer blockNo, PositionStatus status,
                                   SourcingPath sourcingPath, BigDecimal quantity,
                                   String unitNameRu, String unitNamePl,
                                   BigDecimal salePrice, BigDecimal saleVatRatePercent,
                                   LocalDate decisionDeadline,
                                   Long materialId, String model, String sku,
                                   String producerNameRu, String producerNamePl,
                                   String link, String photo,
                                   Long typeId, String typeNameRu, String typeNamePl,
                                   AwaitingParty awaitingParty, String awaitingNote,
                                   Long parentPositionId, String parentLabelRu, String parentLabelPl) {
    /** Source without the main position of an additional purchase (FOR-11-07b Round 15 #4 added it). */
    public ClientPositionSource(Long positionId, Integer blockNo, PositionStatus status, SourcingPath sourcingPath,
                                BigDecimal quantity, String unitNameRu, String unitNamePl, BigDecimal salePrice,
                                BigDecimal saleVatRatePercent, LocalDate decisionDeadline, Long materialId,
                                String model, String sku, String producerNameRu, String producerNamePl,
                                String link, String photo, Long typeId, String typeNameRu, String typeNamePl,
                                AwaitingParty awaitingParty, String awaitingNote) {
        this(positionId, blockNo, status, sourcingPath, quantity, unitNameRu, unitNamePl, salePrice,
                saleVatRatePercent, decisionDeadline, materialId, model, sku, producerNameRu, producerNamePl, link,
                photo, typeId, typeNameRu, typeNamePl, awaitingParty, awaitingNote, null, null, null);
    }
    /** Copy with the main position's id and locale labels (resolved after the query). */
    public ClientPositionSource withParent(Long parentId, String labelRu, String labelPl) {
        return new ClientPositionSource(positionId, blockNo, status, sourcingPath, quantity, unitNameRu, unitNamePl,
                salePrice, saleVatRatePercent, decisionDeadline, materialId, model, sku, producerNameRu,
                producerNamePl, link, photo, typeId, typeNameRu, typeNamePl, awaitingParty, awaitingNote,
                parentId, labelRu, labelPl);
    }

    /** Source without the awaited party (Round 7 added it). */
    public ClientPositionSource(Long positionId, Integer blockNo, PositionStatus status, SourcingPath sourcingPath,
                                BigDecimal quantity, String unitNameRu, String unitNamePl, BigDecimal salePrice,
                                BigDecimal saleVatRatePercent, LocalDate decisionDeadline, Long materialId,
                                String model, String sku, String producerNameRu, String producerNamePl,
                                String link, String photo, Long typeId, String typeNameRu, String typeNamePl) {
        this(positionId, blockNo, status, sourcingPath, quantity, unitNameRu, unitNamePl, salePrice,
                saleVatRatePercent, decisionDeadline, materialId, model, sku, producerNameRu, producerNamePl, link,
                photo, typeId, typeNameRu, typeNamePl, null, null, null, null, null);
    }

    /** Source without the slot finishing type (positions with a material). */
    public ClientPositionSource(Long positionId, Integer blockNo, PositionStatus status, SourcingPath sourcingPath,
                                BigDecimal quantity, String unitNameRu, String unitNamePl, BigDecimal salePrice,
                                BigDecimal saleVatRatePercent, LocalDate decisionDeadline, Long materialId,
                                String model, String sku, String producerNameRu, String producerNamePl,
                                String link, String photo) {
        this(positionId, blockNo, status, sourcingPath, quantity, unitNameRu, unitNamePl, salePrice,
                saleVatRatePercent, decisionDeadline, materialId, model, sku, producerNameRu, producerNamePl, link,
                photo, null, null, null, null, null, null, null, null);
    }
}
