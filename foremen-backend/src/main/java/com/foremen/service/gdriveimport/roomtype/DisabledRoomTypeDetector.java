package com.foremen.service.gdriveimport.roomtype;

import java.util.List;

/** Returns "unknown" for every name, so the rule-based fallback applies (Requirement 22.5). */
public class DisabledRoomTypeDetector implements RoomTypeDetector {

    @Override
    public Result detect(List<String> names, List<CatalogueEntry> catalogue) {
        return Result.failed(DISABLED);
    }
}
