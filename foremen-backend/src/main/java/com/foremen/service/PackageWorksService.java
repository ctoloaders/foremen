package com.foremen.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.foremen.controller.model.PackageWorksResponse;
import com.foremen.controller.model.PackageWorksSaveRequest;
import com.foremen.dao.AssortmentPositionPriceDao;
import com.foremen.dao.OfferPackageDao;
import com.foremen.dao.PackageWorkVolumeDao;
import com.foremen.dao.PackageWorksDefaultsDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.WorkPriceDao;
import com.foremen.dao.model.AssortmentPositionEntity;
import com.foremen.dao.model.AssortmentPositionPriceEntity;
import com.foremen.dao.model.OfferPackageEntity;
import com.foremen.dao.model.PackageWorkVolumeEntity;
import com.foremen.dao.model.PackageWorksDefaultsEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.dao.model.WorkPriceEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.service.pricing.PackagePriceCalculator;
import com.foremen.service.pricing.PackageZlM2Resolver;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-16 (R1.5, R2.5, R2.6, R6.2, R6.3): reads and saves the package works table.
 *
 * <p>The table is not a CRUD resource. The assortment permission ({@code PACKAGE_ASSORTMENT}) guards the
 * controller. A save runs in one transaction: it applies the volumes, the package overrides and the global
 * defaults, recalculates {@code offer_packages.zl_m2} of every active package with
 * {@link PackagePriceCalculator}, and writes one audit entry per changed package (plus one for the defaults).
 */
@Service
@RequiredArgsConstructor
public class PackageWorksService {

    static final String AUDIT_OPERATION = "UPDATE_PACKAGE_WORKS";
    private static final int VOLUME_SCALE = 3;

    private final OfferPackageDao offerPackageDao;
    private final WorkItemDao workItemDao;
    private final WorkPriceDao workPriceDao;
    private final PackageWorkVolumeDao volumeDao;
    private final PackageWorksDefaultsDao defaultsDao;
    private final AssortmentPositionPriceDao positionPriceDao;
    private final PackagePriceCalculator calculator;
    private final PackageZlM2Resolver packageZlM2Resolver;
    private final AuditLogDao auditLogDao;
    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public PackageWorksResponse get() {
        boolean ru = isRussianLocale();
        List<OfferPackageEntity> packages = activePackages();
        PackageWorksDefaultsEntity defaults = defaultsRow(false);
        Map<Long, BigDecimal> priceByWork = catalogPrices();
        Map<Long, Map<Long, BigDecimal>> volumesByPackage = volumesByPackage();
        Map<Long, BigDecimal> finishingByPackage = finishingPerM2(packages);

        List<PackageWorksResponse.PackageColumn> columns = new ArrayList<>();
        for (OfferPackageEntity pkg : packages) {
            BigDecimal percent = effectivePercent(pkg, defaults);
            BigDecimal design = effectiveDesign(pkg, defaults);
            PackagePriceCalculator.Result r = priceOf(pkg, volumesByPackage, priceByWork, percent, design,
                    finishingByPackage.get(pkg.getId()));
            columns.add(new PackageWorksResponse.PackageColumn(
                    pkg.getId(), pkg.getCode(), localized(ru, pkg.getNameRU(), pkg.getNamePL()),
                    pkg.getConstructionMaterialsPercent(), pkg.getDesignPricePerM2(), percent, design,
                    new PackageWorksResponse.Prices(r.worksNet(), r.worksPerM2(), r.constructionM2(),
                            r.designM2(), r.finishingM2(), r.pricePerM2())));
        }

        Map<Long, List<WorkItemEntity>> worksByCategory = new LinkedHashMap<>();
        Map<Long, WorkCategoryEntity> categories = new HashMap<>();
        List<WorkItemEntity> works = new ArrayList<>();
        workItemDao.findAll().forEach(works::add);
        works.removeIf(w -> !w.isActive() || w.getWorkCategory() == null || !w.getWorkCategory().isActive());
        works.sort(Comparator
                .comparing((WorkItemEntity w) -> w.getWorkCategory().getOrderNo())
                .thenComparing(w -> w.getWorkCategory().getId())
                .thenComparing(WorkItemEntity::getCode, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(WorkItemEntity::getNamePL));
        for (WorkItemEntity w : works) {
            WorkCategoryEntity c = w.getWorkCategory();
            categories.put(c.getId(), c);
            worksByCategory.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(w);
        }

        List<PackageWorksResponse.Group> groups = new ArrayList<>();
        for (Map.Entry<Long, List<WorkItemEntity>> e : worksByCategory.entrySet()) {
            WorkCategoryEntity c = categories.get(e.getKey());
            List<PackageWorksResponse.Work> rows = new ArrayList<>();
            for (WorkItemEntity w : e.getValue()) {
                Map<Long, BigDecimal> cells = new LinkedHashMap<>();
                for (OfferPackageEntity pkg : packages) {
                    BigDecimal v = volumesByPackage.getOrDefault(pkg.getId(), Map.of()).get(w.getId());
                    if (v != null) {
                        cells.put(pkg.getId(), v);
                    }
                }
                rows.add(new PackageWorksResponse.Work(
                        w.getId(), w.getCode(), localized(ru, w.getNameRU(), w.getNamePL()),
                        w.getUnit() == null ? null : localized(ru, w.getUnit().getNameRU(), w.getUnit().getNamePL()),
                        priceByWork.get(w.getId()), cells));
            }
            groups.add(new PackageWorksResponse.Group(c.getId(), localized(ru, c.getNameRU(), c.getNamePL()), rows));
        }
        return new PackageWorksResponse(columns, groups,
                new PackageWorksResponse.Defaults(defaults.getConstructionMaterialsPercent(),
                        defaults.getDesignPricePerM2()));
    }

    @Transactional
    public PackageWorksResponse save(PackageWorksSaveRequest request) {
        List<OfferPackageEntity> packages = activePackages();
        Map<Long, OfferPackageEntity> packageById = new HashMap<>();
        packages.forEach(p -> packageById.put(p.getId(), p));
        PackageWorksDefaultsEntity defaults = defaultsRow(true);

        Map<Long, Map<String, Object>> before = snapshots(packages, defaults);
        String defaultsBefore = defaultsSnapshot(defaults);

        applyVolumes(request == null ? null : request.volumes(), packageById);
        applyOverrides(request == null ? null : request.packageOverrides(), packageById);
        if (request != null && request.defaults() != null) {
            defaults.setConstructionMaterialsPercent(
                    request.defaults().constructionPercent().setScale(2, java.math.RoundingMode.HALF_UP));
            defaults.setDesignPricePerM2(
                    request.defaults().designPricePerM2().setScale(2, java.math.RoundingMode.HALF_UP));
            defaultsDao.save(defaults);
        }
        entityManager.flush();

        Map<Long, BigDecimal> priceByWork = catalogPrices();
        Map<Long, Map<Long, BigDecimal>> volumesByPackage = volumesByPackage();
        Map<Long, BigDecimal> finishing = finishingPerM2(packages);
        for (OfferPackageEntity pkg : packages) {
            PackagePriceCalculator.Result r = priceOf(pkg, volumesByPackage, priceByWork,
                    effectivePercent(pkg, defaults), effectiveDesign(pkg, defaults), finishing.get(pkg.getId()));
            pkg.setZlM2(r.pricePerM2());
        }
        entityManager.flush();

        Map<Long, Map<String, Object>> after = snapshots(packages, defaults);
        for (OfferPackageEntity pkg : packages) {
            String b = toJson(before.get(pkg.getId()));
            String a = toJson(after.get(pkg.getId()));
            if (!Objects.equals(b, a)) {
                writeAudit(OfferPackageEntity.class.getSimpleName(), pkg.getId(), b, a);
            }
        }
        String defaultsAfter = defaultsSnapshot(defaults);
        if (!Objects.equals(defaultsBefore, defaultsAfter)) {
            writeAudit(PackageWorksDefaultsEntity.class.getSimpleName(), defaults.getId(), defaultsBefore,
                    defaultsAfter);
        }
        return get();
    }

    // ------------------------------------------------------------------------------------------

    private void applyVolumes(List<PackageWorksSaveRequest.VolumeChange> changes,
            Map<Long, OfferPackageEntity> packageById) {
        if (changes == null || changes.isEmpty()) {
            return;
        }
        Map<String, PackageWorkVolumeEntity> existing = new HashMap<>();
        for (PackageWorkVolumeEntity v : volumeDao.findAll()) {
            existing.put(key(v.getOfferPackage().getId(), v.getWorkItem().getId()), v);
        }
        // The last change per cell wins.
        Map<String, PackageWorksSaveRequest.VolumeChange> lastByCell = new LinkedHashMap<>();
        for (PackageWorksSaveRequest.VolumeChange c : changes) {
            if (c.packageId() == null || c.workItemId() == null) {
                throw bad("error.packageWorks.cell.required");
            }
            if (!packageById.containsKey(c.packageId())) {
                throw bad("error.packageWorks.package.unknown", c.packageId());
            }
            if (c.volume() != null) {
                if (c.volume().signum() < 0) {
                    throw bad("error.packageWorks.volume.invalid");
                }
                if (c.volume().stripTrailingZeros().scale() > VOLUME_SCALE) {
                    throw bad("error.packageWorks.volume.invalid");
                }
            }
            lastByCell.put(key(c.packageId(), c.workItemId()), c);
        }
        Map<Long, WorkItemEntity> workById = new HashMap<>();
        for (WorkItemEntity w : workItemDao.findAll()) {
            workById.put(w.getId(), w);
        }
        for (Map.Entry<String, PackageWorksSaveRequest.VolumeChange> e : lastByCell.entrySet()) {
            PackageWorksSaveRequest.VolumeChange c = e.getValue();
            WorkItemEntity work = workById.get(c.workItemId());
            if (work == null) {
                throw bad("error.packageWorks.work.unknown", c.workItemId());
            }
            PackageWorkVolumeEntity row = existing.get(e.getKey());
            if (c.volume() == null) {
                if (row != null) {
                    volumeDao.delete(row);
                }
                continue;
            }
            BigDecimal volume = c.volume().setScale(VOLUME_SCALE, java.math.RoundingMode.UNNECESSARY);
            if (row == null) {
                row = new PackageWorkVolumeEntity();
                row.setOfferPackage(packageById.get(c.packageId()));
                row.setWorkItem(work);
            }
            row.setVolume(volume);
            volumeDao.save(row);
        }
    }

    private void applyOverrides(List<PackageWorksSaveRequest.PackageOverride> overrides,
            Map<Long, OfferPackageEntity> packageById) {
        if (overrides == null) {
            return;
        }
        for (PackageWorksSaveRequest.PackageOverride o : overrides) {
            OfferPackageEntity pkg = o.packageId() == null ? null : packageById.get(o.packageId());
            if (pkg == null) {
                throw bad("error.packageWorks.package.unknown", o.packageId());
            }
            pkg.setConstructionMaterialsPercent(o.constructionPercent() == null ? null
                    : o.constructionPercent().setScale(2, java.math.RoundingMode.HALF_UP));
            pkg.setDesignPricePerM2(o.designPricePerM2() == null ? null
                    : o.designPricePerM2().setScale(2, java.math.RoundingMode.HALF_UP));
        }
    }

    private PackagePriceCalculator.Result priceOf(OfferPackageEntity pkg,
            Map<Long, Map<Long, BigDecimal>> volumesByPackage, Map<Long, BigDecimal> priceByWork,
            BigDecimal percent, BigDecimal design, BigDecimal finishingPerM2) {
        List<PackagePriceCalculator.WorkLine> lines = new ArrayList<>();
        for (Map.Entry<Long, BigDecimal> e : volumesByPackage.getOrDefault(pkg.getId(), Map.of()).entrySet()) {
            lines.add(new PackagePriceCalculator.WorkLine(e.getValue(), priceByWork.get(e.getKey())));
        }
        return calculator.compute(lines, percent, design, finishingPerM2);
    }

    /** Finishing materials per m² of each package: the MAX band of the package assortment (FOR-05-04-UI). */
    private Map<Long, BigDecimal> finishingPerM2(List<OfferPackageEntity> packages) {
        Map<Long, List<PackageZlM2Resolver.Contribution>> byPackage = new HashMap<>();
        for (AssortmentPositionPriceEntity price : positionPriceDao.findAll()) {
            AssortmentPositionEntity position = price.getPosition();
            if (position == null || position.getGroup() == null || price.getOfferPackage() == null) {
                continue;
            }
            BigDecimal qty = price.getMaxQty() != null ? price.getMaxQty() : position.getGroup().getReferenceQty();
            byPackage.computeIfAbsent(price.getOfferPackage().getId(), k -> new ArrayList<>())
                    .add(new PackageZlM2Resolver.Contribution(price.getMaxPrice(), qty));
        }
        Map<Long, BigDecimal> out = new HashMap<>();
        for (OfferPackageEntity pkg : packages) {
            out.put(pkg.getId(), packageZlM2Resolver.packageZlM2(byPackage.getOrDefault(pkg.getId(), List.of())));
        }
        return out;
    }

    private Map<Long, BigDecimal> catalogPrices() {
        Map<Long, BigDecimal> out = new HashMap<>();
        for (WorkPriceEntity p : workPriceDao.findAll()) {
            out.put(p.getWorkItem().getId(), p.getNetPrice());
        }
        return out;
    }

    private Map<Long, Map<Long, BigDecimal>> volumesByPackage() {
        Map<Long, Map<Long, BigDecimal>> out = new HashMap<>();
        for (PackageWorkVolumeEntity v : volumeDao.findAll()) {
            out.computeIfAbsent(v.getOfferPackage().getId(), k -> new LinkedHashMap<>())
                    .put(v.getWorkItem().getId(), v.getVolume());
        }
        return out;
    }

    private List<OfferPackageEntity> activePackages() {
        List<OfferPackageEntity> list = new ArrayList<>();
        offerPackageDao.findAll().forEach(list::add);
        list.removeIf(p -> !p.isActive());
        list.sort(Comparator.comparing(OfferPackageEntity::getOrderNo).thenComparing(OfferPackageEntity::getId));
        return list;
    }

    /** The single defaults row; a missing row is created on save and read as the entity defaults on get. */
    private PackageWorksDefaultsEntity defaultsRow(boolean createIfMissing) {
        List<PackageWorksDefaultsEntity> rows = defaultsDao.findAll();
        if (!rows.isEmpty()) {
            return rows.get(0);
        }
        PackageWorksDefaultsEntity fresh = new PackageWorksDefaultsEntity();
        return createIfMissing ? defaultsDao.save(fresh) : fresh;
    }

    private static BigDecimal effectivePercent(OfferPackageEntity pkg, PackageWorksDefaultsEntity d) {
        return pkg.getConstructionMaterialsPercent() != null
                ? pkg.getConstructionMaterialsPercent() : d.getConstructionMaterialsPercent();
    }

    private static BigDecimal effectiveDesign(OfferPackageEntity pkg, PackageWorksDefaultsEntity d) {
        return pkg.getDesignPricePerM2() != null ? pkg.getDesignPricePerM2() : d.getDesignPricePerM2();
    }

    // --- audit ---------------------------------------------------------------------------------

    private Map<Long, Map<String, Object>> snapshots(List<OfferPackageEntity> packages,
            PackageWorksDefaultsEntity defaults) {
        Map<Long, Map<Long, BigDecimal>> volumes = volumesByPackage();
        Map<Long, Map<String, Object>> out = new HashMap<>();
        for (OfferPackageEntity pkg : packages) {
            Map<String, Object> s = new LinkedHashMap<>();
            Map<String, String> vols = new java.util.TreeMap<>();
            volumes.getOrDefault(pkg.getId(), Map.of())
                    .forEach((workId, v) -> vols.put(String.valueOf(workId), v.toPlainString()));
            s.put("code", pkg.getCode());
            s.put("volumes", vols);
            s.put("constructionPercent", plain(pkg.getConstructionMaterialsPercent()));
            s.put("designPricePerM2", plain(pkg.getDesignPricePerM2()));
            s.put("zlM2", plain(pkg.getZlM2()));
            out.put(pkg.getId(), s);
        }
        return out;
    }

    private String defaultsSnapshot(PackageWorksDefaultsEntity d) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("constructionPercent", plain(d.getConstructionMaterialsPercent()));
        s.put("designPricePerM2", plain(d.getDesignPricePerM2()));
        return toJson(s);
    }

    private static String plain(BigDecimal v) {
        return v == null ? null : v.toPlainString();
    }

    private void writeAudit(String entityClass, Long entityId, String before, String after) {
        AuditLogEntity audit = new AuditLogEntity();
        audit.setEntityClass(entityClass);
        audit.setEntityId(entityId);
        audit.setOperation(AUDIT_OPERATION);
        audit.setPerformedBy(currentUser());
        audit.setPerformedAt(LocalDateTime.now());
        audit.setSnapshotBefore(before);
        audit.setSnapshotAfter(after);
        auditLogDao.save(audit);
    }

    private static String toJson(Object value) {
        try {
            return AdminService.AUDIT_OBJECT_MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{\"error\":\"serialization_failed\"}";
        }
    }

    private static String currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && auth.getName() != null ? auth.getName() : "SYSTEM";
    }

    private static String key(Long packageId, Long workItemId) {
        return packageId + ":" + workItemId;
    }

    private static ForemenApiException bad(String messageCode, Object... params) {
        return new ForemenApiException(HttpStatus.BAD_REQUEST, messageCode, params);
    }

    private static boolean isRussianLocale() {
        Locale locale = LocaleContextHolder.getLocale();
        return locale != null && "ru".equalsIgnoreCase(locale.getLanguage());
    }

    private static String localized(boolean ru, String nameRu, String namePl) {
        return ru ? nameRu : namePl;
    }
}
