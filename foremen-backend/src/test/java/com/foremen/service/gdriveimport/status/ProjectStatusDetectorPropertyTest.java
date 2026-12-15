package com.foremen.service.gdriveimport.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.status.ProjectStatusDetector.Detection;
import com.foremen.service.gdriveimport.status.ProjectStatusDetector.Source;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

/**
 * Property 12 (FOR-05-04c): Status detection is deterministic, monotone in the signals, and an override always
 * wins.
 *
 * <p>Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 12
 *
 * <p><b>Validates: Requirements 27.2, 27.4, 27.5</b>
 */
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 12")
class ProjectStatusDetectorPropertyTest {

    /**
     * Any combination of the nine signals. A signal can only come from a group that was read, so the list of
     * read groups is never empty when a signal is present.
     */
    @Provide
    Arbitrary<StatusSignals> signals() {
        Arbitrary<Boolean> b = Arbitraries.of(true, false);
        Arbitrary<List<ParseGroup>> groups = Arbitraries.of(ParseGroup.values()).list().uniqueElements()
                .ofMaxSize(4);
        return b.list().ofSize(9).flatMap(f -> groups.map(g -> build(f, g)));
    }

    private static StatusSignals build(List<Boolean> f, List<ParseGroup> groups) {
        boolean any = f.stream().anyMatch(Boolean::booleanValue);
        List<ParseGroup> read = any && groups.isEmpty() ? List.of(ParseGroup.OFERTA) : groups;
        return new StatusSignals(f.get(0), f.get(1), f.get(2), f.get(3), f.get(4), f.get(5), f.get(6), f.get(7),
                f.get(8), read);
    }

    @Provide
    Arbitrary<Integer> signalIndex() {
        return Arbitraries.integers().between(0, 8);
    }

    private static StatusSignals with(StatusSignals s, int idx) {
        boolean[] f = {s.s1Progress(), s.s2MoneyReceived(), s.s3ActiveAnnex(), s.s4PurchasesMade(),
                s.s5DeliveriesReceived(), s.w1ScheduleExists(), s.w2WorkersAssigned(), s.w3EstimateApproved(),
                s.w4PaymentDated()};
        f[idx] = true;
        List<ParseGroup> read = s.groupsRead().isEmpty() ? List.of(ParseGroup.OFERTA) : s.groupsRead();
        return new StatusSignals(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8], read);
    }

    @Property
    void automaticResultFollowsTheCombinationTable(@ForAll("signals") StatusSignals s) {
        Detection d = ProjectStatusDetector.detect(s, null);

        boolean active = s.strongCount() >= 1 || s.weakCount() >= 2;
        assertThat(d.source()).isEqualTo(Source.AUTO);
        assertThat(d.status()).isEqualTo(active ? ImportProjectStatus.ACTIVE : ImportProjectStatus.DRAFT);
        assertThat(d.ambiguous()).isEqualTo(s.strongCount() == 0 && s.weakCount() == 1);
        assertThat(d.undetected()).isEqualTo(!active && s.weakCount() == 0 && s.groupsRead().isEmpty());
    }

    @Property
    void detectionIsDeterministic(@ForAll("signals") StatusSignals s) {
        assertThat(ProjectStatusDetector.detect(s, null)).isEqualTo(ProjectStatusDetector.detect(s, null));
    }

    @Property
    void addingASignalNeverTurnsActiveIntoDraft(@ForAll("signals") StatusSignals s,
                                                @ForAll("signalIndex") int idx) {
        Detection before = ProjectStatusDetector.detect(s, null);
        Detection after = ProjectStatusDetector.detect(with(s, idx), null);

        if (before.status() == ImportProjectStatus.ACTIVE) {
            assertThat(after.status()).isEqualTo(ImportProjectStatus.ACTIVE);
        }
    }

    @Property
    void overrideAlwaysWins(@ForAll("signals") StatusSignals s, @ForAll ImportProjectStatus override) {
        Detection d = ProjectStatusDetector.detect(s, override);

        assertThat(d.status()).isEqualTo(override);
        assertThat(d.source()).isEqualTo(Source.USER);
        assertThat(d.ambiguous()).isFalse();
        assertThat(d.undetected()).isFalse();
    }
}
