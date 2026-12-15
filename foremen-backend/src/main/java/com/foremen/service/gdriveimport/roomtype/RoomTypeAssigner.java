package com.foremen.service.gdriveimport.roomtype;

import com.foremen.service.gdriveimport.writer.WorkMatcher;
import com.foremen.service.roomsimport.classify.RoomTypeResolver;
import com.foremen.service.roomsimport.classify.RoomTypeResolver.RoomTypeOption;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Pure room-type assignment (Requirement 21). Order per name: exact catalogue match (kept, never overridden) →
 * validated detector answer (code must be an entry of the catalogue and confidence ≥ threshold; a model-supplied id
 * is never used) → {@link RoomTypeNameMatcher} → neutral type.
 */
public final class RoomTypeAssigner {

    public static final String NEUTRAL_TYPE_CODE = "pokoj";

    public enum Method { EXACT, AI, RULE, UNKNOWN }

    /** {@code confidence} is set only for {@link Method#AI}. For {@link Method#UNKNOWN} the type is the neutral one. */
    public record Assigned(Long roomTypeId, String code, Method method, Double confidence) {}

    private RoomTypeAssigner() {}

    /**
     * @param names          room names to assign (distinct, in order; null entries are skipped)
     * @param catalogue      the active catalogue
     * @param detectorAnswer detector answer by name, possibly empty (disabled detector or failed call)
     * @param minConfidence  minimal confidence of an accepted detector answer
     * @return an entry for every given name; ids and codes always belong to {@code catalogue} (or are null when the
     *         catalogue is empty)
     */
    public static Map<String, Assigned> assign(List<String> names, List<CatalogueEntry> catalogue,
            Map<String, Detected> detectorAnswer, double minConfidence) {
        List<CatalogueEntry> cat = catalogue == null ? List.of() : catalogue.stream().filter(e -> e != null).toList();
        Map<String, Detected> answer = detectorAnswer == null ? Map.of() : detectorAnswer;
        RoomTypeResolver resolver = new RoomTypeResolver(cat.stream()
                .map(e -> new RoomTypeOption(e.id(), e.code(), e.nameRu(), e.namePl())).toList());
        Map<String, Assigned> out = new LinkedHashMap<>();
        if (names == null) {
            return out;
        }
        for (String name : names) {
            if (name == null || out.containsKey(name)) {
                continue;
            }
            out.put(name, assignOne(name, cat, resolver, answer.get(name), minConfidence));
        }
        return out;
    }

    private static Assigned assignOne(String name, List<CatalogueEntry> cat, RoomTypeResolver resolver,
            Detected detected, double minConfidence) {
        Optional<CatalogueEntry> exact = exact(name, cat, resolver);
        if (exact.isPresent()) {
            return of(exact.get(), Method.EXACT, null);
        }
        if (detected != null && detected.code() != null && !Double.isNaN(detected.confidence())
                && detected.confidence() >= minConfidence) {
            Optional<CatalogueEntry> byCode = byCode(detected.code(), cat);
            if (byCode.isPresent()) {
                return of(byCode.get(), Method.AI, detected.confidence());
            }
        }
        Optional<CatalogueEntry> rule = RoomTypeNameMatcher.match(name, cat);
        if (rule.isPresent()) {
            return of(rule.get(), Method.RULE, null);
        }
        CatalogueEntry neutral = cat.stream().filter(e -> NEUTRAL_TYPE_CODE.equalsIgnoreCase(e.code())).findFirst()
                .or(() -> cat.stream().findFirst()).orElse(null);
        return neutral == null ? new Assigned(null, null, Method.UNKNOWN, null)
                : of(neutral, Method.UNKNOWN, null);
    }

    /** Exact match of the name, then of the name without its trailing counter ("salon 2"). */
    private static Optional<CatalogueEntry> exact(String name, List<CatalogueEntry> cat, RoomTypeResolver resolver) {
        Optional<CatalogueEntry> r = resolveExact(name, cat, resolver);
        if (r.isEmpty()) {
            String stripped = name.replaceAll("[\\s._-]*\\d+\\s*$", "").trim();
            if (!stripped.isEmpty() && !stripped.equals(name)) {
                r = resolveExact(stripped, cat, resolver);
            }
        }
        return r;
    }

    private static Optional<CatalogueEntry> resolveExact(String text, List<CatalogueEntry> cat,
            RoomTypeResolver resolver) {
        Long id = resolver.resolve(null, null, text, "n/a").roomTypeId();
        return id == null ? Optional.empty() : cat.stream().filter(e -> id.equals(e.id())).findFirst();
    }

    private static Optional<CatalogueEntry> byCode(String code, List<CatalogueEntry> cat) {
        String c = WorkMatcher.normalizeName(code);
        return c.isEmpty() ? Optional.empty()
                : cat.stream().filter(e -> c.equals(WorkMatcher.normalizeName(e.code()))).findFirst();
    }

    private static Assigned of(CatalogueEntry e, Method m, Double confidence) {
        return new Assigned(e.id(), e.code(), m, confidence);
    }
}
