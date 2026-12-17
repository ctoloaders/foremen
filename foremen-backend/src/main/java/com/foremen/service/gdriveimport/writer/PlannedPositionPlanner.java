package com.foremen.service.gdriveimport.writer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.foremen.service.gdriveimport.parse.ParseModel.PlannedMaterialRow;

/**
 * FOR-05-04d task 4.2 - pure resolution of the planned materials of {@code Harmonogram dostaw} (rows with a room
 * and a material type but no product yet) to the data the approval workflow needs:
 *
 * <ul>
 *   <li>the room, from the project's rooms by label ({@code laz2} finds {@code Łazienka 2});</li>
 *   <li>the finishing material type, by name or code with the normalization of {@link WorkMatcher#normalizeName}
 *       and a stem match;</li>
 *   <li>the estimate slot: the finishing material line of the estimate (seeded from the work-material-consumption
 *       norms of the room's works) that names this type in this room. The app creates a position without a
 *       product only from such a line ({@code estimate_reference_id}, see {@code PurchasePositionService}), so the
 *       line carries the room and the type, and its work gives the work link.</li>
 * </ul>
 *
 * <p>No database access: the writer loads rooms, types and slots and passes them in.
 */
final class PlannedPositionPlanner {

    private static final int STEM = 5;
    private static final int MIN_ABBREVIATION = 2;

    /** A room of the project. */
    record RoomRef(Long id, String label) {
    }

    /** A finishing material type. */
    record TypeRef(Long id, String code, String nameRu, String namePl) {
    }

    /**
     * A finishing material line of the project's estimate: the room of its cell, its type and the active work
     * category of the work the line belongs to ({@code null} when the work has none).
     */
    record Slot(Long bomId, Long roomId, Long typeId, Long workCategoryId) {
    }

    /** The natural key of a planned position: its room and material type. */
    record Key(Long roomId, Long typeId) {
    }

    enum Status {
        /** Room, type and estimate slot are known: the position can be created. */
        READY,
        ROOM_UNRESOLVED,
        TYPE_UNRESOLVED,
        /** The estimate holds no finishing line with this type in this room: no slot to hang the position on. */
        NO_SLOT,
        /** The same room and type appear earlier in the sheet. */
        DUPLICATE
    }

    enum Work {
        /** One work: the position gets its work link. */
        UNIQUE,
        /** Several works (or a work without category) use the type in the room: the link stays automatic. */
        AMBIGUOUS
    }

    /** One planned row resolved. {@code bomId}, {@code workCategoryId} and {@code work} are set when READY. */
    record Planned(PlannedMaterialRow row, Status status, Long roomId, String roomLabel, Long typeId,
                   String typeName, Long bomId, Long workCategoryId, Work work, int candidates) {

        Key key() {
            return new Key(roomId, typeId);
        }

        int rowNo() {
            return row.row() == null ? 0 : row.row();
        }
    }

    private PlannedPositionPlanner() {
    }

    /** Resolves every row, in sheet order; the second row of a room and type is a {@link Status#DUPLICATE}. */
    static List<Planned> planAll(List<PlannedMaterialRow> rows, List<RoomRef> rooms, List<TypeRef> types,
                                 List<Slot> slots) {
        List<Planned> out = new ArrayList<>();
        Set<Key> seen = new HashSet<>();
        for (PlannedMaterialRow row : rows) {
            Planned p = plan(row, rooms, types, slots);
            if (p.status() == Status.READY && !seen.add(p.key())) {
                p = new Planned(row, Status.DUPLICATE, p.roomId(), p.roomLabel(), p.typeId(), p.typeName(),
                        p.bomId(), p.workCategoryId(), p.work(), p.candidates());
            }
            out.add(p);
        }
        return out;
    }

    static Planned plan(PlannedMaterialRow row, List<RoomRef> rooms, List<TypeRef> types, List<Slot> slots) {
        RoomRef room = resolveRoom(row.room(), rooms);
        if (room == null) {
            return unresolved(row, Status.ROOM_UNRESOLVED, null, null, null);
        }
        TypeRef byType = resolveType(row.materialType(), types);
        TypeRef type = byType != null ? byType : resolveType(row.category(), types);
        if (type == null) {
            return unresolved(row, Status.TYPE_UNRESOLVED, room, null, null);
        }
        Long typeId = type.id();
        List<Slot> candidates = slots.stream()
                .filter(s -> room.id().equals(s.roomId()) && typeId.equals(s.typeId()))
                .sorted(java.util.Comparator.comparing(Slot::bomId)).toList();
        if (candidates.isEmpty()) {
            return unresolved(row, Status.NO_SLOT, room, type, 0);
        }
        Set<Long> works = candidates.stream().map(Slot::workCategoryId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        boolean withoutWork = candidates.stream().anyMatch(s -> s.workCategoryId() == null);
        boolean unique = works.size() == 1 && !withoutWork;
        Long workCategory = unique ? works.iterator().next() : null;
        Slot slot = unique
                ? candidates.stream().filter(s -> workCategory.equals(s.workCategoryId())).findFirst().orElseThrow()
                : candidates.get(0);
        return new Planned(row, Status.READY, room.id(), room.label(), type.id(), typeName(type), slot.bomId(),
                workCategory, unique ? Work.UNIQUE : Work.AMBIGUOUS, candidates.size());
    }

    private static Planned unresolved(PlannedMaterialRow row, Status status, RoomRef room, TypeRef type,
                                      Integer candidates) {
        return new Planned(row, status, room == null ? null : room.id(), room == null ? null : room.label(),
                type == null ? null : type.id(), type == null ? null : typeName(type), null, null, null,
                candidates == null ? 0 : candidates);
    }

    private static String typeName(TypeRef type) {
        return type.namePl() != null && !type.namePl().isBlank() ? type.namePl() : type.nameRu();
    }

    // ------------------------------------------------------------------ rooms

    /**
     * The room a sheet label points at. Exact normalized label first; then the abbreviation form: the label
     * without spaces is a prefix of the room label without spaces, with the same trailing number
     * ({@code laz2} - {@code Łazienka 2}, {@code przedp} - {@code Przedpokój}). Several candidates: unresolved.
     */
    static RoomRef resolveRoom(String label, List<RoomRef> rooms) {
        String wanted = compact(label);
        if (wanted.isEmpty()) {
            return null;
        }
        List<RoomRef> exact = rooms.stream().filter(r -> wanted.equals(compact(r.label()))).toList();
        if (exact.size() == 1) {
            return exact.get(0);
        }
        if (!exact.isEmpty()) {
            return null;
        }
        String base = stripNumber(wanted);
        String number = number(wanted);
        if (base.length() < MIN_ABBREVIATION) {
            return null;
        }
        List<RoomRef> prefixed = rooms.stream().filter(r -> {
            String other = compact(r.label());
            return number(other).equals(number) && stripNumber(other).startsWith(base);
        }).toList();
        return prefixed.size() == 1 ? prefixed.get(0) : null;
    }

    private static String compact(String s) {
        return WorkMatcher.normalizeName(s).replace(" ", "");
    }

    private static String number(String compact) {
        int i = compact.length();
        while (i > 0 && Character.isDigit(compact.charAt(i - 1))) {
            i--;
        }
        return compact.substring(i);
    }

    private static String stripNumber(String compact) {
        return compact.substring(0, compact.length() - number(compact).length());
    }

    // ------------------------------------------------------------------ types

    /**
     * The finishing type a sheet text points at: exact normalized name or code; else the same after dropping a
     * trailing one-character token ({@code Płytka A}) and cutting every word to its stem, so {@code Płytka} meets
     * {@code Płytki}; else a type whose stems start with the stems of the text. Only a single candidate counts.
     */
    static TypeRef resolveType(String text, List<TypeRef> types) {
        String wanted = WorkMatcher.normalizeName(text);
        if (wanted.isEmpty()) {
            return null;
        }
        List<TypeRef> exact = types.stream().filter(t -> names(t).contains(wanted)).toList();
        if (exact.size() == 1) {
            return exact.get(0);
        }
        if (!exact.isEmpty()) {
            return null;
        }
        String stem = stem(dropLetterSuffix(wanted));
        if (stem.isEmpty()) {
            return null;
        }
        List<TypeRef> stemmed = types.stream().filter(t -> names(t).stream().anyMatch(n -> stem(n).equals(stem)))
                .toList();
        if (stemmed.size() == 1) {
            return stemmed.get(0);
        }
        if (!stemmed.isEmpty()) {
            return null;
        }
        List<TypeRef> prefixed = types.stream().filter(t -> names(t).stream().anyMatch(n -> {
            String s = stem(n);
            return s.startsWith(stem + " ");
        })).toList();
        return prefixed.size() == 1 ? prefixed.get(0) : null;
    }

    private static Set<String> names(TypeRef t) {
        Set<String> out = new LinkedHashSet<>();
        for (String n : new String[] {t.code(), t.namePl(), t.nameRu()}) {
            String v = WorkMatcher.normalizeName(n);
            if (!v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private static String dropLetterSuffix(String normalized) {
        String[] tokens = normalized.split(" ");
        if (tokens.length > 1 && tokens[tokens.length - 1].length() == 1) {
            return String.join(" ", java.util.Arrays.copyOf(tokens, tokens.length - 1));
        }
        return normalized;
    }

    private static String stem(String normalized) {
        StringBuilder sb = new StringBuilder();
        for (String token : normalized.split(" ")) {
            if (token.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(token.length() > STEM ? token.substring(0, STEM) : token);
        }
        return sb.toString();
    }
}
