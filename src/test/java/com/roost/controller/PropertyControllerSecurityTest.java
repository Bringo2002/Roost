package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.MediaHash;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.MediaHashRepository;
import com.roost.service.AdminListingService;
import com.roost.service.PropertyRiskService;
import com.roost.service.PropertyService;
import com.roost.service.R2StorageService;
import com.roost.service.RateLimiterService;
import com.roost.service.RentEstimateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Security tests for PropertyController endpoints:
 * <ul>
 *   <li>confirm-upload R2 URL prefix validation (M4)</li>
 *   <li>addProperty trust-badge sanitization completeness (H2 supplement)</li>
 * </ul>
 */
class PropertyControllerSecurityTest {

    private PropertyService propertyService;
    private R2StorageService r2StorageService;
    private MediaHashRepository mediaHashRepository;
    private MockMvc mockMvc;
    private User landlord;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        r2StorageService = mock(R2StorageService.class);
        mediaHashRepository = mock(MediaHashRepository.class);

        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), mock(AdminListingService.class), PropertyControllerTestSupport.authorization());

        // Field-injected dependencies — set via reflection.
        ReflectionTestUtils.setField(controller, "r2StorageService", r2StorageService);
        ReflectionTestUtils.setField(controller, "mediaHashRepository", mediaHashRepository);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        landlord = new User();
        landlord.setId(1L);
        landlord.setName("Landlord Lee");
        landlord.setRole(Role.LANDLORD);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(landlord, null, landlord.getAuthorities()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ── M4: confirm-upload R2 URL prefix ────────────────────────────────────

    @Test
    @DisplayName("confirm-upload rejects a publicUrl that does not match the R2 base URL")
    void confirmUpload_rejectsExternalUrl() throws Exception {
        when(r2StorageService.getPublicBaseUrl()).thenReturn("https://media.roost.co.ke");
        when(mediaHashRepository.findByContentHash(any())).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/properties/confirm-upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contentHash\":\"abc123\","
                                + "\"publicUrl\":\"https://evil.example.com/malware.jpg\","
                                + "\"key\":\"photos/123.jpg\","
                                + "\"contentType\":\"image/jpeg\","
                                + "\"sizeBytes\":\"1024\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("publicUrl must point to the configured R2 bucket."));

        verify(mediaHashRepository, never()).save(any());
    }

    private static final String BASE = "https://media.roost.co.ke";
    private static final String KEY = "properties/123.jpg";
    private static final byte[] PHOTO = "photo-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String confirmBody(String hash, String url, String key, String contentType) {
        return "{\"contentHash\":\"" + hash + "\","
                + "\"publicUrl\":\"" + url + "\","
                + "\"key\":\"" + key + "\","
                + "\"contentType\":\"" + contentType + "\","
                + "\"sizeBytes\":\"" + PHOTO.length + "\"}";
    }

    private void bucketHasPhoto() {
        when(r2StorageService.getPublicBaseUrl()).thenReturn(BASE);
        when(mediaHashRepository.findByContentHash(any())).thenReturn(Optional.empty());
        when(r2StorageService.exists(KEY)).thenReturn(true);
        when(r2StorageService.download(KEY)).thenReturn(PHOTO);
    }

    @Test
    @DisplayName("confirm-upload records a real photo whose key, URL and hash all agree")
    void confirmUpload_acceptsVerifiedPhoto() throws Exception {
        bucketHasPhoto();

        mockMvc.perform(post("/api/properties/confirm-upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody(sha256(PHOTO), BASE + "/" + KEY, KEY, "image/jpeg")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recorded").value(true));

        verify(mediaHashRepository).save(any(MediaHash.class));
    }

    @Test
    @DisplayName("confirm-upload rejects a hash that is not the hash of the uploaded file")
    void confirmUpload_rejectsWrongHash() throws Exception {
        bucketHasPhoto();

        mockMvc.perform(post("/api/properties/confirm-upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody("abc123", BASE + "/" + KEY, KEY, "image/jpeg")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("contentHash does not match the uploaded file."));

        verify(mediaHashRepository, never()).save(any());
    }

    @Test
    @DisplayName("confirm-upload rejects a publicUrl that is not the object the key names")
    void confirmUpload_rejectsUrlThatDoesNotMatchKey() throws Exception {
        bucketHasPhoto();

        mockMvc.perform(post("/api/properties/confirm-upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody(sha256(PHOTO), BASE + "/properties/someone-elses.jpg", KEY, "image/jpeg")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("publicUrl does not match key."));

        verify(mediaHashRepository, never()).save(any());
    }

    @Test
    @DisplayName("confirm-upload rejects a key with no uploaded object behind it")
    void confirmUpload_rejectsMissingObject() throws Exception {
        bucketHasPhoto();
        when(r2StorageService.exists(KEY)).thenReturn(false);

        mockMvc.perform(post("/api/properties/confirm-upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody(sha256(PHOTO), BASE + "/" + KEY, KEY, "image/jpeg")))
                .andExpect(status().isBadRequest());

        verify(mediaHashRepository, never()).save(any());
    }

    @Test
    @DisplayName("confirm-upload does not add videos to the dedup index")
    void confirmUpload_doesNotRecordVideos() throws Exception {
        bucketHasPhoto();
        when(r2StorageService.exists("properties/clip.mp4")).thenReturn(true);

        mockMvc.perform(post("/api/properties/confirm-upload")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmBody(sha256(PHOTO), BASE + "/properties/clip.mp4",
                                "properties/clip.mp4", "video/mp4")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recorded").value(false));

        verify(mediaHashRepository, never()).save(any());
    }

    // ── Listing media must come from our own bucket ─────────────────────────

    @Test
    @DisplayName("POST /api/properties rejects photos that are not in our bucket")
    void addProperty_rejectsForeignImageUrl() throws Exception {
        when(r2StorageService.getPublicBaseUrl()).thenReturn(BASE);

        mockMvc.perform(post("/api/properties")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Sneaky\",\"imageUrls\":[\"https://evil.example.com/x.jpg\"]}"))
                .andExpect(status().isBadRequest());

        verify(propertyService, never()).addProperty(any(Property.class));
    }

    @Test
    @DisplayName("PUT /api/properties/{id} lets old media stay but rejects newly added foreign URLs")
    void updateProperty_checksOnlyNewMediaUrls() throws Exception {
        when(r2StorageService.getPublicBaseUrl()).thenReturn(BASE);
        Property existing = new Property();
        existing.setId(5L);
        existing.setOwner(landlord);
        existing.setStatus("DRAFT");
        existing.setImageUrls(new java.util.ArrayList<>(java.util.List.of("https://old.example.com/a.jpg")));
        when(propertyService.getPropertyById(5L)).thenReturn(existing);
        when(propertyService.updateProperty(any(Long.class), any(Property.class))).thenReturn(existing);

        mockMvc.perform(put("/api/properties/5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Edit\",\"imageUrls\":[\"https://old.example.com/a.jpg\"]}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/properties/5")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Edit\",\"imageUrls\":[\"https://old.example.com/a.jpg\","
                                + "\"https://evil.example.com/b.jpg\"]}"))
                .andExpect(status().isBadRequest());

        verify(propertyService, times(1)).updateProperty(any(Long.class), any(Property.class));
    }

    // ── H2 supplement: addProperty sanitizes reportCount ─────────────────────

    @Test
    @DisplayName("POST /api/properties sanitizes reportCount to prevent inflation")
    void addProperty_sanitizesReportCount() throws Exception {
        Property created = new Property();
        created.setId(200L);
        created.setTitle("Clean Bedsitter");
        created.setStatus("DRAFT");
        created.setOwner(landlord);
        created.setReportCount(0L);
        when(propertyService.addProperty(any(Property.class))).thenReturn(created);

        // Client sends reportCount: 999 to try to inflate the count.
        mockMvc.perform(post("/api/properties")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Clean Bedsitter\","
                                + "\"status\":\"DRAFT\","
                                + "\"reportCount\":999}"))
                .andExpect(status().isOk());

        ArgumentCaptor<Property> sent = ArgumentCaptor.forClass(Property.class);
        verify(propertyService).addProperty(sent.capture());
        // reportCount must be null or 0 — never the client-supplied 999.
        assertTrue(sent.getValue().getReportCount() == null
                        || sent.getValue().getReportCount() == 0L,
                "reportCount should be sanitized: " + sent.getValue().getReportCount());
    }

    @Test
    @DisplayName("POST /api/properties sanitizes all trust badge fields")
    void addProperty_sanitizesTrustBadges() throws Exception {
        Property created = new Property();
        created.setId(200L);
        created.setTitle("Trust Test");
        created.setStatus("DRAFT");
        created.setOwner(landlord);
        when(propertyService.addProperty(any(Property.class))).thenReturn(created);

        // Client sends all trust badges as true to try to self-verify.
        mockMvc.perform(post("/api/properties")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Trust Test\","
                                + "\"status\":\"DRAFT\","
                                + "\"gpsVerified\":true,"
                                + "\"photoApproved\":true,"
                                + "\"documentVerified\":true,"
                                + "\"landlordEndorsed\":true,"
                                + "\"verified\":true,"
                                + "\"viewCount\":9999,"
                                + "\"saveCount\":9999}"))
                .andExpect(status().isOk());

        ArgumentCaptor<Property> sent = ArgumentCaptor.forClass(Property.class);
        verify(propertyService).addProperty(sent.capture());
        Property p = sent.getValue();
        assertFalse(p.isGpsVerified(), "gpsVerified should be sanitized");
        assertFalse(p.isPhotoApproved(), "photoApproved should be sanitized");
        assertNull(p.getDocumentVerified(), "documentVerified should be sanitized to null");
        assertFalse(p.isLandlordEndorsed(), "landlordEndorsed should be sanitized");
        assertFalse(p.isVerified(), "verified should be sanitized");
        assertEquals(0, p.getViewCount(), "viewCount should be sanitized");
        assertEquals(0, p.getSaveCount(), "saveCount should be sanitized");
    }

    @Test
    @DisplayName("POST /api/properties ignores the community badge, review stamp and ranking dates")
    void addProperty_sanitizesCommunityBadgeAndRankingDates() throws Exception {
        Property created = new Property();
        created.setId(201L);
        created.setStatus("DRAFT");
        created.setOwner(landlord);
        when(propertyService.addProperty(any(Property.class))).thenReturn(created);

        // A forged badge and a future listing date would pin the listing at the top of the feed.
        mockMvc.perform(post("/api/properties")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Forged\","
                                + "\"status\":\"DRAFT\","
                                + "\"communityVerified\":true,"
                                + "\"reportsReviewedAt\":\"2099-01-01T00:00:00\","
                                + "\"listedAt\":\"2099-01-01T00:00:00\","
                                + "\"lastConfirmedAt\":\"2099-01-01T00:00:00\","
                                + "\"remindedAt\":\"2099-01-01T00:00:00\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<Property> sent = ArgumentCaptor.forClass(Property.class);
        verify(propertyService).addProperty(sent.capture());
        Property p = sent.getValue();
        assertFalse(p.isCommunityVerified(), "communityVerified should be sanitized");
        assertNull(p.getReportsReviewedAt(), "reportsReviewedAt should be sanitized");
        assertNull(p.getListedAt(), "listedAt is set by the service, not the client");
        assertNull(p.getLastConfirmedAt(), "lastConfirmedAt is set by the service, not the client");
        assertNull(p.getRemindedAt(), "remindedAt should be sanitized");
    }

    @Test
    @DisplayName("POST /api/properties treats a lost insert race on the request key as a retry")
    void addProperty_duplicateKeyRaceIsRetriedOnce() throws Exception {
        Property created = new Property();
        created.setId(202L);
        created.setStatus("DRAFT");
        created.setOwner(landlord);
        when(propertyService.addProperty(any(Property.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("duplicate key"))
                .thenReturn(created);

        mockMvc.perform(post("/api/properties")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Racing\",\"status\":\"DRAFT\",\"clientRequestId\":\"key-1\"}"))
                .andExpect(status().isOk());

        verify(propertyService, times(2)).addProperty(any(Property.class));
    }
}
