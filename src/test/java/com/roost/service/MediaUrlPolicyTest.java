package com.roost.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaUrlPolicyTest {

    private static final String BASE = "https://media.roost.co.ke";

    @Test
    @DisplayName("accepts an upload key under properties/")
    void acceptsOwnUpload() {
        assertTrue(MediaUrlPolicy.isOwnMedia(BASE + "/properties/3f2a.jpg", BASE));
        assertEquals("properties/3f2a.jpg", MediaUrlPolicy.keyOf(BASE + "/properties/3f2a.jpg", BASE));
        assertTrue(MediaUrlPolicy.isOwnMedia(BASE + "/properties/3f2a.jpg", BASE + "/"));
    }

    @Test
    @DisplayName("rejects look-alike hosts, other folders, traversal and query strings")
    void rejectsEverythingElse() {
        assertFalse(MediaUrlPolicy.isOwnMedia("https://media.roost.co.ke.evil.com/properties/a.jpg", BASE));
        assertFalse(MediaUrlPolicy.isOwnMedia(BASE + "/attachments/a.bin", BASE));
        assertFalse(MediaUrlPolicy.isOwnMedia(BASE + "/properties/../attachments/a.bin", BASE));
        assertFalse(MediaUrlPolicy.isOwnMedia(BASE + "/properties/a.jpg?x=1", BASE));
        assertFalse(MediaUrlPolicy.isOwnMedia("http://media.roost.co.ke/properties/a.jpg", BASE));
        assertNull(MediaUrlPolicy.keyOf(null, BASE));
    }

    @Test
    @DisplayName("foreignUrls ignores already-accepted URLs and does nothing without a configured base")
    void foreignUrlsRules() {
        List<String> candidates = List.of("https://old.example.com/a.jpg", "https://evil.example.com/b.jpg",
                BASE + "/properties/ok.jpg");

        assertEquals(List.of("https://evil.example.com/b.jpg"),
                MediaUrlPolicy.foreignUrls(BASE, candidates, List.of("https://old.example.com/a.jpg")));
        assertTrue(MediaUrlPolicy.foreignUrls(null, candidates, List.of()).isEmpty());
        assertTrue(MediaUrlPolicy.foreignUrls("", candidates, List.of()).isEmpty());
    }

    @Test
    @DisplayName("a private document reference is private-doc: plus a positive whole number, nothing else")
    void privateDocumentReferences() {
        assertEquals(41L, MediaUrlPolicy.privateDocumentId("private-doc:41"));
        assertEquals("private-doc:41", MediaUrlPolicy.privateDocumentRef(41L));
        assertNull(MediaUrlPolicy.privateDocumentId("private-doc:0"));
        assertNull(MediaUrlPolicy.privateDocumentId("private-doc:-3"));
        assertNull(MediaUrlPolicy.privateDocumentId("private-doc:007"));
        assertNull(MediaUrlPolicy.privateDocumentId("private-doc:4 1"));
        assertNull(MediaUrlPolicy.privateDocumentId("private-doc:41/../x"));
        assertNull(MediaUrlPolicy.privateDocumentId("private-doc:99999999999999999999"));
        assertNull(MediaUrlPolicy.privateDocumentId(" private-doc:41"));
        assertNull(MediaUrlPolicy.privateDocumentId("https://res.cloudinary.com/x/a.jpg"));
        assertNull(MediaUrlPolicy.privateDocumentId(null));
    }
}
