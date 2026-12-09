package com.foremen.service.notification.channel;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * FOR-05-07c (Requirement 7.7): registers {@link NotificationChannelsProperties} and provides the
 * dedicated, bounded executor the notification fan-out runs on
 * ({@code @Async("notificationChannelExecutor")}). Defaults: core 2, max 8, queue 500. A full queue
 * rejects the task ({@code AbortPolicy}); the listener logs and drops it, so the in-app notification
 * is never affected.
 */
@Configuration
@EnableAsync
@EnableConfigurationProperties(NotificationChannelsProperties.class)
public class NotificationChannelExecutorConfig {

    /** Bean name of the fan-out executor. */
    public static final String EXECUTOR = "notificationChannelExecutor";

    @Bean(EXECUTOR)
    public ThreadPoolTaskExecutor notificationChannelExecutor(NotificationChannelsProperties properties) {
        NotificationChannelsProperties.Executor cfg = properties.executor();
        int core = Math.max(1, cfg.core());
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(core);
        ex.setMaxPoolSize(Math.max(core, cfg.max()));
        ex.setQueueCapacity(Math.max(0, cfg.queue()));
        ex.setThreadNamePrefix("notif-channel-");
        ex.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        ex.setWaitForTasksToCompleteOnShutdown(false);
        ex.initialize();
        return ex;
    }
}
