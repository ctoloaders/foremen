package com.foremen.service.gdriveimport.writer;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * FOR-05-04b task 4.3 (Requirements 6.1, 6.9; design B9) - matches a workbook row to a catalog work: first by
 * the Matrix code ({@code LP} = {@code work_items.code}), then by the Polish name, then by the Russian name.
 * A name match is an exact equality of the normalized names (lower case, no diacritics, punctuation removed,
 * spaces collapsed); there is no fuzzy matching on purpose (an unmatched row is visible in the report, a wrong
 * match is not). A name that belongs to more than one catalog work never matches.
 */
public final class WorkMatcher {

    /** How a row was matched; the names are the {@code matchBy} values of the cell explanation. */
    public enum Method {
        CODE, NAME_PL, NAME_RU
    }

    /** A catalog work as the matcher sees it. */
    public record CatalogWork(Long id, String code, String namePl, String nameRu) {
    }

    /** A successful match. */
    public record Match(CatalogWork work, Method method) {
    }

    private final Map<String, CatalogWork> byCode = new HashMap<>();
    private final Map<String, CatalogWork> byNamePl = new HashMap<>();
    private final Map<String, CatalogWork> byNameRu = new HashMap<>();

    public WorkMatcher(List<CatalogWork> catalog) {
        Set<String> ambiguousPl = new HashSet<>();
        Set<String> ambiguousRu = new HashSet<>();
        for (CatalogWork w : catalog) {
            String code = normalizeCode(w.code());
            if (code != null) {
                byCode.putIfAbsent(code, w);
            }
            index(byNamePl, ambiguousPl, normalizeName(w.namePl()), w);
            index(byNameRu, ambiguousRu, normalizeName(w.nameRu()), w);
        }
        ambiguousPl.forEach(byNamePl::remove);
        ambiguousRu.forEach(byNameRu::remove);
    }

    private static void index(Map<String, CatalogWork> map, Set<String> ambiguous, String key, CatalogWork w) {
        if (key.isEmpty()) {
            return;
        }
        CatalogWork prev = map.putIfAbsent(key, w);
        if (prev != null && !prev.id().equals(w.id())) {
            ambiguous.add(key);
        }
    }

    /** Matches by code, then Polish name, then Russian name; empty when nothing matches. */
    public Optional<Match> match(String code, String namePl, String nameRu) {
        String c = normalizeCode(code);
        if (c != null && byCode.containsKey(c)) {
            return Optional.of(new Match(byCode.get(c), Method.CODE));
        }
        String pl = normalizeName(namePl);
        if (!pl.isEmpty() && byNamePl.containsKey(pl)) {
            return Optional.of(new Match(byNamePl.get(pl), Method.NAME_PL));
        }
        String ru = normalizeName(nameRu);
        if (!ru.isEmpty() && byNameRu.containsKey(ru)) {
            return Optional.of(new Match(byNameRu.get(ru), Method.NAME_RU));
        }
        return Optional.empty();
    }

    /** Trimmed code with a comma decimal turned into a dot; {@code null} for blank. */
    static String normalizeCode(String code) {
        if (code == null) {
            return null;
        }
        String c = code.strip().replace(',', '.');
        return c.isEmpty() ? null : c;
    }

    /** Lower case, no diacritics, punctuation turned into spaces, spaces collapsed. Cyrillic letters are kept. */
    public static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        String s = name.toLowerCase(Locale.ROOT).replace('ł', 'l').replace('đ', 'd');
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        // Applied to both sides of a comparison, so "й" and "ё" folding to "и" and "е" is harmless.
        s = s.replaceAll("[^\\p{L}\\p{N}\\s]+", " ");
        return s.replaceAll("\\s+", " ").strip();
    }
}
