package com.roost.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Enables {@code @Async} for background work that must not run on a
 * request thread -- e.g. the OpenStreetMap place lookup in
 * NominatimFacilitySource, which makes several throttled requests and
 * has no business making a GPS-verification request wait on it.
 *
 * A small dedicated pool, distinct from Spring's default
 * SimpleAsyncTaskExecutor (which spins up an unbounded number of
 * unpooled threads), so a burst of slow third-party calls can't exhaust
 * server threads.
 */
@Configuration
@EnableAsync
public class AsyncConfig implements AsyncConfigurer {

    private static final Logger log = LoggerFactory.getLogger(AsyncConfig.class);

    public static final String ENRICHMENT_EXECUTOR = "enrichmentExecutor";
    public static final String THUMBNAIL_EXECUTOR = "thumbnailExecutor";

    @Bean(ENRICHMENT_EXECUTOR)
    public Executor enrichmentExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(6);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("enrichment-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        executor.initialize();
        return executor;
    }

    /**
     * Photo resizing is CPU- and memory-heavy, so it gets its own small pool: two
     * workers at most, which bounds how many photos are in memory at once, and
     * nothing here can starve the enrichment pool. When the queue is full the
     * work is dropped rather than run on the request thread; a dropped photo
     * simply has no thumbnail yet, and the app falls back to the original.
     */
    @Bean(THUMBNAIL_EXECUTOR)
    public Executor thumbnailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("thumbnail-");
        executor.setRejectedExecutionHandler((task, pool) ->
                log.warn("Thumbnail queue is full; a photo is left without a thumbnail for now"));
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        executor.initialize();
        return executor;
    }

    @Override
    public Executor getAsyncExecutor() {
        return enrichmentExecutor();
    }
}
