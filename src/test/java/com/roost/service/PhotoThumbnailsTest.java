package com.roost.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PhotoThumbnailsTest {

    private static final String BASE = "https://photos.example.com";

    @Test
    @DisplayName("the thumbnail sits next to the original with the width in its name")
    void thumbnailKeyIsDerivedFromTheOriginal() {
        assertEquals("properties/abc-123_w640.jpg", PhotoThumbnails.thumbnailKey("properties/abc-123.jpg"));
    }

    @Test
    @DisplayName("a .jpeg original keeps its extension")
    void jpegExtensionIsKept() {
        assertEquals("properties/abc_w640.jpeg", PhotoThumbnails.thumbnailKey("properties/abc.jpeg"));
        assertEquals("properties/abc_w640.JPG", PhotoThumbnails.thumbnailKey("properties/abc.JPG"));
    }

    @Test
    @DisplayName("a thumbnail never gets a thumbnail of its own")
    void thumbnailsAreNotThumbnailedAgain() {
        assertNull(PhotoThumbnails.thumbnailKey("properties/abc_w640.jpg"));
    }

    @Test
    @DisplayName("videos, other folders and keys without an extension have no thumbnail")
    void onlyPropertyJpegsHaveThumbnails() {
        assertNull(PhotoThumbnails.thumbnailKey("properties/tour.mp4"));
        assertNull(PhotoThumbnails.thumbnailKey("properties/tour.mov"));
        assertNull(PhotoThumbnails.thumbnailKey("attachments/abc.jpg"));
        assertNull(PhotoThumbnails.thumbnailKey("properties/abc"));
        assertNull(PhotoThumbnails.thumbnailKey("properties/.jpg"));
        assertNull(PhotoThumbnails.thumbnailKey(null));
    }

    @Test
    @DisplayName("a dot in a folder name is not mistaken for the extension")
    void dotsInFoldersAreIgnored() {
        assertNull(PhotoThumbnails.thumbnailKey("properties/v1.2/abc"));
    }

    @Test
    @DisplayName("the key of a photo is read off its public URL")
    void keyIsReadFromThePublicUrl() {
        assertEquals("properties/abc.jpg", PhotoThumbnails.keyFromUrl(BASE, BASE + "/properties/abc.jpg"));
        assertEquals("properties/abc.jpg", PhotoThumbnails.keyFromUrl(BASE + "/", BASE + "/properties/abc.jpg"));
    }

    @Test
    @DisplayName("an address on another host is never turned into a key to fetch")
    void foreignUrlsAreRefused() {
        assertNull(PhotoThumbnails.keyFromUrl(BASE, "https://evil.example.net/properties/abc.jpg"));
        assertNull(PhotoThumbnails.keyFromUrl(BASE, "https://photos.example.com.evil.net/properties/abc.jpg"));
        assertNull(PhotoThumbnails.keyFromUrl(BASE, "http://photos.example.com/properties/abc.jpg"));
    }

    @Test
    @DisplayName("keys outside properties/, with path tricks or with a query string are refused")
    void unsafeKeysAreRefused() {
        assertNull(PhotoThumbnails.keyFromUrl(BASE, BASE + "/attachments/abc.jpg"));
        assertNull(PhotoThumbnails.keyFromUrl(BASE, BASE + "/properties/../attachments/abc.jpg"));
        assertNull(PhotoThumbnails.keyFromUrl(BASE, BASE + "/properties/abc.jpg?x=1"));
    }

    @Test
    @DisplayName("without a configured public address or a URL there is no key")
    void missingInputsGiveNoKey() {
        assertNull(PhotoThumbnails.keyFromUrl(null, BASE + "/properties/abc.jpg"));
        assertNull(PhotoThumbnails.keyFromUrl("", BASE + "/properties/abc.jpg"));
        assertNull(PhotoThumbnails.keyFromUrl(BASE, null));
    }
}
