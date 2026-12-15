package com.foremen.service.gdriveimport.writer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.RoomTypeDao;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.RoomTypeEntity;
import com.foremen.service.RoomService;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.RoomMetrics;
import com.foremen.service.gdriveimport.parse.ParseModel.WymiaryData;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.roomtype.CatalogueEntry;
import com.foremen.service.gdriveimport.roomtype.Detected;
import com.foremen.service.gdriveimport.roomtype.RoomTypeAssigner;
import com.foremen.service.gdriveimport.roomtype.RoomTypeDetector;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;

/**
 * FOR-05-04c task 19.6 (Requirements 21.2, 21.9, 21.10) - the room-type pre-pass of {@link RoomsSectionWriter#parse}:
 * one detector call per run with only the unresolved names, a failing detector does not fail the section, rooms
 * that are already present are not sent, and an answer with a code outside the catalogue is ignored.
 */
class RoomsSectionWriterRoomTypeTest {

    private static final RoomMetrics NO_METRICS = new RoomMetrics(null, null, null, null, null, null, null, null,
            null, null, null, null, null, null);

    /** Counts calls, records the names it was asked about and answers from a function. */
    private static final class FakeDetector implements RoomTypeDetector {
        final List<List<String>> calls = new ArrayList<>();
        private final Function<List<String>, Result> answer;

        FakeDetector(Function<List<String>, Result> answer) {
            this.answer = answer;
        }

        @Override
        public Result detect(List<String> names, List<CatalogueEntry> catalogue) {
            calls.add(List.copyOf(names));
            return answer.apply(names);
        }
    }

    private final RoomDao roomDao = mock(RoomDao.class);
    private final RoomTypeDao roomTypeDao = mock(RoomTypeDao.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private final GdriveImportProperties properties = mock(GdriveImportProperties.class);

    RoomsSectionWriterRoomTypeTest() {
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(properties.roomTypeMinConfidence()).thenReturn(0.7);
        when(roomTypeDao.findAll()).thenReturn(List.of(type(1L, "kuchnia", "Кухня", "Kuchnia"),
                type(2L, "lazienka", "Ванная", "Łazienka"), type(3L, "pokoj", "Комната", "Pokój")));
    }

    private static RoomTypeEntity type(long id, String code, String ru, String pl) {
        RoomTypeEntity t = new RoomTypeEntity();
        t.setId(id);
        t.setCode(code);
        t.setNameRU(ru);
        t.setNamePL(pl);
        t.setActive(true);
        return t;
    }

    private static Room room(String name, String column) {
        return new Room(name, name, column, 3, NO_METRICS);
    }

    private RoomsSectionWriter writer(RoomTypeDetector detector) {
        return new RoomsSectionWriter(mock(RoomService.class), roomDao, roomTypeDao, properties,
                mock(GdriveImportJobDao.class), mock(jakarta.persistence.EntityManager.class), txm, detector);
    }

    private SectionContext context(Room... rooms) {
        ParseResult result = new ParseResult(ParseGroup.WYMIARY, 1, true,
                new WymiaryData(List.of(rooms), NO_METRICS, null, null), List.of());
        return new SectionContext(7L, 1L, 2L, null, ParseCache.ofOutcomes(g -> ParseOutcome.unchecked(result)),
                new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);
    }

    private static RoomEntity existing(String label) {
        RoomEntity e = new RoomEntity();
        e.setLabel(label);
        return e;
    }

    @Test
    void detectorIsCalledOnceWithOnlyTheNamesTheExactResolverLeavesOpen() {
        FakeDetector detector = new FakeDetector(names -> RoomTypeDetector.Result.empty());

        RoomsSectionWriter.Plan plan = writer(detector).parse(
                context(room("Kuchnia", "B"), room("Xyzzy", "C"), room("Qwerty", "D")));

        assertEquals(1, detector.calls.size());
        assertEquals(List.of("Xyzzy", "Qwerty"), detector.calls.get(0));
        assertEquals(RoomTypeAssigner.Method.EXACT, plan.assigned().get("Kuchnia").method());
        assertEquals(RoomTypeAssigner.Method.UNKNOWN, plan.assigned().get("Xyzzy").method());
    }

    @Test
    void detectorIsNotCalledWhenEveryNameResolvesExactly() {
        FakeDetector detector = new FakeDetector(names -> RoomTypeDetector.Result.empty());

        writer(detector).parse(context(room("Kuchnia", "B"), room("Łazienka", "C")));

        assertTrue(detector.calls.isEmpty());
    }

    @Test
    void throwingDetectorLeavesTheSectionParsedWithNeutralTypes() {
        FakeDetector detector = new FakeDetector(names -> {
            throw new IllegalStateException("model down");
        });

        RoomsSectionWriter.Plan[] plan = new RoomsSectionWriter.Plan[1];
        assertDoesNotThrow(() -> plan[0] = writer(detector).parse(context(room("Xyzzy", "B"))));

        assertEquals(1, detector.calls.size());
        assertEquals(1, plan[0].items().size());
        RoomTypeAssigner.Assigned assigned = plan[0].assigned().get("Xyzzy");
        assertEquals(RoomTypeAssigner.Method.UNKNOWN, assigned.method());
        assertEquals("pokoj", assigned.code());
    }

    @Test
    void alreadyPresentRoomsAreNotSentToTheDetector() {
        when(roomDao.findByProjectId(1L)).thenReturn(List.of(existing("Xyzzy")));
        FakeDetector detector = new FakeDetector(names -> RoomTypeDetector.Result.empty());

        RoomsSectionWriter.Plan plan = writer(detector).parse(context(room("Xyzzy", "B"), room("Qwerty", "C")));

        assertEquals(List.of(List.of("Qwerty")), detector.calls);
        assertFalse(plan.assigned().containsKey("Xyzzy"));
        assertTrue(plan.assigned().containsKey("Qwerty"));
    }

    @Test
    void answerWithUnknownCodeIsIgnoredAndAnswerWithKnownCodeIsAccepted() {
        FakeDetector detector = new FakeDetector(names -> new RoomTypeDetector.Result(
                Map.of("Xyzzy", new Detected("no-such-type", 0.99), "Qwerty", new Detected("lazienka", 0.95)),
                null));

        RoomsSectionWriter.Plan plan = writer(detector).parse(context(room("Xyzzy", "B"), room("Qwerty", "C")));

        RoomTypeAssigner.Assigned ignored = plan.assigned().get("Xyzzy");
        assertEquals(RoomTypeAssigner.Method.UNKNOWN, ignored.method());
        assertEquals("pokoj", ignored.code());
        RoomTypeAssigner.Assigned accepted = plan.assigned().get("Qwerty");
        assertEquals(RoomTypeAssigner.Method.AI, accepted.method());
        assertEquals(2L, accepted.roomTypeId());
    }
}
