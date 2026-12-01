package com.foremen.service.estimate.matrix;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class WorkCodeOrderTest {

    @Test
    void dottedSegmentsCompareAsNumbers() {
        List<String> codes = new ArrayList<>(List.of("1.10", "1.2", "1.1", "1.11", "1.9", "2", "1.3"));
        codes.sort(WorkCodeOrder::compare);
        assertThat(codes).containsExactly("1.1", "1.2", "1.3", "1.9", "1.10", "1.11", "2");
    }

    @Test
    void missingCodeSortsLastAndLeadingZerosDoNotChangeTheNumber() {
        assertThat(WorkCodeOrder.compare(null, "1.1")).isPositive();
        assertThat(WorkCodeOrder.compare("  ", "1.1")).isPositive();
        assertThat(WorkCodeOrder.compare("1.01", "1.1")).isZero();
        assertThat(WorkCodeOrder.compare("1.1", "1.1.1")).isNegative();
    }
}
