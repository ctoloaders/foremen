package com.foremen.service.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.foremen.service.schedule.CapacityAllocator.Mode;
import com.foremen.service.schedule.RoomAllocator.Allocation;
import com.foremen.service.schedule.RoomAllocator.WorkerRef;

class CapacityAllocatorTest {

    private static RoomWork cell(long item, String code, long room, int value) {
        return new RoomWork(item, code, 1L, room, (int) room, BigDecimal.ONE, BigDecimal.valueOf(value));
    }

    private static final List<WorkerRef> TEAM =
            List.of(new WorkerRef(10, Set.of(1L)), new WorkerRef(20, Set.of(1L)));
    private static final Map<Long, BigDecimal> EQUAL =
            Map.of(10L, BigDecimal.valueOf(2000), 20L, BigDecimal.valueOf(2000));

    private static long owner(List<Allocation> result, long item, long room) {
        return result.stream()
                .filter(a -> a.room().workItemId() == item && a.room().roomId() == room)
                .findFirst().orElseThrow().memberId();
    }

    @Test
    void byWorkGivesWholeWorkAcrossAllRoomsToFirstWorkerThenNext() {
        List<RoomWork> works = List.of(
                cell(1, "1.1", 1, 600), cell(1, "1.1", 2, 400),
                cell(2, "1.2", 1, 500), cell(2, "1.2", 2, 500));
        List<Allocation> result = CapacityAllocator.allocate(works, TEAM, EQUAL, Mode.BY_WORK);
        assertThat(owner(result, 1, 1)).isEqualTo(10);
        assertThat(owner(result, 1, 2)).isEqualTo(10);
        assertThat(owner(result, 2, 1)).isEqualTo(20);
        assertThat(owner(result, 2, 2)).isEqualTo(20);
    }

    @Test
    void byRoomGivesAllWorksOfARoomToFirstWorkerThenNext() {
        List<RoomWork> works = List.of(
                cell(1, "1.1", 1, 600), cell(2, "1.2", 1, 400),
                cell(1, "1.1", 2, 500), cell(2, "1.2", 2, 500));
        List<Allocation> result = CapacityAllocator.allocate(works, TEAM, EQUAL, Mode.BY_ROOM);
        assertThat(owner(result, 1, 1)).isEqualTo(10);
        assertThat(owner(result, 2, 1)).isEqualTo(10);
        assertThat(owner(result, 1, 2)).isEqualTo(20);
        assertThat(owner(result, 2, 2)).isEqualTo(20);
    }

    @Test
    void workerMayExceedShareToKeepAWorkWhole() {
        // total 1000, shares 500 each; first work is 800 and stays whole with worker 10.
        List<RoomWork> works = List.of(cell(1, "1.1", 1, 800), cell(2, "1.2", 1, 200));
        List<Allocation> result = CapacityAllocator.allocate(works, TEAM, EQUAL, Mode.BY_WORK);
        assertThat(owner(result, 1, 1)).isEqualTo(10);
        assertThat(owner(result, 2, 1)).isEqualTo(20);
    }

    @Test
    void higherNormTakesBiggerShare() {
        Map<Long, BigDecimal> norms = Map.of(10L, BigDecimal.valueOf(3000), 20L, BigDecimal.valueOf(1000));
        List<RoomWork> works = List.of(
                cell(1, "1.1", 1, 400), cell(2, "1.2", 1, 400), cell(3, "1.3", 1, 200));
        // total 1000: shares 750 / 250. Worker 10 takes 400, 400 (800 > 750), worker 20 the last.
        List<Allocation> result = CapacityAllocator.allocate(works, TEAM, norms, Mode.BY_WORK);
        assertThat(owner(result, 1, 1)).isEqualTo(10);
        assertThat(owner(result, 2, 1)).isEqualTo(10);
        assertThat(owner(result, 3, 1)).isEqualTo(20);
    }

    @Test
    void onlyCoveringWorkersAreUsedAndUncoveredCategoriesAreSkipped() {
        List<WorkerRef> team = List.of(new WorkerRef(10, Set.of(9L)), new WorkerRef(20, Set.of(1L)));
        List<RoomWork> works = List.of(cell(1, "1.1", 1, 100));
        List<Allocation> result = CapacityAllocator.allocate(works, team, EQUAL, Mode.BY_WORK);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).memberId()).isEqualTo(20);
        assertThat(CapacityAllocator.allocate(works, List.of(new WorkerRef(10, Set.of(9L))), EQUAL, Mode.BY_WORK))
                .isEmpty();
    }
}
