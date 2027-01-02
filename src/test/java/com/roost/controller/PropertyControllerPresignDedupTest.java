package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.MediaHash;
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
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The upload index hands a photo that was uploaded before straight back instead of
 * uploading it again. An entry that points outside our bucket, or at a file that no
 * longer exists, must never be handed back: the listing would then be refused, or
 * would show a broken photo.
 */
class PropertyControllerPresignDedupTest {

    private static final String BASE = "https://media.roost.co.ke";
    private static final String HASH = "a".repeat(64);
    private static final String REQUEST =
            "{\"type\": \"photo\", \"sizeBytes\": \"250000\", \"contentType\": \"image/jpeg\", \"contentHash\": \"" + HASH + "\"}";

    private R2StorageService storage;
    private MediaHashRepository hashes;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        storage = mock(R2StorageService.class);
        hashes = mock(MediaHashRepository.class);
        PropertyController controller = new PropertyController(
                mock(PropertyService.class), mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), mock(AdminListingService.class), PropertyControllerTestSupport.authorization());
        ReflectionTestUtils.setField(controller, "r2StorageService", storage);
        ReflectionTestUtils.setField(controller, "mediaHashRepository", hashes);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        User landlord = new User();
        landlord.setId(1L);
        landlord.setRole(Role.LANDLORD);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(landlord, null, landlord.getAuthorities()));

        when(storage.getPublicBaseUrl()).thenReturn(BASE);
        when(storage.generatePresignedPut(anyString(), anyString(), anyString(), anyInt(), anyLong()))
                .thenReturn(new R2StorageService.PresignedUpload(
                        "https://upload.example/put", BASE + "/properties/new.jpg", "properties/new.jpg"));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void storedHash(String url, String key) {
        when(hashes.findByContentHash(HASH))
                .thenReturn(Optional.of(new MediaHash(HASH, url, key, "image/jpeg", 250000L)));
    }

    @Test
    @DisplayName("a stored photo in our bucket that still exists is handed back, with no new upload")
    void healthyHitIsReused() throws Exception {
        storedHash(BASE + "/properties/old.jpg", "properties/old.jpg");
        when(storage.exists("properties/old.jpg")).thenReturn(true);

        mockMvc.perform(post("/api/properties/presign-upload").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.existing").value(true))
                .andExpect(jsonPath("$.publicUrl").value(BASE + "/properties/old.jpg"));

        verify(storage, never()).generatePresignedPut(anyString(), anyString(), anyString(), anyInt(), anyLong());
    }

    @Test
    @DisplayName("a stored URL outside our bucket is never handed back; a fresh upload is offered instead")
    void foreignStoredUrlIsIgnored() throws Exception {
        storedHash("https://old-bucket.example.com/properties/old.jpg", "properties/old.jpg");

        mockMvc.perform(post("/api/properties/presign-upload").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.existing").value(false))
                .andExpect(jsonPath("$.publicUrl").value(BASE + "/properties/new.jpg"));

        verify(storage, never()).exists(anyString());
    }

    @Test
    @DisplayName("a stored photo whose file is gone from the bucket is never handed back")
    void missingFileIsIgnored() throws Exception {
        storedHash(BASE + "/properties/old.jpg", "properties/old.jpg");
        when(storage.exists("properties/old.jpg")).thenReturn(false);

        mockMvc.perform(post("/api/properties/presign-upload").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.existing").value(false))
                .andExpect(jsonPath("$.uploadUrl").value("https://upload.example/put"));
    }

    @Test
    @DisplayName("with no public base URL configured (local development) a stored hit is handed back as before")
    void withoutABaseUrlTheHitStands() throws Exception {
        when(storage.getPublicBaseUrl()).thenReturn("");
        storedHash("http://localhost/uploads/old.jpg", "old.jpg");

        mockMvc.perform(post("/api/properties/presign-upload").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.existing").value(true));

        verify(storage, never()).exists(any());
    }
}
