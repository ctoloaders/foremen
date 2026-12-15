package com.foremen.service.gdriveimport.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.status.ProjectStatusDetector.Detection;
import com.foremen.service.gdriveimport.status.ProjectStatusDetector.Source;

/** FOR-05-04c task 22.1 - the combination table of design H1. */
class ProjectStatusDetectorTest {

    private static final List<ParseGroup> READ = List.of(ParseGroup.OFERTA);

    private static StatusSignals signals(boolean strong, int weak, List<ParseGroup> read) {
        return new StatusSignals(strong, false, false, false, false,
                weak >= 1, weak >= 2, weak >= 3, weak >= 4, read);
    }

    @Test
    void oneStrongSignalIsActive() {
        Detection d = ProjectStatusDetector.detect(signals(true, 0, READ), null);
        assertThat(d.status()).isEqualTo(ImportProjectStatus.ACTIVE);
        assertThat(d.source()).isEqualTo(Source.AUTO);
        assertThat(d.ambiguous()).isFalse();
        assertThat(d.undetected()).isFalse();
    }

    @Test
    void twoWeakSignalsAreActive() {
        Detection d = ProjectStatusDetector.detect(signals(false, 2, READ), null);
        assertThat(d.status()).isEqualTo(ImportProjectStatus.ACTIVE);
        assertThat(d.ambiguous()).isFalse();
    }

    @Test
    void oneWeakSignalIsAmbiguousDraft() {
        Detection d = ProjectStatusDetector.detect(signals(false, 1, READ), null);
        assertThat(d.status()).isEqualTo(ImportProjectStatus.DRAFT);
        assertThat(d.ambiguous()).isTrue();
        assertThat(d.undetected()).isFalse();
    }

    @Test
    void noSignalWithReadableGroupIsPlainDraft() {
        Detection d = ProjectStatusDetector.detect(signals(false, 0, READ), null);
        assertThat(d.status()).isEqualTo(ImportProjectStatus.DRAFT);
        assertThat(d.ambiguous()).isFalse();
        assertThat(d.undetected()).isFalse();
    }

    @Test
    void nothingReadableIsUndetectedDraft() {
        Detection d = ProjectStatusDetector.detect(signals(false, 0, List.of()), null);
        assertThat(d.status()).isEqualTo(ImportProjectStatus.DRAFT);
        assertThat(d.undetected()).isTrue();
        assertThat(d.ambiguous()).isFalse();
    }

    @Test
    void overrideWinsOverSignals() {
        Detection draft = ProjectStatusDetector.detect(signals(true, 4, READ), ImportProjectStatus.DRAFT);
        assertThat(draft.status()).isEqualTo(ImportProjectStatus.DRAFT);
        assertThat(draft.source()).isEqualTo(Source.USER);
        assertThat(draft.ambiguous()).isFalse();

        Detection active = ProjectStatusDetector.detect(StatusSignals.none(), ImportProjectStatus.ACTIVE);
        assertThat(active.status()).isEqualTo(ImportProjectStatus.ACTIVE);
        assertThat(active.source()).isEqualTo(Source.USER);
        assertThat(active.undetected()).isFalse();
    }

    @Test
    void signalCodesAreListedInFixedOrder() {
        StatusSignals s = new StatusSignals(true, false, false, false, true, false, true, false, true, READ);
        assertThat(s.codes()).containsExactly("S1", "S5", "W2", "W4");
    }
}
