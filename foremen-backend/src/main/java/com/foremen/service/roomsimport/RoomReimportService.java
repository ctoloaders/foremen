package com.foremen.service.roomsimport;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.controller.model.RoomCreateRequest;
import com.foremen.controller.model.mapper.RoomControllerMapper;
import com.foremen.dao.RoomDao;
import com.foremen.dao.RoomMediaDao;
import com.foremen.dao.RoomReimportDraftDao;
import com.foremen.dao.RoomsImportJobDao;
import com.foremen.dao.model.MeasureSource;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.RoomMediaEntity;
import com.foremen.dao.model.RoomMediaKind;
import com.foremen.dao.model.RoomReimportDraftEntity;
import com.foremen.dao.model.RoomsImportJobEntity;
import com.foremen.dao.model.RoomsImportStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.document.pdf.InMemoryMultipartFile;
import com.foremen.service.estimate.recalc.RoomsSaveService;
import com.foremen.service.image.ImageStorage;
import com.foremen.service.model.RoomServiceExtendedModel;
import com.foremen.service.model.mapper.RoomServiceMapper;
import com.foremen.service.roomsimport.model.DraftRoom;
import com.foremen.service.roomsimport.model.ImportResult;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-14 (Requirements 3.7 to 3.10) — re-import of an existing room.
 *
 * <ol>
 *   <li>{@link #start}: runs the single-room recognition ({@code SINGLE_ROOM} job) on the room's source
 *       plan crop or on a newly uploaded file, with the optional prompt.</li>
 *   <li>{@link #captureDraft}: when the job is {@code COMPLETED}, keeps its one recognized room as the
 *       room's pending draft (one per room, replaced by a newer one).</li>
 *   <li>{@link #view}: the before/after comparison, field by field and for the geometry.</li>
 *   <li>{@link #apply}: applies only the fields the user chose through the regular
 *       {@link RoomsSaveService} (so the estimate-change preview of requirement 5 applies: without
 *       {@code force} an estimate change answers {@code 409} and nothing is persisted, the draft stays);
 *       a committed apply deletes the draft.</li>
 *   <li>{@link #discard}: cancel, the room stays unchanged.</li>
 * </ol>
 */
@Slf4j
@Service
public class RoomReimportService {

    public static final String NOT_FOUND = "error.entity.not.found";
    public static final String NO_SOURCE = "error.room.reimport.no_source";
    public static final String JOB_INVALID = "error.room.reimport.job_invalid";
    public static final String DRAFT_MISSING = "error.room.reimport.draft_missing";
    public static final String FIELDS_INVALID = "error.room.reimport.fields_invalid";

    /** The geometry choice id (the polygon and its walls and openings). */
    public static final String GEOMETRY = "geometry";

    private static final Set<String> METRIC_SOURCES = Set.of(
            "floorArea", "wallArea", "perimeter", "doorArea", "windowArea",
            "wallGap", "finishGap", "doorHeight", "doorWidth", "windowHeight", "windowWidth");

    /** One comparable field of a room: how to read it and how to take the recognized value. */
    private record Field(Function<RoomServiceExtendedModel, Object> read,
                         BiConsumer<RoomServiceExtendedModel, RoomServiceExtendedModel> take) {
    }

    private static final Map<String, Field> FIELDS = fields();

    /** One row of the before/after comparison. */
    public record FieldDiff(String field, Object current, Object recognized, boolean changed) {
    }

    /** The pending draft with its comparison. */
    public record DraftView(Long roomId, Long jobId, LocalDateTime createdAt, List<FieldDiff> fields) {
    }

    private final RoomDao roomDao;
    private final RoomMediaDao mediaDao;
    private final RoomReimportDraftDao draftDao;
    private final RoomsImportJobDao jobDao;
    private final RoomsImportJobMapper jobMapper;
    private final RoomsImportService importService;
    private final RoomsImportUploadValidator uploadValidator;
    private final ImageStorage imageStorage;
    private final RoomServiceMapper roomServiceMapper;
    private final RoomControllerMapper controllerMapper;
    private final RoomsSaveService roomsSaveService;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    public RoomReimportService(RoomDao roomDao, RoomMediaDao mediaDao, RoomReimportDraftDao draftDao,
                               RoomsImportJobDao jobDao, RoomsImportJobMapper jobMapper,
                               RoomsImportService importService, RoomsImportUploadValidator uploadValidator,
                               ImageStorage imageStorage, RoomServiceMapper roomServiceMapper,
                               RoomControllerMapper controllerMapper, RoomsSaveService roomsSaveService) {
        this.roomDao = roomDao;
        this.mediaDao = mediaDao;
        this.draftDao = draftDao;
        this.jobDao = jobDao;
        this.jobMapper = jobMapper;
        this.importService = importService;
        this.uploadValidator = uploadValidator;
        this.imageStorage = imageStorage;
        this.roomServiceMapper = roomServiceMapper;
        this.controllerMapper = controllerMapper;
        this.roomsSaveService = roomsSaveService;
    }

    /** The project id of the room (404 when the room does not exist); the caller checks project access. */
    @Transactional(readOnly = true)
    public Long projectIdOf(Long roomId) {
        return requireRoom(roomId).getProject().getId();
    }

    /**
     * Starts the recognition for the room: from the uploaded {@code file} or, when none is given, from the
     * room's stored source crop (or any stored image of the room).
     */
    public RoomsImportService.StartResult start(Long roomId, Long userId, String prompt, MultipartFile file) {
        Long projectId = projectIdOf(roomId);
        MultipartFile input = file;
        if (input == null || input.isEmpty()) {
            input = sourceOf(roomId);
        }
        List<MultipartFile> valid = uploadValidator.validate(null, List.of(input));
        if (valid.size() != 1) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, RoomsImportErrors.SINGLE_ROOM_FILE);
        }
        return importService.start(projectId, userId, prompt, valid, RoomsImportService.StartOptions.SINGLE_ROOM);
    }

    private MultipartFile sourceOf(Long roomId) {
        List<RoomMediaEntity> media = mediaDao.findByRoomId(roomId);
        RoomMediaEntity pick = media.stream()
                .filter(m -> m.getKind() == RoomMediaKind.SOURCE_CROP && isImage(m))
                .findFirst()
                .orElseGet(() -> media.stream().filter(RoomReimportService::isImage).findFirst().orElse(null));
        if (pick == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, NO_SOURCE);
        }
        byte[] bytes;
        try {
            bytes = imageStorage.readObject(pick.getStorageUri());
        } catch (RuntimeException e) {
            log.warn("Room {} source media {} unreadable: {}", roomId, pick.getId(), e.getMessage());
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, NO_SOURCE);
        }
        if (bytes == null || bytes.length == 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, NO_SOURCE);
        }
        return new InMemoryMultipartFile("files", pick.getFileName(), pick.getContentType(), bytes);
    }

    private static boolean isImage(RoomMediaEntity m) {
        return m.getContentType() != null && m.getContentType().toLowerCase().startsWith("image/");
    }

    /**
     * Stores the one room of a {@code COMPLETED} single-room job as the room's pending draft; replaces an
     * older draft of the room.
     */
    @Transactional
    public DraftView captureDraft(Long roomId, Long jobId) {
        RoomEntity room = requireRoom(roomId);
        RoomsImportJobEntity job = jobId == null ? null : jobDao.findById(jobId).orElse(null);
        if (job == null || job.getProject() == null
                || !room.getProject().getId().equals(job.getProject().getId())
                || job.getStatus() != RoomsImportStatus.COMPLETED
                || !RoomsImportRequested.MODE_SINGLE_ROOM.equals(job.getMode())) {
            throw new ForemenApiException(HttpStatus.CONFLICT, JOB_INVALID);
        }
        ImportResult result = jobMapper.readResult(job);
        List<DraftRoom> rooms = result == null ? null : result.rooms();
        if (rooms == null || rooms.size() != 1 || rooms.get(0).room() == null) {
            throw new ForemenApiException(HttpStatus.CONFLICT, JOB_INVALID);
        }
        RoomCreateRequest recognized = rooms.get(0).room();
        RoomReimportDraftEntity draft = draftDao.findByRoomId(roomId).orElseGet(RoomReimportDraftEntity::new);
        draft.setRoom(room);
        draft.setJobId(jobId);
        draft.setRecognized(objectMapper.convertValue(recognized, new com.fasterxml.jackson.core.type.TypeReference<
                Map<String, Object>>() { }));
        draft = draftDao.save(draft);
        return toView(room, draft);
    }

    /** The comparison of the pending draft; 404 when the room has none. */
    @Transactional(readOnly = true)
    public DraftView view(Long roomId) {
        RoomEntity room = requireRoom(roomId);
        return toView(room, draftDao.findByRoomId(roomId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, DRAFT_MISSING, roomId)));
    }

    /** Cancel: the draft is deleted, the room stays unchanged. Idempotent. */
    @Transactional
    public void discard(Long roomId) {
        requireRoom(roomId);
        draftDao.deleteByRoomId(roomId);
    }

    /**
     * Applies the chosen fields (field ids of {@link #fieldIds()}, {@link #GEOMETRY} for the geometry) of the
     * draft to the room through the regular room save. Without {@code force} an estimate change answers
     * {@code 409} listing the changes and nothing (including the draft) changes.
     */
    @Transactional
    public RoomsSaveService.Result apply(Long roomId, List<String> chosen, boolean force) {
        RoomEntity room = requireRoom(roomId);
        RoomReimportDraftEntity draft = draftDao.findByRoomId(roomId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, DRAFT_MISSING, roomId));
        Set<String> fields = validateChosen(chosen);
        Long projectId = room.getProject().getId();

        RoomServiceExtendedModel merged = roomServiceMapper.toServiceExtendedModel(room);
        RoomServiceExtendedModel recognized = recognizedModel(draft, projectId);
        boolean geometryChosen = fields.contains(GEOMETRY);
        boolean recognizedGeometry = recognized.getGeometry() != null
                && recognized.getGeometry().getVertices() != null
                && !recognized.getGeometry().getVertices().isEmpty();
        for (String id : fields) {
            FIELDS.get(id).take().accept(merged, recognized);
            if (merged.getDimensionFormulas() != null && merged.getDimensionFormulas().containsKey(id)) {
                // a formula would win over the picked number: the pick replaces it
                Map<String, String> formulas = new LinkedHashMap<>(merged.getDimensionFormulas());
                formulas.remove(id);
                merged.setDimensionFormulas(formulas);
            }
            if (METRIC_SOURCES.contains(id)) {
                // a value the user picked explicitly stays as picked, unless the picked geometry derives it
                MeasureSource source = geometryChosen && recognizedGeometry
                        ? MeasureSource.CALCULATED : MeasureSource.MANUAL;
                setSource(merged, id, source);
            }
        }
        merged.setMetricExplanations(null);
        merged.setProjectId(projectId);
        RoomsSaveService.Result result = roomsSaveService.save(projectId, List.of(),
                List.of(new RoomsSaveService.RoomUpdate(roomId, merged)), List.of(), force);
        draftDao.deleteByRoomId(roomId);
        return result;
    }

    /** The comparable field ids, in display order. */
    public static List<String> fieldIds() {
        return List.copyOf(FIELDS.keySet());
    }

    // --- helpers ---------------------------------------------------------------------------

    private DraftView toView(RoomEntity room, RoomReimportDraftEntity draft) {
        RoomServiceExtendedModel current = roomServiceMapper.toServiceExtendedModel(room);
        RoomServiceExtendedModel recognized = recognizedModel(draft, room.getProject().getId());
        List<FieldDiff> diffs = new ArrayList<>();
        for (Map.Entry<String, Field> e : FIELDS.entrySet()) {
            Object before = e.getValue().read().apply(current);
            Object after = e.getValue().read().apply(recognized);
            diffs.add(new FieldDiff(e.getKey(), before, after, !sameValue(before, after)));
        }
        return new DraftView(room.getId(), draft.getJobId(), draft.getCreatedDate(), diffs);
    }

    private RoomServiceExtendedModel recognizedModel(RoomReimportDraftEntity draft, Long projectId) {
        RoomCreateRequest request = objectMapper.convertValue(draft.getRecognized(), RoomCreateRequest.class);
        RoomServiceExtendedModel model = controllerMapper.toServiceExtendedModel(request);
        model.setProjectId(projectId);
        return model;
    }

    private Set<String> validateChosen(List<String> chosen) {
        if (chosen == null || chosen.isEmpty()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, FIELDS_INVALID);
        }
        Set<String> out = new LinkedHashSet<>();
        for (String id : chosen) {
            if (id == null || !FIELDS.containsKey(id)) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, FIELDS_INVALID);
            }
            out.add(id);
        }
        return out;
    }

    private boolean sameValue(Object a, Object b) {
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) {
            return x.compareTo(y) == 0;
        }
        if (a == null || b == null || a instanceof Comparable) {
            return Objects.equals(a, b);
        }
        return Objects.equals(objectMapper.valueToTree(a), objectMapper.valueToTree(b));
    }

    private RoomEntity requireRoom(Long roomId) {
        return roomId == null ? orNotFound(null) : roomDao.findById(roomId).orElseGet(() -> orNotFound(roomId));
    }

    private static RoomEntity orNotFound(Long roomId) {
        throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND, "roomId", roomId);
    }

    private static void setSource(RoomServiceExtendedModel m, String id, MeasureSource s) {
        switch (id) {
            case "floorArea" -> m.setFloorAreaSource(s);
            case "wallArea" -> m.setWallAreaSource(s);
            case "perimeter" -> m.setPerimeterSource(s);
            case "doorArea" -> m.setDoorAreaSource(s);
            case "windowArea" -> m.setWindowAreaSource(s);
            case "wallGap" -> m.setWallGapSource(s);
            case "finishGap" -> m.setFinishGapSource(s);
            case "doorHeight" -> m.setDoorHeightSource(s);
            case "doorWidth" -> m.setDoorWidthSource(s);
            case "windowHeight" -> m.setWindowHeightSource(s);
            case "windowWidth" -> m.setWindowWidthSource(s);
            default -> { }
        }
    }

    private static Map<String, Field> fields() {
        Map<String, Field> f = new LinkedHashMap<>();
        f.put("label", new Field(RoomServiceExtendedModel::getLabel,
                (t, r) -> t.setLabel(r.getLabel())));
        f.put("roomTypeId", new Field(RoomServiceExtendedModel::getRoomTypeId,
                (t, r) -> t.setRoomTypeId(r.getRoomTypeId())));
        f.put("ceilingHeight", new Field(RoomServiceExtendedModel::getCeilingHeight,
                (t, r) -> t.setCeilingHeight(r.getCeilingHeight())));
        f.put("internalCorners", new Field(RoomServiceExtendedModel::getInternalCorners,
                (t, r) -> t.setInternalCorners(r.getInternalCorners())));
        f.put(GEOMETRY, new Field(RoomServiceExtendedModel::getGeometry,
                (t, r) -> t.setGeometry(r.getGeometry())));
        f.put("doorCount", new Field(RoomServiceExtendedModel::getDoorCount,
                (t, r) -> t.setDoorCount(r.getDoorCount())));
        f.put("windowCount", new Field(RoomServiceExtendedModel::getWindowCount,
                (t, r) -> t.setWindowCount(r.getWindowCount())));
        f.put("doorHeight", new Field(RoomServiceExtendedModel::getDoorHeight,
                (t, r) -> t.setDoorHeight(r.getDoorHeight())));
        f.put("doorWidth", new Field(RoomServiceExtendedModel::getDoorWidth,
                (t, r) -> t.setDoorWidth(r.getDoorWidth())));
        f.put("windowHeight", new Field(RoomServiceExtendedModel::getWindowHeight,
                (t, r) -> t.setWindowHeight(r.getWindowHeight())));
        f.put("windowWidth", new Field(RoomServiceExtendedModel::getWindowWidth,
                (t, r) -> t.setWindowWidth(r.getWindowWidth())));
        f.put("wallGap", new Field(RoomServiceExtendedModel::getWallGap,
                (t, r) -> t.setWallGap(r.getWallGap())));
        f.put("finishGap", new Field(RoomServiceExtendedModel::getFinishGap,
                (t, r) -> t.setFinishGap(r.getFinishGap())));
        f.put("narrowPlace", new Field(RoomServiceExtendedModel::getNarrowPlace,
                (t, r) -> t.setNarrowPlace(r.getNarrowPlace())));
        f.put("floorArea", new Field(RoomServiceExtendedModel::getFloorArea,
                (t, r) -> t.setFloorArea(r.getFloorArea())));
        f.put("wallArea", new Field(RoomServiceExtendedModel::getWallArea,
                (t, r) -> t.setWallArea(r.getWallArea())));
        f.put("perimeter", new Field(RoomServiceExtendedModel::getPerimeter,
                (t, r) -> t.setPerimeter(r.getPerimeter())));
        f.put("doorArea", new Field(RoomServiceExtendedModel::getDoorArea,
                (t, r) -> t.setDoorArea(r.getDoorArea())));
        f.put("windowArea", new Field(RoomServiceExtendedModel::getWindowArea,
                (t, r) -> t.setWindowArea(r.getWindowArea())));
        return java.util.Collections.unmodifiableMap(f);
    }
}
