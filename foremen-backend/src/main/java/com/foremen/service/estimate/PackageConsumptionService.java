package com.foremen.service.estimate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;

import org.springframework.stereotype.Service;

import com.foremen.dao.ConstructionMaterialDao;
import com.foremen.dao.ConstructionMaterialTypeDao;
import com.foremen.dao.EstimateLineRoomMaterialDao;
import com.foremen.dao.PackageWorksDefaultsDao;
import com.foremen.dao.model.ConstructionMaterialEntity;
import com.foremen.dao.model.ConstructionMaterialTypeEntity;
import com.foremen.dao.model.ConsumptionBasis;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomMaterialEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.LineOrigin;
import com.foremen.dao.model.OfferPackageEntity;
import com.foremen.dao.model.PackageWorksDefaultsEntity;

/**
 * FOR-05-16 (R4.4): keeps the single "package consumption" construction material row of an estimate.
 *
 * <p>The package covers the construction materials of its own works, so the {@code PACKAGE} work lines carry
 * none. In their place the estimate gets one row of the generic package construction material (type and
 * material marked {@code package_consumption}) priced at the package's construction percent of the package
 * works cost, i.e. the sum of quantity × catalog price over the {@code PACKAGE} lines. The row is a
 * {@code PER_ROOM} line with norm 1 and a point price band, so its value is the amount itself. It is
 * rebuilt on every apply: old rows are removed first.
 */
@Service
public class PackageConsumptionService {

    private final ConstructionMaterialTypeDao typeDao;
    private final ConstructionMaterialDao materialDao;
    private final EstimateLineRoomMaterialDao estimateLineRoomMaterialDao;
    private final PackageWorksDefaultsDao defaultsDao;

    public PackageConsumptionService(
            ConstructionMaterialTypeDao typeDao,
            ConstructionMaterialDao materialDao,
            EstimateLineRoomMaterialDao estimateLineRoomMaterialDao,
            PackageWorksDefaultsDao defaultsDao) {
        this.typeDao = typeDao;
        this.materialDao = materialDao;
        this.estimateLineRoomMaterialDao = estimateLineRoomMaterialDao;
        this.defaultsDao = defaultsDao;
    }

    /**
     * Replaces the estimate's package consumption row. With a {@code null} package only the old row is
     * removed.
     */
    public void rebuild(EstimateEntity estimate, OfferPackageEntity offerPackage) {
        removeRows(estimate);
        if (offerPackage == null) {
            return;
        }
        BigDecimal worksCost = BigDecimal.ZERO;
        EstimateLineRoomQtyEntity carrier = null;
        for (EstimateLineEntity line : estimate.getLines()) {
            if (line.getOrigin() != LineOrigin.PACKAGE) {
                continue;
            }
            BigDecimal price = line.getUnitPrice() != null ? line.getUnitPrice() : BigDecimal.ZERO;
            for (EstimateLineRoomQtyEntity cell : line.getRoomQtys()) {
                BigDecimal qty = cell.getQuantity() != null ? cell.getQuantity() : BigDecimal.ZERO;
                worksCost = worksCost.add(qty.multiply(price));
                if (carrier == null) {
                    carrier = cell;
                }
            }
        }
        if (carrier == null) {
            return;
        }
        ConstructionMaterialTypeEntity type = typeDao.findFirstByPackageConsumptionTrue().orElse(null);
        if (type == null) {
            return; // the generic type is not seeded: nothing to attach
        }
        ConstructionMaterialEntity material = materialDao.findFirstByPackageConsumptionTrue().orElse(null);
        BigDecimal amount = worksCost.multiply(effectivePercent(offerPackage))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        EstimateLineRoomMaterialEntity row = new EstimateLineRoomMaterialEntity();
        row.setRoomQty(carrier);
        row.setBranch(ConsumptionBranch.construction);
        row.setConstructionType(type);
        row.setSourceConstructionMaterial(material);
        row.setConsumptionBasis(ConsumptionBasis.PER_ROOM);
        row.setNormQty(BigDecimal.ONE);
        row.setRangeMin(amount);
        row.setRangeMax(amount);
        row.setAppliedFromPackage(true);
        row.setOrigin(LineOrigin.PACKAGE);
        estimateLineRoomMaterialDao.save(row);
        carrier.getMaterials().add(row);
    }

    private BigDecimal effectivePercent(OfferPackageEntity offerPackage) {
        if (offerPackage.getConstructionMaterialsPercent() != null) {
            return offerPackage.getConstructionMaterialsPercent();
        }
        return defaultsDao.findAll().stream().findFirst()
                .map(PackageWorksDefaultsEntity::getConstructionMaterialsPercent)
                .orElse(new BigDecimal("20"));
    }

    private void removeRows(EstimateEntity estimate) {
        for (EstimateLineEntity line : estimate.getLines()) {
            for (EstimateLineRoomQtyEntity cell : line.getRoomQtys()) {
                for (EstimateLineRoomMaterialEntity material : new ArrayList<>(cell.getMaterials())) {
                    if (material.getConstructionType() != null
                            && material.getConstructionType().isPackageConsumption()) {
                        cell.getMaterials().remove(material);
                        estimateLineRoomMaterialDao.delete(material);
                    }
                }
            }
        }
    }
}
