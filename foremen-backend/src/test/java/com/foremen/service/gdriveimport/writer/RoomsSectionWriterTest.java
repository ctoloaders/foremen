package com.foremen.service.gdriveimport.writer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.RoomTypeDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.service.RoomService;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.UnitOutcome;

/** FOR-05-04c task 10.1 (Requirements 12.1, 13.2, 16.1, 17.2, 17.3) - delete and natural-key skip of the rooms writer. */
class RoomsSectionWriterTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    private final RoomService roomService = mock(RoomService.class);
    private final RoomDao roomDao = mock(RoomDao.class);
    private final GdriveImportJobDao jobDao = mock(GdriveImportJobDao.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private final RoomsSectionWriter writer = new RoomsSectionWriter(roomService, roomDao,
            mock(RoomTypeDao.class), mock(GdriveImportProperties.class), jobDao,
            mock(jakarta.persistence.EntityManager.class), txm,
            mock(com.foremen.service.gdriveimport.roomtype.RoomTypeDetector.class));

    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);

    RoomsSectionWriterTest() {
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        GdriveImportJobEntity job = mock(GdriveImportJobEntity.class);
        when(job.getFinishedAt()).thenReturn(FINISHED);
        when(jobDao.findById(7L)).thenReturn(Optional.of(job));
    }

    private static RoomEntity room(long id, Long jobId, String section, LocalDateTime updated) {
        RoomEntity r = new RoomEntity();
        r.setId(id);
        r.setImportJobId(jobId);
        r.setImportSectionCode(section);
        r.setUpdatedDate(updated);
        return r;
    }

    @Test
    void deleteRemovesUneditedTaggedRoomsAndKeepsEditedOnes() {
        RoomEntity unedited = room(1, 7L, "ROOMS", FINISHED.minusMinutes(1));
        RoomEntity edited = room(2, 7L, "ROOMS", FINISHED.plusMinutes(5));
        RoomEntity untagged = room(3, null, null, FINISHED.minusDays(1));
        RoomEntity otherSection = room(4, 7L, "ESTIMATE", FINISHED.minusDays(1));
        when(roomDao.findByProjectId(1L)).thenReturn(List.of(unedited, edited, untagged, otherSection));

        DeletePlan plan = writer.delete(ctx);

        assertEquals(1, plan.toDelete());
        assertEquals(1, plan.kept());
        assertEquals(DeletePlan.EDITED_AFTER_IMPORT, plan.keptRecords().get(0).code());
        assertEquals(2L, plan.keptRecords().get(0).params().get("id"));
        assertEquals(UnitOutcome.SUCCEEDED, plan.deleteUnit().apply(0));
        verify(roomService).deleteById(1L);
        verify(roomService, never()).deleteById(2L);
        verify(roomService, never()).deleteById(3L);
    }

    @Test
    void writeUnitSkipsRoomWhoseNormalizedNameExists() {
        Room salon = new Room("Salon", "Salon", "B", 3, null);
        var plan = new RoomsSectionWriter.Plan(List.of(new RoomsSectionWriter.Item(salon, false, false)), 1, null,
                List.of(), new NaturalKeyIndexes.Rooms(List.of("  SALON ")), new AtomicInteger());

        assertEquals(UnitOutcome.SKIPPED, writer.writeUnit(ctx, plan, 0));
        assertEquals(1, plan.alreadyPresent().get());
        assertEquals(1, ctx.report().build().lists().get("alreadyPresent").size());
        assertTrue(roomDaoUntouched());
    }

    private boolean roomDaoUntouched() {
        verify(roomService, never()).create(org.mockito.ArgumentMatchers.<List<com.foremen.service.model.RoomServiceExtendedModel>>any());
        return true;
    }
}
