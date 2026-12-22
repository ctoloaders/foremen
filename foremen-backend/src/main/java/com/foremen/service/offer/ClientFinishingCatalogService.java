package com.foremen.service.offer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateLineRoomMaterialEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.OfferEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.image.ImageStorage;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-15 (N1 of the e2e run 2): the catalog a client picks a finishing material from on the offer page. The admin
 * catalog ({@code /api/finishing-materials}, resource {@code MATERIALS_FINISHING}) stays closed to clients; this
 * read is scoped to one finishing row of one offer (the caller already passed the {@code OFFERS} project scope) and
 * lists only the active materials of the row's type that are global or belong to the offer's project.
 *
 * <p>Prices follow Requirement 4: a package row ({@code appliedFromPackage}) gets no price at all (4.2); an
 * over-package row gets the catalog {@code retailNet} (4.4). No purchase-side value is ever returned.
 */
@Service
@RequiredArgsConstructor
public class ClientFinishingCatalogService {

    static final int MAX_PAGE_SIZE = 50;
    private static final Pattern SEARCH = Pattern.compile("~ct~(.*)$");

    private final EntityManager entityManager;
    private final ImageStorage imageStorage;

    /**
     * One catalog row; {@code retailNet} is {@code null} for a package row. {@code photoUrl} is the resolved image
     * URL for the picker thumbnail (null when the material has no photo or image storage is off).
     */
    public record Option(Long id, String model, String sku, String producerName, BigDecimal retailNet,
                         String photoUrl) {
    }

    /** The page shape the shared option picker reads ({@code PaginatedResponse}). */
    public record OptionPage(List<Option> content, long totalElements, int totalPages, int number, int size,
                             boolean first, boolean last) {
    }

    /**
     * @param query the picker's DSL value ({@code name~ct~term}) or a plain term; only the term is used
     */
    @Transactional(readOnly = true)
    public OptionPage page(Long offerId, Long materialLineId, String query, int page, int size, Locale locale) {
        OfferEntity offer = offerId == null ? null : entityManager.find(OfferEntity.class, offerId);
        EstimateLineRoomMaterialEntity line = materialLineId == null ? null
                : entityManager.find(EstimateLineRoomMaterialEntity.class, materialLineId);
        if (offer == null || offer.getEstimate() == null || line == null || line.getRoomQty() == null
                || line.getRoomQty().getLine() == null || line.getRoomQty().getLine().getEstimate() == null
                || !offer.getEstimate().getId().equals(line.getRoomQty().getLine().getEstimate().getId())) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found",
                    "materialLineId", materialLineId);
        }
        if (line.getBranch() != ConsumptionBranch.finishing) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.offer.material.not.finishing");
        }
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNo = Math.max(0, page);
        if (line.getFinishingType() == null) {
            return new OptionPage(List.of(), 0, 0, pageNo, pageSize, pageNo == 0, true);
        }
        boolean priced = !line.isAppliedFromPackage();
        boolean pl = locale != null && "pl".equalsIgnoreCase(locale.getLanguage());
        String term = term(query);
        String where = "FROM FinishingMaterialEntity m LEFT JOIN m.producer pr "
                + "WHERE m.active = true AND m.type.id = :typeId "
                + "AND (m.project IS NULL OR m.project.id = :projectId) "
                + "AND (:q = '' OR LOWER(m.model) LIKE :like OR LOWER(COALESCE(pr.namePL, '')) LIKE :like "
                + "OR LOWER(COALESCE(pr.nameRU, '')) LIKE :like)";
        Long total = entityManager.createQuery("SELECT COUNT(m) " + where, Long.class)
                .setParameter("typeId", line.getFinishingType().getId())
                .setParameter("projectId", offer.getProject().getId())
                .setParameter("q", term)
                .setParameter("like", "%" + term + "%")
                .getSingleResult();
        List<FinishingMaterialEntity> rows = entityManager.createQuery(
                        "SELECT m " + where + " ORDER BY m.model, m.id", FinishingMaterialEntity.class)
                .setParameter("typeId", line.getFinishingType().getId())
                .setParameter("projectId", offer.getProject().getId())
                .setParameter("q", term)
                .setParameter("like", "%" + term + "%")
                .setFirstResult(pageNo * pageSize)
                .setMaxResults(pageSize)
                .getResultList();
        List<Option> content = new ArrayList<>(rows.size());
        for (FinishingMaterialEntity m : rows) {
            String producer = m.getProducer() == null ? null
                    : pl ? m.getProducer().getNamePL() : m.getProducer().getNameRU();
            content.add(new Option(m.getId(), m.getModel(), m.getSku(), producer, priced ? m.getRetailNet() : null,
                    imageStorage.readableUrl(m.getPhoto())));
        }
        int totalPages = (int) ((total + pageSize - 1) / pageSize);
        return new OptionPage(content, total, totalPages, pageNo, pageSize, pageNo == 0, pageNo + 1 >= totalPages);
    }

    private static String term(String query) {
        if (query == null || query.isBlank()) {
            return "";
        }
        Matcher m = SEARCH.matcher(query);
        return (m.find() ? m.group(1) : "").trim().toLowerCase(Locale.ROOT);
    }
}
