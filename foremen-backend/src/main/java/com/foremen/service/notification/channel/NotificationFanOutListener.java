package com.foremen.service.notification.channel;

import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirements 7.2, 7.4, 7.7): starts the fan-out after the notification transaction
 * commits ({@code fallbackExecution = true} covers publication without a transaction). The work is
 * handed to the bounded {@code notificationChannelExecutor}; the submission is done here rather than
 * through {@code @Async} so that a rejected task (full queue) is caught, logged and dropped instead of
 * surfacing in the commit of the caller's transaction.
 */
@Slf4j
@Component
public class NotificationFanOutListener {

    private final NotificationFanOutService fanOut;
    private final Executor executor;

    public NotificationFanOutListener(NotificationFanOutService fanOut,
                                      @Qualifier(NotificationChannelExecutorConfig.EXECUTOR) Executor executor) {
        this.fanOut = fanOut;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onNotificationCreated(NotificationCreatedEvent event) {
        try {
            executor.execute(() -> fanOut.deliver(event.notificationId()));
        } catch (Throwable ex) {
            log.warn("notification fan-out dropped id={}: {}", event.notificationId(), ex.toString());
        }
    }
}
