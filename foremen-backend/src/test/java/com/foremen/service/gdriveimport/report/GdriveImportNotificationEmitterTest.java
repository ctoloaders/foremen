package com.foremen.service.gdriveimport.report;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.offer.NotificationService;

/** Unit tests of {@link GdriveImportNotificationEmitter}. Validates: Requirements 16.1, 16.2, 16.3, 16.4. */
class GdriveImportNotificationEmitterTest {

    private final NotificationService service = mock(NotificationService.class);
    private final GdriveImportNotificationEmitter emitter = new GdriveImportNotificationEmitter(service);

    @Test
    void completedAndWarningsNotifyTheCreatorWithDeepLink() {
        emitter.onFinished(1L, 5L, 9L, GdriveImportStatus.COMPLETED, null);
        emitter.onFinished(1L, 5L, 9L, GdriveImportStatus.COMPLETED_WITH_WARNINGS, null);

        verify(service, org.mockito.Mockito.times(2))
                .create(9L, "notification.gdriveImport.completed", null, "/projects/5");
    }

    @Test
    void failedCarriesFailureCodeAsBody() {
        emitter.onFinished(1L, 5L, 9L, GdriveImportStatus.FAILED, "error.gdriveImport.parseFailed");

        verify(service).create(9L, "notification.gdriveImport.failed", "error.gdriveImport.parseFailed",
                "/projects/5");
    }

    @Test
    void cancelledSendsNothing() {
        emitter.onFinished(1L, 5L, 9L, GdriveImportStatus.CANCELLED, null);

        verifyNoInteractions(service);
    }

    @Test
    void missingRecipientIsSkippedAndServiceFailureSwallowed() {
        emitter.onFinished(1L, 5L, null, GdriveImportStatus.COMPLETED, null);
        verifyNoInteractions(service);

        when(service.create(anyLong(), any(), any(), any())).thenThrow(new IllegalStateException("db"));
        emitter.onFinished(1L, 5L, 9L, GdriveImportStatus.FAILED, "x"); // must not throw
    }
}
