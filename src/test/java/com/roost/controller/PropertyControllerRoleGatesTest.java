package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminListingService;
import com.roost.service.PropertyRiskService;
import com.roost.service.PropertyService;
import com.roost.service.RateLimiterService;
import com.roost.service.RentEstimateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Characterisation tests: the role-only gates on listing creation, media
 * upload and the landlord's own listing list in {@link PropertyController}
 * today.
 *
 * <p>These tests record the current behaviour; they do not argue for it.
 * Creating a listing, asking for an upload URL, confirming an upload,
 * uploading a photo or a video, and reading "my listings" all require the
 * {@code LANDLORD} role and nothing else: no resource is involved, so
 * ownership does not come into it. An anonymous caller gets 401. A tenant or
 * a platform admin gets 403. A landlord gets past the gate; the tests show
 * that by sending an empty request and seeing the endpoint's own validation
 * answer instead of the gate's refusal.
 *
 * <p>The create, media upload and publish decisions are separate rules in
 * the target design, so these gates are expected to be split and replaced.
 * Until then, every case here must keep passing, or the change in behaviour
 * must be a deliberate, reviewed decision.
 */
class PropertyControllerRoleGatesTest {

    private static final String BASE = "/api/properties";
    private static final String JSON = "application/json";

    private PropertyService propertyService;
    private MockMvc mockMvc;

    private User landlord;
    private User tenant;
    private User admin;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);

        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class),
                mock(AdminListingService.class), PropertyControllerTestSupport.authorization());

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                // Pin JSON explicitly: standaloneSetup() otherwise picks up an XML
                // converter from the classpath ahead of Jackson (see the note in
                // PropertyControllerPrivacyTest).
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        landlord = user(1L, Role.LANDLORD);
        tenant = user(2L, Role.TENANT);
        admin = user(3L, Role.ADMIN);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest(name = "{0}: an anonymous caller gets 401")
    @ValueSource(strings = {"create", "presign-upload", "confirm-upload", "upload-photo", "upload-video", "my-listings"})
    @DisplayName("role-gated endpoints refuse an anonymous caller with 401")
    void anonymousCallerGets401(String endpoint) throws Exception {
        perform(endpoint)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        verifyNoInteractions(propertyService);
    }

    @ParameterizedTest(name = "{0}: a tenant gets 403")
    @ValueSource(strings = {"create", "presign-upload", "confirm-upload", "upload-photo", "upload-video", "my-listings"})
    @DisplayName("role-gated endpoints refuse a tenant with 403")
    void tenantGets403(String endpoint) throws Exception {
        authenticateAs(tenant);

        perform(endpoint)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").isNotEmpty());

        verifyNoInteractions(propertyService);
    }

    @ParameterizedTest(name = "{0}: a platform admin gets 403")
    @ValueSource(strings = {"create", "presign-upload", "confirm-upload", "upload-photo", "upload-video", "my-listings"})
    @DisplayName("role-gated endpoints refuse a platform admin with 403")
    void adminGets403(String endpoint) throws Exception {
        authenticateAs(admin);

        perform(endpoint)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").isNotEmpty());

        verifyNoInteractions(propertyService);
    }

    @ParameterizedTest(name = "{0}: a landlord gets past the gate and is stopped only by an empty request")
    @ValueSource(strings = {"presign-upload", "confirm-upload", "upload-photo", "upload-video"})
    @DisplayName("upload endpoints let a landlord through to their own request validation")
    void landlordPassesTheGateOnUploadEndpoints(String endpoint) throws Exception {
        authenticateAs(landlord);

        // An empty body is answered by the endpoint's own 400, not by the gate's 403.
        perform(endpoint)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());
    }

    @Test
    @DisplayName("my-listings lets a landlord through and returns their listings")
    void landlordSeesTheirOwnListings() throws Exception {
        authenticateAs(landlord);
        when(propertyService.getPropertiesByOwner(landlord)).thenReturn(List.of());

        perform("my-listings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static User user(long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    private void authenticateAs(User caller) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
    }

    private ResultActions perform(String endpoint) throws Exception {
        return switch (endpoint) {
            case "create" -> mockMvc.perform(post(BASE)
                    .contentType(JSON)
                    .content("{\"title\":\"Sunny Bedsitter\"}"));
            case "presign-upload" -> mockMvc.perform(post(BASE + "/presign-upload")
                    .contentType(JSON)
                    .content("{}"));
            case "confirm-upload" -> mockMvc.perform(post(BASE + "/confirm-upload")
                    .contentType(JSON)
                    .content("{}"));
            case "upload-photo" -> mockMvc.perform(post(BASE + "/upload-photo")
                    .contentType(JSON)
                    .content("{}"));
            case "upload-video" -> mockMvc.perform(post(BASE + "/upload-video")
                    .contentType(JSON)
                    .content("{}"));
            case "my-listings" -> mockMvc.perform(get(BASE + "/my-listings"));
            default -> throw new IllegalArgumentException("Unknown endpoint: " + endpoint);
        };
    }
}
