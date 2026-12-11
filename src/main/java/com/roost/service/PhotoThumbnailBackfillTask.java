package com.roost.service;

import com.roost.repository.PropertyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Makes card-size thumbnails for listing photos uploaded before thumbnails
 * existed, and for any whose thumbnail failed when the listing was saved.
 *
 * <p>Walks the listings in id order, a small batch per run, and skips a photo
 * whose thumbnail is already there. When the walk reaches the end it stops
 * until the app restarts; photos added afterwards get theirs when the listing
 * is saved. Safe if two instances run it at once: writing a thumbnail is
 * idempotent.
 *
 * <p>Config (all optional):
 * <ul>
 *   <li>{@code roost.thumbnails.backfill.enabled} default true</li>
 *   <li>{@code roost.thumbnails.backfill.batch-size} listings per run, default 10</li>
 *   <li>{@code roost.thumbnails.backfill.interval-ms} default 60000</li>
 *   <li>{@code roost.thumbnails.backfill.initial-delay-ms} default 180000</li>
 * </ul>
 */
@Component
public class PhotoThumbnailBackfillTask {

    private static final Logger log = LoggerFactory.getLogger(PhotoThumbnailBackfillTask.class);

    /**
     * When every photo in a batch fails with an error (as opposed to being
     * skipped), storage is probably down, so the same batch is tried again on
     * the next run. After this many runs in a row the batch is moved past,
     * so one photo that can never succeed cannot hold the walk up for good.
     */
    static final int MAX_STALLED_RUNS = 3;

    private final PropertyRepository propertyRepository;
    private final PhotoThumbnailService thumbnails;
    private final boolean enabled;
    private final int batchSize;

    /** The last listing id handled; the walk resumes after it. */
    private long cursor = 0;
    private boolean finished;
    private int stalledRuns;
    private int madeSoFar;

    public PhotoThumbnailBackfillTask(
            PropertyRepository propertyRepository,
            PhotoThumbnailService thumbnails,
            @Value("${roost.thumbnails.backfill.enabled:true}") boolean enabled,
            @Value("${roost.thumbnails.backfill.batch-size:10}") int batchSize) {
        this.propertyRepository = propertyRepository;
        this.thumbnails = thumbnails;
        this.enabled = enabled;
        this.batchSize = batchSize;
    }

    @Scheduled(
            fixedDelayString = "${roost.thumbnails.backfill.interval-ms:60000}",
            initialDelayString = "${roost.thumbnails.backfill.initial-delay-ms:180000}")
    public void run() {
        if (!enabled || finished) {
            return;
        }

        List<Long> ids;
        Set<String> photos;
        try {
            ids = propertyRepository.findIdsAfter(cursor, PageRequest.of(0, batchSize));
            photos = ids.isEmpty() ? Set.of() : photoUrlsOf(ids);
        } catch (RuntimeException e) {
            log.warn("Thumbnail backfill: could not load a batch: {}", e.getMessage());
            return;
        }
        if (ids.isEmpty()) {
            finished = true;
            log.info("Thumbnail backfill complete: {} thumbnails made since startup", madeSoFar);
            return;
        }

        int made = 0;
        int failed = 0;
        for (String url : photos) {
            try {
                if (thumbnails.generateIfMissing(url)) {
                    made++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("Thumbnail backfill: could not make a thumbnail for {}", url, e);
            }
        }
        madeSoFar += made;
        log.info("Thumbnail backfill: {} made, {} failed, of {} photos on {} listings",
                made, failed, photos.size(), ids.size());

        if (failed > 0 && failed == photos.size() && ++stalledRuns < MAX_STALLED_RUNS) {
            return;
        }
        stalledRuns = 0;
        cursor = ids.get(ids.size() - 1);
    }

    private Set<String> photoUrlsOf(List<Long> ids) {
        Set<String> urls = new LinkedHashSet<>();
        addNonBlank(urls, propertyRepository.findCoverPhotoUrls(ids));
        addNonBlank(urls, propertyRepository.findGalleryPhotoUrls(ids));
        return urls;
    }

    private static void addNonBlank(Set<String> urls, List<String> found) {
        for (String url : found) {
            if (url != null && !url.isBlank()) {
                urls.add(url);
            }
        }
    }
}
