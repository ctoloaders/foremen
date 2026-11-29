package com.foremen.service.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.foremen.service.schedule.RoomAllocator.Allocation;
import com.foremen.service.schedule.RoomAllocator.WorkerRef;

class RoomAllocatorTest {

    @Test
    void oneWorkerTakesEveryRoom() {
        List<Allocation> allocated = RoomAllocator.allocate(
                List.of(room(1, "2.3", 10, 1, "100"), room(1, "2.3", 10, 2, "50")),
                List.of(new WorkerRef(7, Set.of(10L))),
                Map.of(),
                new BigDecimal("2000"));

        assertThat(allocated).extracting(Allocation::memberId).containsOnly(7L);
        assertThat(allocated).hasSize(2);
    }

    @Test
    void severalWorkersDoNotShareARoom() {
        List<Allocation> allocated = RoomAllocator.allocate(
                List.of(
                        room(1, "2.3", 10, 1, "100"),
                        room(1, "2.3", 10, 2, "400"),
                        room(1, "2.3", 10, 3, "100")),
                List.of(new WorkerRef(2, Set.of(10L)), new WorkerRef(9, Set.of(10L))),
                Map.of(),
                new BigDecimal("2000"));

        assertThat(allocated).hasSize(3);
        assertThat(allocated.stream().map(item -> item.room().roomId()).distinct()).hasSize(3);
        assertThat(allocated).extracting(Allocation::memberId).contains(2L, 9L);
    }

    @Test
    void numericCodeOrdersBeforeAllocationGroups() {
        assertThat(NaturalCodeComparator.INSTANCE.compare("2.3", "2.12")).isNegative();
    }

    private static RoomWork room(long item, String code, long category, long room, String value) {
        return new RoomWork(item, code, category, room, (int) room, BigDecimal.ONE, new BigDecimal(value));
    }
}
