package com.roost.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The size cap only holds if the bucket enforces it, which it does only for
 * headers that are part of the signature. Presigning is a local signing
 * operation, so no network calls are made.
 */
@DisplayName("R2StorageService — presigned uploads are bound to their size and type")
class R2StoragePresignLimitsTest {

    private static final String AWS_MARKER = "not-used-on-aws";

    private static List<String> signedHeaders(String url) {
        String query = URI.create(url).getRawQuery();
        for (String pair : query.split("&")) {
            if (pair.startsWith("X-Amz-SignedHeaders=")) {
                String value = URLDecoder.decode(pair.substring(pair.indexOf('=') + 1), StandardCharsets.UTF_8);
                return Arrays.asList(value.split(";"));
            }
        }
        throw new AssertionError("The URL has no X-Amz-SignedHeaders: " + url);
    }

    @Test
    @DisplayName("the content length and content type are signed, so the bucket rejects any other")
    void contentLengthAndTypeAreSigned() {
        R2StorageService service = new R2StorageService(
                AWS_MARKER, "key-id", "secret", "test-bucket", "https://pub.example.com", "eu-north-1");

        String url = service.generatePresignedPut("properties/", "video/mp4", ".mp4", 60, 123_456L).uploadUrl();

        List<String> signed = signedHeaders(url);
        assertTrue(signed.contains("content-length"), "content-length must be signed, was " + signed);
        assertTrue(signed.contains("content-type"), "content-type must be signed, was " + signed);
    }
}
