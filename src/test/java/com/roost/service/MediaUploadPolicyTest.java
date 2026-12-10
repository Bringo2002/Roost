package com.roost.service;

import com.roost.service.MediaUploadPolicy.Rejection;
import com.roost.service.MediaUploadPolicy.UploadSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Rule-by-rule tests for {@link MediaUploadPolicy}; no Spring context needed. */
class MediaUploadPolicyTest {

    private static final String SIZE = "4096";

    private static Rejection rejected(String type, String size, String contentType) {
        return assertThrows(Rejection.class, () -> MediaUploadPolicy.check(type, size, contentType));
    }

    @Test
    @DisplayName("a photo is signed as a JPEG with the short window, for the size it declared")
    void photoIsJpeg() {
        UploadSpec spec = MediaUploadPolicy.check("photo", SIZE, null);

        assertEquals("image/jpeg", spec.contentType());
        assertEquals(".jpg", spec.extension());
        assertEquals(15, spec.ttlMinutes());
        assertEquals(4096L, spec.sizeBytes());
    }

    @Test
    @DisplayName("a video that names no type is signed as MP4, as before the field existed")
    void videoDefaultsToMp4() {
        for (String unspecified : new String[] {null, "", "  "}) {
            UploadSpec spec = MediaUploadPolicy.check("video", SIZE, unspecified);

            assertEquals("video/mp4", spec.contentType());
            assertEquals(".mp4", spec.extension());
            assertEquals(60, spec.ttlMinutes());
        }
    }

    @Test
    @DisplayName("an MP4 video is signed as MP4")
    void mp4IsMp4() {
        UploadSpec spec = MediaUploadPolicy.check("video", SIZE, "video/mp4");

        assertEquals("video/mp4", spec.contentType());
        assertEquals(".mp4", spec.extension());
    }

    @Test
    @DisplayName("an iPhone QuickTime video is signed as QuickTime, so the type it sends matches")
    void quickTimeIsSignedAsSent() {
        UploadSpec spec = MediaUploadPolicy.check("video", SIZE, "video/quicktime");

        assertEquals("video/quicktime", spec.contentType());
        assertEquals(".mov", spec.extension());
        assertEquals(60, spec.ttlMinutes());
    }

    @Test
    @DisplayName("other video formats are refused")
    void otherVideoFormatsAreRefused() {
        Rejection e = rejected("video", SIZE, "video/x-msvideo");

        assertEquals(400, e.status());
        assertEquals("Videos must be MP4 or MOV.", e.getMessage());
    }

    @Test
    @DisplayName("a photo that is not a JPEG is refused")
    void nonJpegPhotoIsRefused() {
        Rejection e = rejected("photo", SIZE, "image/png");

        assertEquals(400, e.status());
        assertEquals("Photos must be JPEG.", e.getMessage());
    }

    @Test
    @DisplayName("a video type cannot be used to sign a photo, or the reverse")
    void typesDoNotCross() {
        rejected("photo", SIZE, "video/mp4");
        rejected("video", SIZE, "image/jpeg");
    }

    @Test
    @DisplayName("an unknown or missing type is refused")
    void unknownTypeIsRefused() {
        for (String type : new String[] {null, "", "audio", "VIDEO"}) {
            Rejection e = rejected(type, SIZE, null);

            assertEquals(400, e.status());
            assertEquals("type must be \"photo\" or \"video\"", e.getMessage());
        }
    }

    @Test
    @DisplayName("a file exactly at the limit is accepted")
    void atTheLimitIsAccepted() {
        assertEquals(MediaUploadPolicy.MAX_PHOTO_BYTES,
                MediaUploadPolicy.check("photo", String.valueOf(MediaUploadPolicy.MAX_PHOTO_BYTES), null).sizeBytes());
        assertEquals(MediaUploadPolicy.MAX_VIDEO_BYTES,
                MediaUploadPolicy.check("video", String.valueOf(MediaUploadPolicy.MAX_VIDEO_BYTES), null).sizeBytes());
    }

    @Test
    @DisplayName("a photo one byte over the limit is refused as too large")
    void oversizePhotoIsRefused() {
        Rejection e = rejected("photo", String.valueOf(MediaUploadPolicy.MAX_PHOTO_BYTES + 1), null);

        assertEquals(413, e.status());
        assertEquals("Photo is too large (max 15 MB).", e.getMessage());
    }

    @Test
    @DisplayName("a video one byte over the limit is refused as too large")
    void oversizeVideoIsRefused() {
        Rejection e = rejected("video", String.valueOf(MediaUploadPolicy.MAX_VIDEO_BYTES + 1), null);

        assertEquals(413, e.status());
        assertEquals("Video is too large (max 500 MB).", e.getMessage());
    }

    @Test
    @DisplayName("a missing size is refused, since the URL cannot be signed without it")
    void missingSizeIsRefused() {
        for (String size : new String[] {null, "", "  "}) {
            Rejection e = rejected("video", size, null);

            assertEquals(400, e.status());
            assertEquals("sizeBytes is required", e.getMessage());
        }
    }

    @Test
    @DisplayName("a size that is not a whole number is refused")
    void malformedSizeIsRefused() {
        for (String size : new String[] {"big", "1.5", "12MB", "99999999999999999999"}) {
            Rejection e = rejected("video", size, null);

            assertEquals(400, e.status());
            assertEquals("sizeBytes must be a whole number of bytes", e.getMessage());
        }
    }

    @Test
    @DisplayName("a zero or negative size is refused")
    void nonPositiveSizeIsRefused() {
        for (String size : new String[] {"0", "-1"}) {
            Rejection e = rejected("photo", size, null);

            assertEquals(400, e.status());
            assertEquals("sizeBytes must be greater than zero", e.getMessage());
        }
    }
}
