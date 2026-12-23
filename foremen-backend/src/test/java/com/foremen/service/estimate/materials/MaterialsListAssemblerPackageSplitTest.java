package com.foremen.service.estimate.materials;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.ConsumptionBasis;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.service.estimate.matrix.BranchSubtotals;
import com.foremen.service.estimate.matrix.CellDto;
import com.foremen.service.estimate.matrix.EstimateMatrixDto;
import com.foremen.service.estimate.matrix.EstimateMatrixRoomDto;
import com.foremen.service.estimate.matrix.FillState;
import com.foremen.service.estimate.matrix.MaterialLineDto;
import com.foremen.service.estimate.matrix.MoneyRange;
import com.foremen.service.estimate.matrix.WorkRowDto;
import com.foremen.service.estimate.matrix.WorkTypeGroupDto;

/**
 * FOR-11-08 task 2.1 (R1.1-R1.4): rows folded from {@code appliedFromPackage} lines and the other rows of
 * one material stay separate rows with the keys {@code M:<id>:PKG} and {@code M:<id>}.
 */
class MaterialsListAssemblerPackageSplitTest {

    private static MaterialLineDto line(long id, String qty, boolean pkg) {
        return new MaterialLineDto(id, ConsumptionBranch.finishing, 7L, "tile",
                BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, 50L, "Tile", new BigDecimal("10.00"), "m2",
                new BigDecimal(qty), false, ConsumptionBasis.PER_ROOM, pkg, null, false);
    }

    private static CellDto cell(long workItemId, long roomId, MaterialLineDto line) {
        return new CellDto(workItemId, roomId, true, BigDecimal.ONE, "floorArea", "floorArea", false, false,
                BigDecimal.ZERO, List.of(line), MoneyRange.ZERO, FillState.filled);
    }

    private static MaterialsListDto assemble(MaterialLineDto a, MaterialLineDto b) {
        WorkRowDto work = new WorkRowDto(1L, "work", List.of(),
                List.of(cell(1L, 100L, a), cell(1L, 101L, b)), BigDecimal.ZERO, MoneyRange.ZERO);
        WorkTypeGroupDto group = new WorkTypeGroupDto(
                1L, "cat", List.of(work), BranchSubtotals.ZERO, BigDecimal.ZERO, MoneyRange.ZERO);
        EstimateMatrixDto matrix = new EstimateMatrixDto(1L, true,
                List.of(new EstimateMatrixRoomDto(100L, "a", null, null),
                        new EstimateMatrixRoomDto(101L, "b", null, null)),
                List.of(group), BranchSubtotals.ZERO, new BigDecimal("100.00"), BigDecimal.ZERO, MoneyRange.ZERO, null);
        return MaterialsListAssembler.project(matrix, new BigDecimal("23.00"), null, false);
    }

    private static List<MaterialRowDto> finishingRows(MaterialsListDto dto) {
        return dto.branches().stream().filter(g -> g.branch() == ConsumptionBranch.finishing)
                .flatMap(g -> g.rows().stream()).toList();
    }

    @Test
    @DisplayName("20 m2 from the package and 10 m2 outside it make two rows with their own keys")
    void packageAndOverPackageRowsAreSeparate() {
        List<MaterialRowDto> rows = finishingRows(assemble(line(1L, "20", true), line(2L, "10", false)));

        assertThat(rows).hasSize(2);
        MaterialRowDto pkg = rows.stream().filter(MaterialRowDto::pkg).findFirst().orElseThrow();
        MaterialRowDto rest = rows.stream().filter(r -> !r.pkg()).findFirst().orElseThrow();
        assertThat(pkg.sourceKey()).isEqualTo("M:50:PKG");
        assertThat(pkg.effectiveTotalQty()).isEqualByComparingTo("20");
        assertThat(rest.sourceKey()).isEqualTo("M:50");
        assertThat(rest.effectiveTotalQty()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("bugfix D3: the package row is priced 0, the over-package row keeps its catalog price")
    void packageRowIsPricedZero() {
        List<MaterialRowDto> rows = finishingRows(assemble(line(1L, "20", true), line(2L, "10", false)));
        MaterialRowDto pkg = rows.stream().filter(MaterialRowDto::pkg).findFirst().orElseThrow();
        MaterialRowDto rest = rows.stream().filter(r -> !r.pkg()).findFirst().orElseThrow();
        assertThat(pkg.netUnitPrice()).isEqualByComparingTo("0");
        assertThat(pkg.rowTotalPrice().net()).isEqualByComparingTo("0");
        assertThat(rest.netUnitPrice()).isEqualByComparingTo("10.00");
        assertThat(rest.rowTotalPrice().net()).isEqualByComparingTo("100.00");
    }

    private static MaterialLineDto placeholder(long id, String qty, boolean pkg) {
        return new MaterialLineDto(id, ConsumptionBranch.finishing, 7L, "tile",
                BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, null, null, null, "m2",
                new BigDecimal(qty), false, ConsumptionBasis.PER_ROOM, pkg, null, false);
    }

    @Test
    @DisplayName("bugfix D2: placeholder lines of one type split into T:<type>:PKG and T:<type> rows")
    void placeholderPackageAndOverPackageRowsAreSeparate() {
        WorkRowDto work = new WorkRowDto(1L, "work", List.of(),
                List.of(cell(1L, 100L, placeholder(1L, "20", true)), cell(1L, 101L, placeholder(2L, "10", false))),
                BigDecimal.ZERO, MoneyRange.ZERO);
        WorkTypeGroupDto group = new WorkTypeGroupDto(
                1L, "cat", List.of(work), BranchSubtotals.ZERO, BigDecimal.ZERO, MoneyRange.ZERO);
        EstimateMatrixDto matrix = new EstimateMatrixDto(1L, true,
                List.of(new EstimateMatrixRoomDto(100L, "a", null, null),
                        new EstimateMatrixRoomDto(101L, "b", null, null)),
                List.of(group), BranchSubtotals.ZERO, new BigDecimal("100.00"), BigDecimal.ZERO, MoneyRange.ZERO, null);
        List<PlaceholderRowDto> rows = MaterialsListAssembler.placeholders(matrix);
        assertThat(rows).extracting(PlaceholderRowDto::sourceKey).containsExactly("T:7:PKG", "T:7");
        assertThat(rows.get(0).qty()).isEqualByComparingTo("20");
        assertThat(rows.get(1).qty()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("FOR-05-16 R5.1: the package consumption line yields a row with packageConsumption = true")
    void packageConsumptionFlagIsExposed() {
        MaterialLineDto consumption = new MaterialLineDto(1L, ConsumptionBranch.construction, 7L, "package",
                BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, 50L, "Package consumption",
                new BigDecimal("10.00"), "szt", BigDecimal.ONE, false, ConsumptionBasis.PER_ROOM, true, null,
                false, false, null, true);
        MaterialLineDto regular = line(2L, "10", false);
        MaterialsListDto dto = assemble(consumption, regular);

        List<MaterialRowDto> all = dto.branches().stream().flatMap(g -> g.rows().stream()).toList();
        assertThat(all).filteredOn(MaterialRowDto::packageConsumption).hasSize(1)
                .allMatch(r -> r.branch() == ConsumptionBranch.construction);
        assertThat(finishingRows(dto)).noneMatch(MaterialRowDto::packageConsumption);
    }

    @Test
    @DisplayName("a material without package lines keeps its single M:<id> row")
    void nonPackageMaterialUnchanged() {
        List<MaterialRowDto> rows = finishingRows(assemble(line(1L, "20", false), line(2L, "10", false)));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).sourceKey()).isEqualTo("M:50");
        assertThat(rows.get(0).pkg()).isFalse();
        assertThat(rows.get(0).effectiveTotalQty()).isEqualByComparingTo("30");
    }
}
