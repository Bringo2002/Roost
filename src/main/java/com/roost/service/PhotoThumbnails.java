package com.roost.service;

/**
 * Where a listing photo's card-size copy lives.
 *
 * <p>The copy sits next to the original with a width suffix:
 * {@code properties/abc.jpg} has {@code properties/abc_w640.jpg}. Because the
 * name is derived from the original's, nothing needs storing in the database,
 * and the app can compute the thumbnail URL from the photo URL it already has.
 */
public final class PhotoThumbnails {

    /** Width, in pixels, of the copy shown on listing cards. */
    public static final int CARD_WIDTH = 640;

    private static final String PREFIX = "properties/";
    private static final String SUFFIX = "_w" + CARD_WIDTH;

    private PhotoThumbnails() {}

    /**
     * The key of the thumbnail for the photo stored at {@code originalKey}.
     *
     * @return the thumbnail key, or null when {@code originalKey} is not a
     *         JPEG under {@code properties/}, or is itself a thumbnail
     */
    public static String thumbnailKey(String originalKey) {
        if (originalKey == null || !originalKey.startsWith(PREFIX)) {
            return null;
        }
        int slash = originalKey.lastIndexOf('/');
        int dot = originalKey.lastIndexOf('.');
        if (dot <= slash + 1) {
            return null;
        }
        String extension = originalKey.substring(dot).toLowerCase();
        if (!extension.equals(".jpg") && !extension.equals(".jpeg")) {
            return null;
        }
        String stem = originalKey.substring(0, dot);
        if (stem.endsWith(SUFFIX)) {
            return null;
        }
        return stem + SUFFIX + originalKey.substring(dot);
    }

    /**
     * The storage key of a photo served from this bucket's public address.
     *
     * @return the key, or null when {@code url} points anywhere else (another
     *         host, or outside {@code properties/}), so the server never
     *         fetches an address it does not own
     */
    public static String keyFromUrl(String publicBaseUrl, String url) {
        if (publicBaseUrl == null || publicBaseUrl.isBlank() || url == null) {
            return null;
        }
        String base = publicBaseUrl.endsWith("/") ? publicBaseUrl : publicBaseUrl + "/";
        if (!url.startsWith(base)) {
            return null;
        }
        String key = url.substring(base.length());
        return key.startsWith(PREFIX) && !key.contains("..") && !key.contains("?") ? key : null;
    }
}
