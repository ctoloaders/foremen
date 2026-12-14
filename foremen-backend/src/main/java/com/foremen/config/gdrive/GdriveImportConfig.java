package com.foremen.config.gdrive;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * FOR-05-04b (design B8) - binds {@link GdriveImportProperties} and provides the two executors of
 * the Google Drive project import: one for job coordinators and one for section tasks.
 */
@Configuration
@EnableConfigurationProperties(GdriveImportProperties.class)
public class GdriveImportConfig {

    /** Runs job coordinators: 2 threads, queue of 10; a full queue rejects the start. */
    @Bean("gdriveImportTaskExecutor")
    public ThreadPoolTaskExecutor gdriveImportTaskExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(2);
        ex.setQueueCapacity(10);
        ex.setThreadNamePrefix("gdrive-import-");
        ex.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        ex.initialize();
        return ex;
    }

    /** Runs section tasks: {@code section-pool-size} threads (default 4). */
    @Bean("gdriveImportSectionExecutor")
    public ThreadPoolTaskExecutor gdriveImportSectionExecutor(GdriveImportProperties props) {
        int size = props.sectionPoolSize();
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(size);
        ex.setMaxPoolSize(size);
        ex.setQueueCapacity(Integer.MAX_VALUE);
        ex.setThreadNamePrefix("gdrive-section-");
        ex.initialize();
        return ex;
    }
}
