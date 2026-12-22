package com.foremen.service.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkItemEntity;

/** Bug item 31: the finishing-electrics category is always the last schedule row. */
class ScheduleRowDerivationFinishingElectricsTest {

    private static EstimateLineEntity line(long categoryId, String code, int orderNo) {
        WorkCategoryEntity category = new WorkCategoryEntity();
        category.setId(categoryId);
        category.setCode(code);
        category.setOrderNo(orderNo);
        WorkItemEntity item = new WorkItemEntity();
        item.setWorkCategory(category);
        EstimateLineEntity line = new EstimateLineEntity();
        line.setWorkItem(item);
        line.setValueNet(BigDecimal.TEN);
        return line;
    }

    @Test
    void finishingElectricsIsLastEvenWithSmallerOrderNo() {
        var rows = ScheduleRowDerivation.deriveRows(List.of(
                line(6, "ELECTRICAL_FINISH", 6),
                line(7, "TILING", 7),
                line(10, "FLOORS", 10),
                line(1, "PRELIMINARY", 1)));

        assertThat(rows).extracting(r -> r.category().getCode())
                .containsExactly("PRELIMINARY", "TILING", "FLOORS", "ELECTRICAL_FINISH");
    }
}
