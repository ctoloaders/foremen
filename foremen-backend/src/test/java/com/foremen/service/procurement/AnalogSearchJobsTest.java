package com.foremen.service.procurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.model.AnalogSearchSnapshot;
import com.foremen.dao.model.AnalogSearchSnapshot.Hit;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.service.procurement.ProjectMaterialAiService.AnalogLink;

/**
 * FOR-11-07b bug-report R2 #15/#16: background analog search — links first, then pages checked one by one with
 * "done of total", dead and duplicate pages dropped; old snapshots read as finished.
 */
class AnalogSearchJobsTest {

    private static AnalogSearchSnapshot first() {
        return new AnalogSearchSnapshot("q", "now", List.of(), AnalogSearchSnapshot.RUNNING, 0, 0, "job");
    }

    private static Hit link(String url) {
        return new Hit("t " + url, url, null, null, null, null, null, false);
    }

    @Test
    void progressCountsCheckedPagesAndDropsDeadAndDuplicateOnes() {
        AnalogSearchJobs.Progress p = new AnalogSearchJobs.Progress(first(),
                List.of(link("https://a.pl/1"), link("https://b.pl/2"), link("https://c.pl/3")));
        AnalogSearchSnapshot s0 = p.snapshot(AnalogSearchSnapshot.RUNNING);
        assertThat(s0.total()).isEqualTo(3);
        assertThat(s0.done()).isZero();
        assertThat(s0.hits()).extracting(Hit::checked).containsOnly(false);

        AnalogSearchSnapshot s1 = p.complete(0, new ProjectMaterialAiService.Hit("A", "https://a.pl/1", null,
                "https://a.pl/img.jpg", "Geberit", "10 PLN", "a.pl"));
        assertThat(s1.hits().get(0).manufacturer()).isEqualTo("Geberit");
        assertThat(s1.hits().get(0).seller()).isEqualTo("a.pl");
        assertThat(s1.done()).isEqualTo(1);
        assertThat(s1.status()).isEqualTo(AnalogSearchSnapshot.RUNNING);
        assertThat(s1.hits().get(0).imageUrl()).isEqualTo("https://a.pl/img.jpg");
        assertThat(s1.hits().get(0).checked()).isTrue();

        AnalogSearchSnapshot s2 = p.complete(1, null); // not a Polish shop / redirect failed: dropped
        assertThat(s2.hits()).hasSize(2);
        AnalogSearchSnapshot s3 = p.complete(2, new ProjectMaterialAiService.Hit("A again", "https://a.pl/1", null,
                null, null, null, null)); // redirects to the same page as hit 0
        assertThat(s3.hits()).hasSize(1);
        assertThat(s3.done()).isEqualTo(3);
        assertThat(p.finish().status()).isEqualTo(AnalogSearchSnapshot.DONE);
    }

    @Test
    void finishDropsPagesStillUncheckedAtTheDeadline() {
        AnalogSearchJobs.Progress p = new AnalogSearchJobs.Progress(first(),
                List.of(link("https://a.pl/1"), link("https://b.pl/2")));
        p.complete(0, new ProjectMaterialAiService.Hit("A", "https://a.pl/1", null, null, null, null, null));
        AnalogSearchSnapshot done = p.finish();
        assertThat(done.status()).isEqualTo(AnalogSearchSnapshot.DONE);
        assertThat(done.hits()).hasSize(1);
        assertThat(done.done()).isEqualTo(2);
    }

    private static AnalogSearchSnapshot snap(String query, String at) {
        return new AnalogSearchSnapshot(query, at, List.of());
    }

    @Test
    @DisplayName("Round 8 #5: a client sees only the client search; staff see the newer of both")
    void visibilityPerSide() {
        AnalogSearchSnapshot client = snap("client", "2026-12-24T10:00:00+01:00");
        AnalogSearchSnapshot staffNewer = snap("staff", "2026-12-24T11:00:00+01:00");
        AnalogSearchSnapshot staffOlder = snap("staff", "2026-12-24T09:00:00+01:00");
        assertThat(AnalogSearchJobs.visibleTo(false, client, staffNewer)).isSameAs(client);
        assertThat(AnalogSearchJobs.visibleTo(false, null, staffNewer)).isNull();
        assertThat(AnalogSearchJobs.visibleTo(true, client, staffNewer)).isSameAs(staffNewer);
        assertThat(AnalogSearchJobs.visibleTo(true, client, staffOlder)).isSameAs(client);
        assertThat(AnalogSearchJobs.visibleTo(true, client, null)).isSameAs(client);
        assertThat(AnalogSearchJobs.visibleTo(true, null, staffNewer)).isSameAs(staffNewer);
    }

    @Test
    @DisplayName("Round 8 #5: both sides can search one position at once; each writes its own column")
    void bothSidesRunAtOnceAndWriteTheirOwnColumn() throws Exception {
        ProjectMaterialAiService ai = mock(ProjectMaterialAiService.class);
        when(ai.searchLinks(any(), org.mockito.ArgumentMatchers.anyInt())).thenAnswer(inv -> {
            Thread.sleep(150);
            return List.of();
        });
        PurchasePositionDao dao = mock(PurchasePositionDao.class);
        PurchasePositionEntity position = new PurchasePositionEntity();
        when(dao.findById(7L)).thenReturn(java.util.Optional.of(position));
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        jakarta.persistence.EntityManager em = mock(jakarta.persistence.EntityManager.class);
        when(em.find(org.mockito.ArgumentMatchers.eq(PurchasePositionEntity.class), any())).thenReturn(position);
        java.util.List<String> updates = new java.util.concurrent.CopyOnWriteArrayList<>();
        when(em.createQuery(org.mockito.ArgumentMatchers.anyString())).thenAnswer(inv -> {
            updates.add(inv.getArgument(0));
            jakarta.persistence.Query q = mock(jakarta.persistence.Query.class);
            when(q.setParameter(org.mockito.ArgumentMatchers.anyString(), any())).thenReturn(q);
            return q;
        });
        AnalogSearchJobs jobs = new AnalogSearchJobs(ai, dao, tm);
        org.springframework.test.util.ReflectionTestUtils.setField(jobs, "entityManager", em);

        AnalogSearchSnapshot client = jobs.start("bateria", 7L, AnalogSearchJobs.Side.CLIENT);
        AnalogSearchSnapshot staff = jobs.start("bateria", 7L, AnalogSearchJobs.Side.STAFF);
        assertThat(client.status()).isEqualTo(AnalogSearchSnapshot.RUNNING);
        assertThat(staff.status()).isEqualTo(AnalogSearchSnapshot.RUNNING);
        assertThat(staff.jobId()).as("the staff search does not reuse the client's running job")
                .isNotEqualTo(client.jobId());
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < until
                && updates.stream().noneMatch(u -> u.contains("analogSearchStaff"))) {
            Thread.sleep(20);
        }
        assertThat(updates).anyMatch(u -> u.contains("p.analogSearchLast ="));
        assertThat(updates).anyMatch(u -> u.contains("p.analogSearchStaff ="));
        jobs.shutdown();
    }

    @Test
    void searchWithoutPositionIsKeptInMemoryAndFoundByJobId() throws Exception {
        ProjectMaterialAiService ai = mock(ProjectMaterialAiService.class);
        when(ai.searchLinks(any(), org.mockito.ArgumentMatchers.eq(0)))
                .thenReturn(List.of(new AnalogLink("A", "https://a.pl/1")));
        when(ai.enrich(any())).thenReturn(new ProjectMaterialAiService.Hit("A", "https://a.pl/1", null, null, null,
                "5 PLN", null));
        AnalogSearchJobs jobs = new AnalogSearchJobs(ai, mock(PurchasePositionDao.class),
                mock(PlatformTransactionManager.class));
        AnalogSearchSnapshot started = jobs.start("bateria", null, AnalogSearchJobs.Side.CLIENT);
        assertThat(started.status()).isEqualTo(AnalogSearchSnapshot.RUNNING);
        AnalogSearchSnapshot state = null;
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < until) {
            state = jobs.find(started.jobId());
            if (state != null && AnalogSearchSnapshot.DONE.equals(state.status())) {
                break;
            }
            Thread.sleep(20);
        }
        assertThat(state).isNotNull();
        assertThat(state.status()).isEqualTo(AnalogSearchSnapshot.DONE);
        assertThat(state.hits()).singleElement().satisfies(h -> assertThat(h.price()).isEqualTo("5 PLN"));
        jobs.shutdown();
    }

    @Test
    void laterBatchesAppendUniqueLinksUpToTheLimit() {
        AnalogSearchJobs.Progress p = new AnalogSearchJobs.Progress(first(), List.of());
        assertThat(p.add(new AnalogLink("A", "https://a.pl/1"), 2)).isZero();
        assertThat(p.add(new AnalogLink("A", "https://a.pl/1"), 2)).isEqualTo(-1); // duplicate
        assertThat(p.add(new AnalogLink("B", "https://b.pl/1"), 2)).isEqualTo(1);
        assertThat(p.add(new AnalogLink("C", "https://c.pl/1"), 2)).isEqualTo(-1); // limit reached
        assertThat(p.snapshot(AnalogSearchSnapshot.RUNNING).total()).isEqualTo(2);
    }

    @Test
    void onlyPolishShops() {
        assertThat(ProjectMaterialAiService.polishShop("lazienkaplus.pl")).isTrue();
        assertThat(ProjectMaterialAiService.polishShop("www.sklep.com.pl")).isTrue();
        assertThat(ProjectMaterialAiService.polishShop("santehnika-online.ru")).isFalse();
        assertThat(ProjectMaterialAiService.polishShop("vertexaisearch.cloud.google.com")).isFalse();
        assertThat(ProjectMaterialAiService.polishShop(null)).isFalse();
    }

    @Test
    void priceAndBrandFromPageMarkup() {
        String html = "<strong class=\"price-products\">0,00\u00a0zł</strong>"
                + "<span class=\"main-price\">1\u00a0458,86\u00a0zł</span>"
                + "<meta itemprop=\"brand\" content=\"GEBERIT\">";
        assertThat(ProjectMaterialAiService.shownPrice(html)).isEqualTo("1458.86 PLN");
        assertThat(ProjectMaterialAiService.metaBrand(html)).isEqualTo("GEBERIT");
        assertThat(ProjectMaterialAiService.shownPrice("<span class=\"price\">12 EUR</span>")).isNull();
        assertThat(ProjectMaterialAiService.amountOf("288.98 PLN")).isEqualByComparingTo("288.98");
        assertThat(ProjectMaterialAiService.amountOf("12.00 EUR")).isNull();
        assertThat(ProjectMaterialAiService.pageText("<head><script>var x=1;</script>"
                + "<meta property=\"og:title\" content=\"Sigma20\"></head><body><h1>Przycisk&nbsp;Sigma20</h1></body>"))
                .contains("og:title").contains("Przycisk Sigma20").doesNotContain("var x");
        assertThat(ProjectMaterialAiService.tidyPrice("273.170000 PLN")).isEqualTo("273.17 PLN");
        assertThat(ProjectMaterialAiService.tidyPrice("199")).isEqualTo("199.00 PLN");
        assertThat(ProjectMaterialAiService.tidyPrice("0.00 PLN")).isNull();
        assertThat(ProjectMaterialAiService.unescape("Przycisk podw&oacute;jny &amp; ramka &#322;")).isEqualTo(
                "Przycisk podwójny & ramka ł");
    }

    @Test
    void oldStoredSnapshotReadsAsFinished() throws Exception {
        String old = "{\"query\":\"q\",\"searchedAt\":\"x\",\"hits\":[{\"title\":\"t\",\"url\":\"https://a.pl\"}]}";
        AnalogSearchSnapshot s = new ObjectMapper().readValue(old, AnalogSearchSnapshot.class);
        assertThat(s.hits()).hasSize(1);
        assertThat(s.status()).isNull(); // the UI treats a missing status as finished
        assertThat(s.hits().get(0).checked()).isNull();
    }
}
