package com.roost.service;

/**
 * What a direct-to-storage media upload is signed for.
 *
 * <p>Presigned uploads send the bytes straight to the bucket, so this server
 * never sees them and the only place to bound them is when the URL is issued.
 * The caller declares the file's size and type, this policy checks both, and
 * the URL is then signed for exactly that size and type: the bucket refuses a
 * PUT of any other length or {@code Content-Type} with a 403.
 */
public final class MediaUploadPolicy {

    /** Photos are compressed on the phone to a few MB; this is generous headroom. */
    public static final long MAX_PHOTO_BYTES = 15L * 1024 * 1024;

    /** Matches the cap on the legacy {@code /upload-video} endpoint. */
    public static final long MAX_VIDEO_BYTES = 500L * 1024 * 1024;

    private static final int PHOTO_TTL_MINUTES = 15;
    /** Long enough to upload a few hundred MB on a slow mobile connection. */
    private static final int VIDEO_TTL_MINUTES = 60;

    private MediaUploadPolicy() {}

    /**
     * An accepted upload: what to sign the URL for.
     *
     * @param sizeBytes the exact body length the bucket will accept
     */
    public record UploadSpec(String contentType, String extension, int ttlMinutes, long sizeBytes) {}

    /**
     * A request the policy turned down. The message is safe to show to the
     * client, and {@link #status()} is the HTTP status to answer with.
     */
    public static final class Rejection extends RuntimeException {
        private final int status;

        Rejection(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    /**
     * Resolves the signing parameters for an upload.
     *
     * @param type        {@code "photo"} or {@code "video"}
     * @param sizeBytes   the file's length in bytes, as the client sent it
     * @param contentType the MIME type the client will send; optional, and
     *                    defaults to JPEG for photos and MP4 for videos
     * @throws Rejection with status 400 for a missing or malformed request, or
     *                   413 when the file is over the limit for its type
     */
    public static UploadSpec check(String type, String sizeBytes, String contentType) {
        boolean video = "video".equals(type);
        if (!video && !"photo".equals(type)) {
            throw new Rejection(400, "type must be \"photo\" or \"video\"");
        }

        long size = parseSize(sizeBytes);
        long max = video ? MAX_VIDEO_BYTES : MAX_PHOTO_BYTES;
        if (size > max) {
            throw new Rejection(413, (video ? "Video" : "Photo") + " is too large (max " + (max >> 20) + " MB).");
        }

        boolean unspecified = contentType == null || contentType.isBlank();
        if (!video) {
            if (!unspecified && !"image/jpeg".equals(contentType)) {
                throw new Rejection(400, "Photos must be JPEG.");
            }
            return new UploadSpec("image/jpeg", ".jpg", PHOTO_TTL_MINUTES, size);
        }
        if (unspecified || "video/mp4".equals(contentType)) {
            return new UploadSpec("video/mp4", ".mp4", VIDEO_TTL_MINUTES, size);
        }
        // iPhones record QuickTime (.mov) by default.
        if ("video/quicktime".equals(contentType)) {
            return new UploadSpec("video/quicktime", ".mov", VIDEO_TTL_MINUTES, size);
        }
        throw new Rejection(400, "Videos must be MP4 or MOV.");
    }

    private static long parseSize(String sizeBytes) {
        if (sizeBytes == null || sizeBytes.isBlank()) {
            throw new Rejection(400, "sizeBytes is required");
        }
        long size;
        try {
            size = Long.parseLong(sizeBytes.trim());
        } catch (NumberFormatException e) {
            throw new Rejection(400, "sizeBytes must be a whole number of bytes");
        }
        if (size <= 0) {
            throw new Rejection(400, "sizeBytes must be greater than zero");
        }
        return size;
    }
}
