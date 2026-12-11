package com.roost.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;

/** Makes the card-size copy of a listing photo; see {@link PhotoThumbnails}. */
@Service
public class PhotoThumbnailService {

    private static final Logger log = LoggerFactory.getLogger(PhotoThumbnailService.class);

    /**
     * Photos are capped well below this on upload; the limit only guards the
     * server's memory against an object that got into the bucket some other way.
     */
    private static final int MAX_ORIGINAL_BYTES = 30 * 1024 * 1024;

    private final R2StorageService storage;

    public PhotoThumbnailService(R2StorageService storage) {
        this.storage = storage;
    }

    /**
     * Writes the thumbnail for the photo at {@code photoUrl}, replacing any
     * earlier one. Safe to repeat.
     *
     * @return true when a thumbnail was written; false when the URL is not one
     *         of this bucket's JPEG photos, or the photo could not be read as an image
     */
    public boolean generate(String photoUrl) {
        return generate(photoUrl, false);
    }

    /**
     * Like {@link #generate}, but leaves a photo that already has a thumbnail
     * alone, which is what makes a backfill cheap to run over everything.
     */
    public boolean generateIfMissing(String photoUrl) {
        return generate(photoUrl, true);
    }

    private boolean generate(String photoUrl, boolean onlyIfMissing) {
        String key = PhotoThumbnails.keyFromUrl(storage.getPublicBaseUrl(), photoUrl);
        String thumbnailKey = PhotoThumbnails.thumbnailKey(key);
        if (thumbnailKey == null) {
            return false;
        }
        if (onlyIfMissing && storage.exists(thumbnailKey)) {
            return false;
        }

        byte[] original = storage.download(key);
        if (original.length > MAX_ORIGINAL_BYTES) {
            log.warn("Skipping thumbnail for {}: the photo is {} bytes", key, original.length);
            return false;
        }
        byte[] thumbnail;
        try {
            thumbnail = PhotoResizer.resizeToWidth(original, PhotoThumbnails.CARD_WIDTH);
        } catch (IOException e) {
            log.warn("Skipping thumbnail for {}: {}", key, e.getMessage());
            return false;
        }
        storage.putPublic(thumbnailKey, thumbnail, "image/jpeg");
        return true;
    }
}
