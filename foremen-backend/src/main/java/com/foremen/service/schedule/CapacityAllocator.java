package com.foremen.service.schedule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.foremen.service.schedule.RoomAllocator.Allocation;
import com.foremen.service.schedule.RoomAllocator.WorkerRef;

/**
 * Auto-create distribution by worker capacity (FOR-05-10c bugfix round 5).
 *
 * <p>Per work category the total sales value is divided among the covering workers in proportion to
 * their output norms (equal norms give equal shares). Workers are taken in the order given (the team
 * list). A unit of work is handed whole to the current worker; once the worker's share is used up
 * the next unit goes to the next worker. A unit is never split, so a worker may exceed the share by
 * the last unit. The last worker takes whatever remains.
 *
 * <ul>
 *   <li>{@link Mode#BY_WORK}: a unit is one work item with all its rooms.</li>
 *   <li>{@link Mode#BY_ROOM}: a unit is one room with all works of the category in it.</li>
 * </ul>
 */
public final class CapacityAllocator {

    public enum Mode { BY_WORK, BY_ROOM }

    private CapacityAllocator() {
    }

    /**
     * @param works   estimate cells (work item x room) with their sales value
     * @param workers all candidate workers in team-list order
     * @param norms   output norm per member id; a missing or non-positive norm counts as 1 (equal weight)
     */
    public static List<Allocation> allocate(List<RoomWork> works, List<WorkerRef> workers,
                                            Map<Long, BigDecimal> norms, Mode mode) {
        Map<Long, List<RoomWork>> byCategory = new LinkedHashMap<>();
        for (RoomWork work : works) {
            byCategory.computeIfAbsent(work.categoryId(), id -> new ArrayList<>()).add(work);
        }
        List<Allocation> result = new ArrayList<>();
        for (Map.Entry<Long, List<RoomWork>> entry : byCategory.entrySet()) {
            long categoryId = entry.getKey();
            List<WorkerRef> eligible = workers.stream()
                    .filter(worker -> worker.categoryIds().contains(categoryId))
                    .toList();
            if (eligible.isEmpty()) {
                continue;
            }
            allocateCategory(entry.getValue(), eligible, norms, mode, result);
        }
        return result;
    }

    private static void allocateCategory(List<RoomWork> cells, List<WorkerRef> eligible,
                                         Map<Long, BigDecimal> norms, Mode mode, List<Allocation> out) {
        BigDecimal total = BigDecimal.ZERO;
        for (RoomWork cell : cells) {
            total = total.add(valueOf(cell));
        }
        BigDecimal weightSum = BigDecimal.ZERO;
        for (WorkerRef worker : eligible) {
            weightSum = weightSum.add(weight(norms, worker.memberId()));
        }
        BigDecimal[] remaining = new BigDecimal[eligible.size()];
        for (int i = 0; i < remaining.length; i++) {
            remaining[i] = total.multiply(weight(norms, eligible.get(i).memberId()))
                    .divide(weightSum, 4, RoundingMode.HALF_UP);
        }
        List<List<RoomWork>> units = units(cells, mode);
        int current = 0;
        for (List<RoomWork> unit : units) {
            long memberId = eligible.get(current).memberId();
            BigDecimal unitValue = BigDecimal.ZERO;
            for (RoomWork cell : unit) {
                out.add(new Allocation(cell, memberId));
                unitValue = unitValue.add(valueOf(cell));
            }
            if (unitValue.signum() > 0) {
                remaining[current] = remaining[current].subtract(unitValue);
                if (remaining[current].signum() <= 0 && current < eligible.size() - 1) {
                    current++;
                }
            }
        }
    }

    private static List<List<RoomWork>> units(List<RoomWork> cells, Mode mode) {
        Comparator<RoomWork> byCode = Comparator
                .comparing(RoomWork::code, NaturalCodeComparator.INSTANCE)
                .thenComparingLong(RoomWork::workItemId);
        Comparator<RoomWork> byRoom = Comparator
                .comparingInt(RoomWork::roomSortOrder)
                .thenComparingLong(RoomWork::roomId);
        Map<Long, List<RoomWork>> grouped = new LinkedHashMap<>();
        List<RoomWork> sorted = new ArrayList<>(cells);
        if (mode == Mode.BY_ROOM) {
            sorted.sort(byRoom.thenComparing(byCode));
            for (RoomWork cell : sorted) {
                grouped.computeIfAbsent(cell.roomId(), id -> new ArrayList<>()).add(cell);
            }
        } else {
            sorted.sort(byCode.thenComparing(byRoom));
            for (RoomWork cell : sorted) {
                grouped.computeIfAbsent(cell.workItemId(), id -> new ArrayList<>()).add(cell);
            }
        }
        return new ArrayList<>(grouped.values());
    }

    private static BigDecimal valueOf(RoomWork cell) {
        return cell.value() == null ? BigDecimal.ZERO : cell.value();
    }

    private static BigDecimal weight(Map<Long, BigDecimal> norms, long memberId) {
        BigDecimal norm = norms == null ? null : norms.get(memberId);
        return norm == null || norm.signum() <= 0 ? BigDecimal.ONE : norm;
    }
}
