package com.foremen.service.schedule;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives each room of a work item to exactly one eligible worker. One covering worker takes every
 * room. Several covering workers take whole rooms, largest value first, each room going to the
 * worker who would finish soonest.
 */
public final class RoomAllocator {

    public record WorkerRef(long memberId, Set<Long> categoryIds) {
    }

    public record Allocation(RoomWork room, long memberId) {
    }

    private RoomAllocator() {
    }

    public static List<Allocation> allocate(List<RoomWork> works, List<WorkerRef> workers,
                                            Map<Long, Integer> initialLoadHalfDays, BigDecimal dailyOutput) {
        Map<Long, List<RoomWork>> byItem = new LinkedHashMap<>();
        for (RoomWork work : works) {
            byItem.computeIfAbsent(work.workItemId(), id -> new ArrayList<>()).add(work);
        }
        List<Long> itemIds = new ArrayList<>(byItem.keySet());
        itemIds.sort((left, right) -> {
            RoomWork a = byItem.get(left).get(0);
            RoomWork b = byItem.get(right).get(0);
            int code = NaturalCodeComparator.INSTANCE.compare(a.code(), b.code());
            return code != 0 ? code : Long.compare(left, right);
        });

        Map<Long, Integer> load = new HashMap<>();
        if (initialLoadHalfDays != null) {
            load.putAll(initialLoadHalfDays);
        }
        List<Allocation> result = new ArrayList<>();
        for (Long itemId : itemIds) {
            List<RoomWork> rooms = byItem.get(itemId);
            long categoryId = rooms.get(0).categoryId();
            List<WorkerRef> eligible = workers.stream()
                    .filter(worker -> worker.categoryIds().contains(categoryId))
                    .sorted(Comparator.comparingLong(WorkerRef::memberId))
                    .toList();
            if (eligible.isEmpty()) {
                continue;
            }
            if (eligible.size() == 1) {
                long memberId = eligible.get(0).memberId();
                for (RoomWork room : rooms) {
                    result.add(new Allocation(room, memberId));
                    load.merge(memberId, RoomValueCalculator.halfDays(room.value(), dailyOutput), Integer::sum);
                }
                continue;
            }
            List<RoomWork> byValue = new ArrayList<>(rooms);
            byValue.sort(Comparator
                    .comparing(RoomWork::value, Comparator.nullsFirst(Comparator.naturalOrder())).reversed()
                    .thenComparingInt(RoomWork::roomSortOrder)
                    .thenComparingLong(RoomWork::roomId));
            for (RoomWork room : byValue) {
                int duration = RoomValueCalculator.halfDays(room.value(), dailyOutput);
                WorkerRef chosen = eligible.get(0);
                int best = Integer.MAX_VALUE;
                for (WorkerRef worker : eligible) {
                    int finish = load.getOrDefault(worker.memberId(), 0) + duration;
                    if (finish < best || (finish == best && worker.memberId() < chosen.memberId())) {
                        best = finish;
                        chosen = worker;
                    }
                }
                result.add(new Allocation(room, chosen.memberId()));
                load.merge(chosen.memberId(), duration, Integer::sum);
            }
        }
        return result;
    }
}
