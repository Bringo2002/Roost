package com.roost.event;

import java.util.List;

/**
 * Raised once a listing is saved with photos it did not have before. Listened
 * for by PropertyPhotoThumbnailListener, which makes their card-size copies
 * after the save has committed, off the request thread.
 */
public record PropertyPhotosAddedEvent(List<String> photoUrls) {
}
