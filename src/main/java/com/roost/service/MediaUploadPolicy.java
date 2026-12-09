package com.roost.service;

/**
 * What a direct-to-storage media upload is signed for.
 *
 * <p>A presigned URL fixes the {@code Content-Type} the bucket will accept, so
 * it has to be chosen when the URL is issued, from what the phone is actually
 * going to send. Signing a different type than the one sent makes the bucket
 * answer 403.
 */
public final class MediaUploadPolicy {

    private static final int PHOTO_TTL_MINUTES = 15;
    /** Long enough to upload a few hundred MB on a slow mobile connection. */
    private static final int VIDEO_TTL_MINUTES = 60;

    private MediaUploadPolicy() {}

    /** An accepted upload: what to sign the URL for. */
    public record UploadSpec(String contentType, String extension, int ttlMinutes) {}

    /** A request the policy turned down; the message is safe to show to the client. */
    public static final class Rejection extends RuntimeException {
        Rejection(String message) {
            super(message);
        }
    }

    /**
     * Resolves the signing parameters for an upload.
     *
     * @param type        {@code "photo"} or {@code "video"}
     * @param contentType the MIME type the client will send; optional, and
     *                    defaults to JPEG for photos and MP4 for videos, so
     *                    clients that predate the field keep working
     * @throws Rejection for an unknown type, or a content type that is not
     *                   accepted for it
     */
    public static UploadSpec check(String type, String contentType) {
        boolean unspecified = contentType == null || contentType.isBlank();
        if ("photo".equals(type)) {
            if (!unspecified && !"image/jpeg".equals(contentType)) {
                throw new Rejection("Photos must be JPEG.");
            }
            return new UploadSpec("image/jpeg", ".jpg", PHOTO_TTL_MINUTES);
        }
        if ("video".equals(type)) {
            if (unspecified || "video/mp4".equals(contentType)) {
                return new UploadSpec("video/mp4", ".mp4", VIDEO_TTL_MINUTES);
            }
            // iPhones record QuickTime (.mov) by default.
            if ("video/quicktime".equals(contentType)) {
                return new UploadSpec("video/quicktime", ".mov", VIDEO_TTL_MINUTES);
            }
            throw new Rejection("Videos must be MP4 or MOV.");
        }
        throw new Rejection("type must be \"photo\" or \"video\"");
    }
}
