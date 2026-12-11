package com.roost.service;

import com.roost.event.PropertyPhotosAddedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import static com.roost.config.AsyncConfig.THUMBNAIL_EXECUTOR;

/**
 * Makes card-size copies of a listing's new photos once the save has
 * committed, off the request thread (see AsyncConfig).
 *
 * <p>Best effort: a photo that fails is logged and skipped, and the app shows
 * the original until a thumbnail exists.
 */
@Component
public class PropertyPhotoThumbnailListener {

    private static final Logger log = LoggerFactory.getLogger(PropertyPhotoThumbnailListener.class);

    private final PhotoThumbnailService thumbnails;

    public PropertyPhotoThumbnailListener(PhotoThumbnailService thumbnails) {
        this.thumbnails = thumbnails;
    }

    @Async(THUMBNAIL_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPhotosAdded(PropertyPhotosAddedEvent event) {
        for (String url : event.photoUrls()) {
            try {
                thumbnails.generate(url);
            } catch (RuntimeException e) {
                log.warn("Could not make a thumbnail for {}", url, e);
            }
        }
    }
}
