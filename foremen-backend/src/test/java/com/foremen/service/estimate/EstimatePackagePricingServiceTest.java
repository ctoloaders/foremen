package com.foremen.service.estimate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkPackageOverrideDao;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.OfferPackageEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.dao.model.WorkPackageOverrideEntity;

/**
 * FOR-05-04 additional tasks (tasks 2 and 4): {@link EstimatePackagePricingService} prices an
 * estimate as package price per m2 x room floor area + works not covered by the package, and feeds
 * the same figure to the offer totals.
 */
@Tag("Feature: FOR-05-04-additional-tasks, package pricing service")
class EstimatePackagePricingServiceTest {

    private static final Long PROJECT_ID = 5L;
    private static final Long PACKAGE_ID = 9L;

    private final RoomDao roomDao = mock(RoomDao.class);
    private final WorkPackageOverrideDao overrideDao = mock(WorkPackageOverrideDao.class);
    private final EstimatePackagePricingService service = new EstimatePackagePricingService(roomDao, overrideDao);

    @Test
    @DisplayName("no applied package: empty (price-list calculation only)")
    void noPackageIsEmpty() {
        EstimateEntity estimate = estimate(false);

        assertThat(service.pricingOf(estimate)).isEmpty();
        assertThat(service.clientPricesOf(estimate)).isEmpty();
    }

    @Test
    @DisplayName("applied package: zlM2 x summed room area + net of works beyond the package")
    void packageTotalPlusExtras() {
        wireRoomsAndMembership();
        EstimateEntity estimate = estimate(true);
        estimate.getLines().add(packageLine(100L, 1L, "500.00", "2"));   // member of the package -> covered
        estimate.getLines().add(line(101L, 2L, "40.00", "3"));    // not a member -> extra 120.00

        EstimatePackagePricing.Result r = service.pricingOf(estimate).orElseThrow();

        assertThat(r.areaM2()).isEqualByComparingTo("50.00");              // 20.00 + 30.00
        assertThat(r.packageSubtotal()).isEqualByComparingTo("60000.00");  // 1200 x 50
        assertThat(r.extrasSubtotal()).isEqualByComparingTo("120.00");
        assertThat(r.total()).isEqualByComparingTo("60120.00");
    }

    @Test
    @DisplayName("offer client prices sum to the same total: extras by line id + package subtotal entry")
    void offerPricesMatchEstimateTotal() {
        wireRoomsAndMembership();
        EstimateEntity estimate = estimate(true);
        estimate.getLines().add(packageLine(100L, 1L, "500.00", "2"));
        estimate.getLines().add(line(101L, 2L, "40.00", "3"));

        Map<Long, BigDecimal> prices = service.clientPricesOf(estimate).orElseThrow();

        assertThat(prices.get(100L)).as("In_Package_Work is priced 0 per line").isEqualByComparingTo("0");
        assertThat(prices.get(101L)).isEqualByComparingTo("120.00");
        assertThat(prices.get(EstimatePackagePricingService.PACKAGE_PRICE_KEY)).isEqualByComparingTo("60000.00");
        assertThat(prices.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(service.pricingOf(estimate).orElseThrow().total());
    }

    @Test
    @DisplayName("FOR-05-15: a MANUAL line of a member work is over-package and priced at its net")
    void manualMemberLineIsOverPackage() {
        wireRoomsAndMembership();
        EstimateEntity estimate = estimate(true);
        estimate.getLines().add(packageLine(100L, 1L, "500.00", "2"));
        estimate.getLines().add(line(102L, 1L, "500.00", "2"));   // same member work, added by hand
        Map<Long, BigDecimal> prices = service.clientPricesOf(estimate).orElseThrow();
        assertThat(prices.get(100L)).isEqualByComparingTo("0");
        assertThat(prices.get(102L)).isEqualByComparingTo("1000.00");
        EstimatePackagePricing.Result r = service.pricingOf(estimate).orElseThrow();
        assertThat(r.extrasSubtotal()).isEqualByComparingTo("1000.00");
        assertThat(r.total()).isEqualByComparingTo("61000.00");
        assertThat(prices.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(r.total());
    }

    @Test
    @DisplayName("N8: a client-approved over-package material adds retailNet x quantity to the offer prices")
    void overPackageMaterialChoiceIsPartOfTheOfferPrices() {
        wireRoomsAndMembership();
        EstimateEntity estimate = estimate(true);
        EstimateLineEntity extra = line(101L, 2L, "40.00", "3");
        estimate.getLines().add(extra);
        com.foremen.dao.model.EstimateLineRoomQtyEntity cell = new com.foremen.dao.model.EstimateLineRoomQtyEntity();
        cell.setQuantity(new BigDecimal("3"));
        cell.setLine(extra);
        extra.getRoomQtys().add(cell);
        cell.getMaterials().add(finishingRow(cell, true, false, "100.00"));   // over-package, approved -> 2 x 3 x 100
        cell.getMaterials().add(finishingRow(cell, true, true, "100.00"));    // package row: not counted
        cell.getMaterials().add(finishingRow(cell, false, false, "100.00"));  // not approved by the client: not counted
        assertThat(service.materialSurchargeOf(estimate)).isEqualByComparingTo("600.00");
        Map<Long, BigDecimal> prices = service.clientPricesOf(estimate).orElseThrow();
        assertThat(prices.get(EstimatePackagePricingService.MATERIAL_SURCHARGE_KEY)).isEqualByComparingTo("600.00");
        assertThat(prices.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(service.pricingOf(estimate).orElseThrow().total().add(new BigDecimal("600.00")));
    }

    @Test
    @DisplayName("N8: no surcharge entry without a package or without an approved over-package material")
    void noSurchargeEntryWhenNothingIsOverPackage() {
        wireRoomsAndMembership();
        assertThat(service.materialSurchargeOf(estimate(false))).isEqualByComparingTo("0");
        assertThat(service.clientPricesOf(estimate(true)).orElseThrow())
                .doesNotContainKey(EstimatePackagePricingService.MATERIAL_SURCHARGE_KEY);
    }

    @Test
    @DisplayName("FOR-05-16: two prices and the summary figures: package vs over-package works, construction, additional finishing")
    void overPackageFigures() {
        wireRoomsAndMembership();
        EstimateEntity estimate = estimate(true);
        EstimateLineEntity pkg = packageLine(100L, 1L, "500.00", "2");        // package works value 1000
        EstimateLineEntity extra = line(101L, 2L, "40.00", "3");               // over-package works 120
        estimate.getLines().add(pkg);
        estimate.getLines().add(extra);
        com.foremen.dao.model.EstimateLineRoomQtyEntity pkgCell = cell(pkg, "2");
        com.foremen.dao.model.EstimateLineRoomQtyEntity extraCell = cell(extra, "3");
        // package consumption row (construction, package type): 200
        com.foremen.dao.model.ConstructionMaterialTypeEntity packageType = new com.foremen.dao.model.ConstructionMaterialTypeEntity();
        packageType.setPackageConsumption(true);
        com.foremen.dao.model.EstimateLineRoomMaterialEntity consumption = row(pkgCell,
                com.foremen.dao.model.ConsumptionBranch.construction, "1", "200", "200", true);
        consumption.setConstructionType(packageType);
        consumption.setConsumptionBasis(com.foremen.dao.model.ConsumptionBasis.PER_ROOM);
        pkgCell.getMaterials().add(consumption);
        // package finishing 5 pcs, additional finishing 2 x 3 x [10..20], over-package construction 3 x [5..6]
        com.foremen.dao.model.EstimateLineRoomMaterialEntity pkgFinishing = row(pkgCell,
                com.foremen.dao.model.ConsumptionBranch.finishing, "5", "10", "10", true);
        pkgFinishing.setConsumptionBasis(com.foremen.dao.model.ConsumptionBasis.PER_ROOM);
        pkgCell.getMaterials().add(pkgFinishing);
        extraCell.getMaterials().add(row(extraCell, com.foremen.dao.model.ConsumptionBranch.finishing, "2", "10", "20", false));
        extraCell.getMaterials().add(row(extraCell, com.foremen.dao.model.ConsumptionBranch.construction, "1", "5", "6", false));

        EstimatePackagePricing.OverPackage over = service.overPackageOf(estimate).orElseThrow();
        assertThat(over.packageWorksValue()).isEqualByComparingTo("1000.00");
        assertThat(over.packageConsumption()).isEqualByComparingTo("200.00");
        assertThat(over.packageFinishingQty()).isEqualByComparingTo("5");
        assertThat(over.overPackageWorks()).isEqualByComparingTo("120.00");
        assertThat(over.finishingMin()).isEqualByComparingTo("60.00");
        assertThat(over.finishingMax()).isEqualByComparingTo("120.00");
        assertThat(over.constructionMin()).isEqualByComparingTo("15.00");
        assertThat(over.constructionMax()).isEqualByComparingTo("18.00");
        assertThat(over.priceMin()).isEqualByComparingTo("195.00");
        assertThat(over.priceMax()).isEqualByComparingTo("258.00");
        assertThat(service.pricingOf(estimate).orElseThrow().packageSubtotal()).isEqualByComparingTo("60000.00");
        assertThat(service.overPackageOf(estimate(false))).isEmpty();
    }

    private static com.foremen.dao.model.EstimateLineRoomQtyEntity cell(EstimateLineEntity line, String qty) {
        com.foremen.dao.model.EstimateLineRoomQtyEntity cell = new com.foremen.dao.model.EstimateLineRoomQtyEntity();
        cell.setQuantity(new BigDecimal(qty));
        cell.setLine(line);
        line.getRoomQtys().add(cell);
        return cell;
    }

    private static com.foremen.dao.model.EstimateLineRoomMaterialEntity row(
            com.foremen.dao.model.EstimateLineRoomQtyEntity cell, com.foremen.dao.model.ConsumptionBranch branch,
            String norm, String min, String max, boolean fromPackage) {
        com.foremen.dao.model.EstimateLineRoomMaterialEntity m = new com.foremen.dao.model.EstimateLineRoomMaterialEntity();
        m.setRoomQty(cell);
        m.setBranch(branch);
        m.setNormQty(new BigDecimal(norm));
        m.setRangeMin(new BigDecimal(min));
        m.setRangeMax(new BigDecimal(max));
        m.setAppliedFromPackage(fromPackage);
        return m;
    }

    private static com.foremen.dao.model.EstimateLineRoomMaterialEntity finishingRow(
            com.foremen.dao.model.EstimateLineRoomQtyEntity cell, boolean approved, boolean fromPackage, String net) {
        com.foremen.dao.model.EstimateLineRoomMaterialEntity m = new com.foremen.dao.model.EstimateLineRoomMaterialEntity();
        m.setRoomQty(cell);
        m.setBranch(com.foremen.dao.model.ConsumptionBranch.finishing);
        m.setClientApproved(approved);
        m.setAppliedFromPackage(fromPackage);
        m.setNormQty(new BigDecimal("2"));
        com.foremen.dao.model.FinishingMaterialEntity product = new com.foremen.dao.model.FinishingMaterialEntity();
        product.setRetailNet(new BigDecimal(net));
        m.setConcreteFinishingMaterial(product);
        return m;
    }

    @Test
    @DisplayName("FOR-05-15: without a package every line keeps its price-list net")
    void removedPackageLeavesPriceListPrices() {
        EstimateEntity estimate = estimate(false);
        estimate.getLines().add(packageLine(100L, 1L, "500.00", "2"));
        assertThat(service.clientPricesOf(estimate)).isEmpty();
    }

    @Test
    @DisplayName("FOR-05-15: the package quantity is maxQty, falling back to the group referenceQty")
    void packageQtyPrefersMaxQty() {
        com.foremen.dao.model.AssortmentPositionPriceEntity price = new com.foremen.dao.model.AssortmentPositionPriceEntity();
        assertThat(EstimateAssignmentService.packageQtyOf(price, new BigDecimal("20"))).isEqualByComparingTo("20");
        price.setMaxQty(new BigDecimal("12"));
        assertThat(EstimateAssignmentService.packageQtyOf(price, new BigDecimal("20"))).isEqualByComparingTo("12");
        assertThat(EstimateAssignmentService.packageQtyOf(price, null)).isEqualByComparingTo("12");
        assertThat(EstimateAssignmentService.packageQtyOf(null, null)).isEqualByComparingTo("0");
    }

    private static EstimateLineEntity packageLine(Long id, Long workId, String unitPrice, String qty) {
        EstimateLineEntity line = line(id, workId, unitPrice, qty);
        line.setOrigin(com.foremen.dao.model.LineOrigin.PACKAGE);
        return line;
    }

    private void wireRoomsAndMembership() {
        RoomEntity r1 = new RoomEntity();
        r1.setFloorArea(new BigDecimal("20.00"));
        RoomEntity r2 = new RoomEntity();
        r2.setFloorArea(new BigDecimal("30.00"));
        when(roomDao.findByProjectId(PROJECT_ID)).thenReturn(List.of(r1, r2));
        WorkPackageOverrideEntity member = new WorkPackageOverrideEntity();
        member.setMember(true);
        member.setWorkItem(work(1L));
        member.setOfferPackage(offerPackage());
        WorkPackageOverrideEntity notMember = new WorkPackageOverrideEntity();
        notMember.setMember(false);
        notMember.setWorkItem(work(2L));
        notMember.setOfferPackage(offerPackage());
        when(overrideDao.findAllWithWorkItemAndPackage()).thenReturn(List.of(member, notMember));
    }

    private EstimateEntity estimate(boolean packageApplied) {
        ProjectEntity project = new ProjectEntity();
        project.setId(PROJECT_ID);
        project.setPackageApplied(packageApplied);
        project.setOfferPackage(packageApplied ? offerPackage() : null);
        EstimateEntity estimate = new EstimateEntity();
        estimate.setId(1L);
        estimate.setProject(project);
        return estimate;
    }

    private static OfferPackageEntity offerPackage() {
        OfferPackageEntity p = new OfferPackageEntity();
        p.setId(PACKAGE_ID);
        p.setCode("STANDARD");
        p.setZlM2(new BigDecimal("1200.00"));
        return p;
    }

    private static WorkItemEntity work(Long id) {
        WorkItemEntity w = new WorkItemEntity();
        w.setId(id);
        return w;
    }

    private static EstimateLineEntity line(Long id, Long workId, String unitPrice, String qty) {
        EstimateLineEntity line = new EstimateLineEntity();
        line.setId(id);
        line.setWorkItem(work(workId));
        line.setUnitPrice(new BigDecimal(unitPrice));
        line.setQuantity(new BigDecimal(qty));
        return line;
    }
}
