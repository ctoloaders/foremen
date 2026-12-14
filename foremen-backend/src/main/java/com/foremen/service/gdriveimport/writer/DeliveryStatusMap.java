package com.foremen.service.gdriveimport.writer;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;

import com.foremen.dao.model.PositionStatus;

/**
 * FOR-05-04b task 4.11 (Requirement 13.4) - the status text of {@code Harmonogram dostaw} to the stage of a
 * purchase position.
 *
 * <ul>
 *   <li>{@code Dostarczone} = delivered and accepted: {@link PositionStatus#RECEIVED}</li>
 *   <li>{@code Zamowione} = {@link PositionStatus#ORDERED}</li>
 *   <li>{@code Rezygnacja} = {@link PositionStatus#CANCELLED}</li>
 *   <li>{@code Oczekuje akceptacji}, {@code Nowe}, {@code Weryfikacja} and an empty text =
 *       {@link PositionStatus#PLANNED}</li>
 *   <li>anything else = {@link PositionStatus#PLANNED}, not recognized (the writer reports a warning)</li>
 * </ul>
 *
 * The comparison ignores case, Polish diacritics and surrounding or repeated spaces.
 */
public final class DeliveryStatusMap {

    /**
     * @param status     the stage to write
     * @param recognized {@code false} only for a non-empty text that is not in the map
     */
    public record Mapped(PositionStatus status, boolean recognized) {
    }

    private static final Map<String, PositionStatus> KNOWN = Map.of(
            "dostarczone", PositionStatus.RECEIVED,
            "zamowione", PositionStatus.ORDERED,
            "rezygnacja", PositionStatus.CANCELLED,
            "oczekuje akceptacji", PositionStatus.PLANNED,
            "nowe", PositionStatus.PLANNED,
            "weryfikacja", PositionStatus.PLANNED);

    private DeliveryStatusMap() {
    }

    public static Mapped map(String text) {
        String key = normalize(text);
        if (key.isEmpty()) {
            return new Mapped(PositionStatus.PLANNED, true);
        }
        PositionStatus status = KNOWN.get(key);
        return status == null ? new Mapped(PositionStatus.PLANNED, false) : new Mapped(status, true);
    }

    /** {@code true} when the text is empty after trimming (an empty status is planned, not unknown). */
    public static boolean isBlank(String text) {
        return normalize(text).isEmpty();
    }

    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String folded = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        // the letter l with a stroke has no decomposition
        folded = folded.replace('ł', 'l').replace('Ł', 'L');
        return folded.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }
}
