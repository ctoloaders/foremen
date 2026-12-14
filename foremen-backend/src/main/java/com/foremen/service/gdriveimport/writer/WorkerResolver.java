package com.foremen.service.gdriveimport.writer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * FOR-05-04b task 4.6 (Requirement 8.2) - finds the existing user a worker sheet name stands for. The
 * comparison key ({@link #key}) is the name trimmed, lower-cased, with collapsed spaces, punctuation
 * removed, Cyrillic transliterated to Latin, Polish diacritics folded, and the words sorted, so
 * "Dmitry Burlakov", "Бурлаков Дмитрий" and "burlakov  dmitrij" give one key (first and last name in either
 * order). A numeric suffix is a word like any other ("Леша 2" is not "Леша").
 *
 * <p>Pure and stateless: the candidates are passed in, so the rules are unit-testable without a database.
 */
public final class WorkerResolver {

    /** The outcome of a lookup. */
    public enum Kind {
        /** Exactly one existing user has this name. */
        MATCHED,
        /** More than one existing user has this name; nothing is created. */
        AMBIGUOUS,
        /** No existing user has this name; an imported worker is created. */
        NONE
    }

    /** A user that may be the worker. */
    public record Candidate(Long userId, String name) {
    }

    /**
     * @param kind    the outcome
     * @param userIds the matched user (one id) or the ambiguous ones; empty for {@link Kind#NONE}
     */
    public record Resolution(Kind kind, List<Long> userIds) {
        public Long userId() {
            return kind == Kind.MATCHED ? userIds.get(0) : null;
        }
    }

    /** Words that name a trade, not a person: a sheet named only with these is a generic name. */
    private static final Set<String> GENERIC_WORDS = Set.of(
            "разнорабочий", "разнорабочие", "разнорабочего", "рабочий", "рабочие", "универсал", "маляр", "малярка",
            "электрик", "сантехник", "плиточник", "штукатур", "гипсокартонщик", "монтажник", "подсобник",
            "бригада", "бригадир", "мастер", "помощник", "работник", "работники", "выезд", "силиконы",
            "robotnik", "robotnicy", "malarz", "elektryk", "hydraulik", "brygada", "pomocnik", "pracownik");

    private static final Map<Character, String> TRANSLIT = Map.ofEntries(
            Map.entry('а', "a"), Map.entry('б', "b"), Map.entry('в', "v"), Map.entry('г', "g"),
            Map.entry('д', "d"), Map.entry('е', "e"), Map.entry('ё', "e"), Map.entry('ж', "zh"),
            Map.entry('з', "z"), Map.entry('и', "i"), Map.entry('й', "y"), Map.entry('к', "k"),
            Map.entry('л', "l"), Map.entry('м', "m"), Map.entry('н', "n"), Map.entry('о', "o"),
            Map.entry('п', "p"), Map.entry('р', "r"), Map.entry('с', "s"), Map.entry('т', "t"),
            Map.entry('у', "u"), Map.entry('ф', "f"), Map.entry('х', "h"), Map.entry('ц', "c"),
            Map.entry('ч', "ch"), Map.entry('ш', "sh"), Map.entry('щ', "sh"), Map.entry('ъ', ""),
            Map.entry('ы', "y"), Map.entry('ь', ""), Map.entry('э', "e"), Map.entry('ю', "yu"),
            Map.entry('я', "ya"), Map.entry('і', "i"), Map.entry('ї', "yi"), Map.entry('є', "e"),
            Map.entry('ґ', "g"), Map.entry('ł', "l"));

    private WorkerResolver() {
    }

    /** The comparison key of a name; empty for a blank name. */
    public static String key(String name) {
        if (name == null) {
            return "";
        }
        String lower = name.toLowerCase(Locale.ROOT).replace('\u00a0', ' ');
        // "ий" / "ый" word endings are one sound ("Дмитрий" = "Dmitry" = "Dmitrij").
        lower = lower.replaceAll("(?<=\\p{L})[иы]й(?=\\P{L}|$)", "y");
        StringBuilder latin = new StringBuilder();
        for (char c : lower.toCharArray()) {
            String t = TRANSLIT.get(c);
            latin.append(t != null ? t : String.valueOf(c));
        }
        String folded = Normalizer.normalize(latin, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        folded = folded.replaceAll("[^a-z0-9]+", " ").trim();
        // Latin spelling variants of the same sound: Dmitrij/Dmitriy, Wladimir/Vladimir, Xenia/Ksenia.
        folded = folded.replaceAll("(?<=[a-z])i[jy](?=\\s|$)", "y").replace('j', 'y').replace('w', 'v')
                .replace("x", "ks");
        if (folded.isEmpty()) {
            return "";
        }
        return Arrays.stream(folded.split("\\s+")).sorted().collect(Collectors.joining(" "));
    }

    /** Looks the name up among the candidates. */
    public static Resolution resolve(String name, List<Candidate> candidates) {
        String wanted = key(name);
        if (wanted.isEmpty()) {
            return new Resolution(Kind.NONE, List.of());
        }
        List<Long> hits = new ArrayList<>();
        for (Candidate c : candidates) {
            if (wanted.equals(key(c.name())) && !hits.contains(c.userId())) {
                hits.add(c.userId());
            }
        }
        if (hits.isEmpty()) {
            return new Resolution(Kind.NONE, List.of());
        }
        return new Resolution(hits.size() == 1 ? Kind.MATCHED : Kind.AMBIGUOUS, List.copyOf(hits));
    }

    /**
     * {@code true} when every word of the name (a trailing counter ignored) is a trade word, for example
     * "Разнорабочие" or "Маляр разнорабочий": such a sheet is a role, not a person.
     */
    public static boolean isGenericName(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String[] words = name.trim().toLowerCase(Locale.ROOT).split("[\\s._-]+");
        boolean any = false;
        for (String w : words) {
            if (w.isEmpty() || w.chars().allMatch(Character::isDigit)) {
                continue;
            }
            if (!GENERIC_WORDS.contains(w)) {
                return false;
            }
            any = true;
        }
        return any;
    }
}
