package com.roost.service;

import com.roost.service.MediaUploadPolicy.Rejection;
import com.roost.service.MediaUploadPolicy.UploadSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Rule-by-rule tests for {@link MediaUploadPolicy}; no Spring context needed. */
class MediaUploadPolicyTest {

    @Test
    @DisplayName("a photo is signed as a JPEG with the short window")
    void photoIsJpeg() {
        UploadSpec spec = MediaUploadPolicy.check("photo", null);

        assertEquals("image/jpeg", spec.contentType());
        assertEquals(".jpg", spec.extension());
        assertEquals(15, spec.ttlMinutes());
    }

    @Test
    @DisplayName("a video that names no type is signed as MP4, as before the field existed")
    void videoDefaultsToMp4() {
        for (String unspecified : new String[] {null, "", "  "}) {
            UploadSpec spec = MediaUploadPolicy.check("video", unspecified);

            assertEquals("video/mp4", spec.contentType());
            assertEquals(".mp4", spec.extension());
            assertEquals(60, spec.ttlMinutes());
        }
    }

    @Test
    @DisplayName("an MP4 video is signed as MP4")
    void mp4IsMp4() {
        UploadSpec spec = MediaUploadPolicy.check("video", "video/mp4");

        assertEquals("video/mp4", spec.contentType());
        assertEquals(".mp4", spec.extension());
    }

    @Test
    @DisplayName("an iPhone QuickTime video is signed as QuickTime, so the type it sends matches")
    void quickTimeIsSignedAsSent() {
        UploadSpec spec = MediaUploadPolicy.check("video", "video/quicktime");

        assertEquals("video/quicktime", spec.contentType());
        assertEquals(".mov", spec.extension());
        assertEquals(60, spec.ttlMinutes());
    }

    @Test
    @DisplayName("other video formats are refused")
    void otherVideoFormatsAreRefused() {
        Rejection e = assertThrows(Rejection.class, () -> MediaUploadPolicy.check("video", "video/x-msvideo"));

        assertEquals("Videos must be MP4 or MOV.", e.getMessage());
    }

    @Test
    @DisplayName("a photo that is not a JPEG is refused")
    void nonJpegPhotoIsRefused() {
        Rejection e = assertThrows(Rejection.class, () -> MediaUploadPolicy.check("photo", "image/png"));

        assertEquals("Photos must be JPEG.", e.getMessage());
    }

    @Test
    @DisplayName("a video type cannot be used to sign a photo, or the reverse")
    void typesDoNotCross() {
        assertThrows(Rejection.class, () -> MediaUploadPolicy.check("photo", "video/mp4"));
        assertThrows(Rejection.class, () -> MediaUploadPolicy.check("video", "image/jpeg"));
    }

    @Test
    @DisplayName("an unknown or missing type is refused")
    void unknownTypeIsRefused() {
        for (String type : new String[] {null, "", "audio", "VIDEO"}) {
            Rejection e = assertThrows(Rejection.class, () -> MediaUploadPolicy.check(type, null));

            assertEquals("type must be \"photo\" or \"video\"", e.getMessage());
        }
    }
}
