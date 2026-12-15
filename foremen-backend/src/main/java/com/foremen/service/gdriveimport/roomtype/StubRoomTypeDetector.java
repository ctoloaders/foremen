package com.foremen.service.gdriveimport.roomtype;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code ai-stub} detector: the {@link RoomTypeNameMatcher} result with confidence 0.9, no network (Req. 22.4). */
public class StubRoomTypeDetector implements RoomTypeDetector {

    public static final double CONFIDENCE = 0.9;

    @Override
    public Result detect(List<String> names, List<CatalogueEntry> catalogue) {
        Map<String, Detected> answers = new LinkedHashMap<>();
        if (names != null && catalogue != null) {
            for (String name : names) {
                if (name == null) {
                    continue;
                }
                RoomTypeNameMatcher.match(name, catalogue)
                        .ifPresent(e -> answers.put(name, new Detected(e.code(), CONFIDENCE)));
            }
        }
        return new Result(answers, null);
    }
}
