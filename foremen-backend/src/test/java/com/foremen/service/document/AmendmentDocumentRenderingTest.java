package com.foremen.service.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.AmendmentLineEntity;
import com.foremen.dao.model.ChangeType;
import com.foremen.dao.model.EstimateAmendmentEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.service.signing.merge.AmendmentTemplateResolverAccess;
import com.foremen.service.signing.merge.TemplateViewTokens;

/**
 * FOR-06-09 bug-report Round 1 #1: the frozen PDF carries the document body, the template uses the
 * print-DTO tokens, and the amendment table has one row per work and room.
 */
class AmendmentDocumentRenderingTest {

    @Test
    @DisplayName("editor HTML becomes well-formed XHTML: void tags closed, &nbsp; and bare & escaped")
    void htmlBodyNormalised() {
        String xhtml = PdfFreezeService.bodyToXhtml("<p>A &nbsp;B<br>C & D</p><img src=\"x\"><hr>");
        assertThat(xhtml).isEqualTo("<p>A &#160;B<br/>C &amp; D</p><img src=\"x\"/><hr/>");
    }

    @Test
    @DisplayName("plain-text body becomes one escaped paragraph per line")
    void plainTextBody() {
        assertThat(PdfFreezeService.bodyToXhtml("Aneks <1>\n\nkoniec"))
                .isEqualTo("<p>Aneks &lt;1&gt;</p><p>&#160;</p><p>koniec</p>");
    }

    @Test
    @DisplayName("print-DTO paths are the resolver tokens; Bitrix codes are not rewritten")
    void aliases() {
        assertThat(TemplateViewTokens.canonical("client.name")).isEqualTo("client.name");
        assertThat(TemplateViewTokens.canonical("executor.nip")).isEqualTo("executor.nip");
        assertThat(TemplateViewTokens.canonical("document.createdAt")).isEqualTo("document.createdAt");
        assertThat(TemplateViewTokens.canonical("UfCrm1663076108RequisiteName"))
                .isEqualTo("UfCrm1663076108RequisiteName");
    }

    @Test
    @DisplayName("amendment rows: one per cost line, ordered by work code then room, schedule lines skipped, values escaped")
    void rows() {
        MeasurementUnitEntity m2 = new MeasurementUnitEntity();
        m2.setCode("m2");
        WorkItemEntity screed = new WorkItemEntity();
        screed.setCode("2.01");
        screed.setNamePL("Wylewka <posadzki>");
        screed.setUnit(m2);
        WorkItemEntity paint = new WorkItemEntity();
        paint.setCode("1.05");
        paint.setNamePL("Malowanie");
        paint.setUnit(m2);
        EstimateAmendmentEntity amendment = new EstimateAmendmentEntity();
        List<AmendmentLineEntity> lines = new ArrayList<>();
        lines.add(line(amendment, screed, room(2L, "Kuchnia"), "10", "50.00"));
        lines.add(line(amendment, screed, room(1L, "Salon"), "20", "50.00"));
        lines.add(line(amendment, paint, room(1L, "Salon"), "5", "12.50"));
        AmendmentLineEntity schedule = new AmendmentLineEntity();
        schedule.setChangeType(ChangeType.SCHEDULE_CHANGE);
        schedule.setScheduleDeltaHalfDays(4);
        lines.add(schedule);
        amendment.setLines(lines);

        String html = AmendmentTemplateResolverAccess.rows(amendment);
        assertThat(html).startsWith("<tr><td>1</td><td>Malowanie — Salon</td><td>5</td><td>m2</td><td>12,50</td><td>62,50</td></tr>");
        assertThat(html).contains("<tr><td>2</td><td>Wylewka &lt;posadzki&gt; — Salon</td><td>20</td>");
        assertThat(html).contains("<tr><td>3</td><td>Wylewka &lt;posadzki&gt; — Kuchnia</td><td>10</td>");
        assertThat(html.split("<tr>")).hasSize(4); // 3 rows (the schedule line has no row)
        assertThat(AmendmentTemplateResolverAccess.total(amendment)).isEqualTo("1\u00a0562,50");
    }

    @Test
    @DisplayName("a RU document uses the work item nameRU; PL keeps namePL")
    void workNameFollowsDocumentLanguage() {
        WorkItemEntity work = new WorkItemEntity();
        work.setCode("1.01");
        work.setNamePL("Malowanie");
        work.setNameRU("Покраска");
        EstimateAmendmentEntity amendment = new EstimateAmendmentEntity();
        amendment.setLines(new ArrayList<>(List.of(line(amendment, work, null, "1", "10"))));

        assertThat(AmendmentTemplateResolverAccess.rows(amendment, "RU")).contains(">Покраска<");
        assertThat(AmendmentTemplateResolverAccess.rows(amendment, "PL")).contains(">Malowanie<");
        assertThat(AmendmentTemplateResolverAccess.rows(amendment, "BILINGUAL")).contains(">Malowanie<");
    }

    private static RoomEntity room(Long id, String label) {
        RoomEntity room = new RoomEntity();
        room.setId(id);
        room.setLabel(label);
        return room;
    }

    private static AmendmentLineEntity line(EstimateAmendmentEntity amendment, WorkItemEntity work, RoomEntity room,
                                            String qty, String price) {
        AmendmentLineEntity line = new AmendmentLineEntity();
        line.setAmendment(amendment);
        line.setChangeType(ChangeType.ADDITIONAL_WORK);
        line.setWorkItem(work);
        line.setRoom(room);
        line.setDeltaQuantity(new BigDecimal(qty));
        line.setExtraUnitPrice(new BigDecimal(price));
        return line;
    }
}
