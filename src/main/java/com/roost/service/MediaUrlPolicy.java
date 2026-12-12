package com.roost.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Decides whether a media URL a client sends belongs to this app's own public
 * bucket. Listings reference photos, videos and documents by URL, and nothing
 * else ties those URLs to an upload, so without this check a landlord could
 * point a listing at any address on the internet, or at another user's file.
 */
public final class MediaUrlPolicy {

    /** Path segments an upload key is made of: letters, digits, dot, dash, underscore. */
    private static final Pattern KEY = Pattern.compile("properties/[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*");

    private MediaUrlPolicy() {
    }

    /** The object key if {@code url} is exactly {@code publicBase + "/" + key} for an upload key, else null. */
    public static String keyOf(String url, String publicBase) {
        if (url == null || publicBase == null || publicBase.isBlank()) {
            return null;
        }
        String prefix = (publicBase.endsWith("/") ? publicBase : publicBase + "/");
        if (!url.startsWith(prefix)) {
            return null;
        }
        String key = url.substring(prefix.length());
        return KEY.matcher(key).matches() && !key.contains("..") ? key : null;
    }

    public static boolean isOwnMedia(String url, String publicBase) {
        return keyOf(url, publicBase) != null;
    }

    /**
     * The URLs in {@code candidates} that are neither in our bucket nor already
     * accepted earlier (so an old listing that predates this check can still be
     * edited without touching its existing media). Empty when no public base is
     * configured, which is how local development runs.
     */
    public static List<String> foreignUrls(String publicBase, Collection<String> candidates,
                                           Collection<String> alreadyAccepted) {
        List<String> foreign = new ArrayList<>();
        if (publicBase == null || publicBase.isBlank() || candidates == null) {
            return foreign;
        }
        for (String url : candidates) {
            if (url == null || url.isBlank()) {
                continue;
            }
            if (alreadyAccepted != null && alreadyAccepted.contains(url)) {
                continue;
            }
            if (!isOwnMedia(url, publicBase)) {
                foreign.add(url);
            }
        }
        return foreign;
    }
}
