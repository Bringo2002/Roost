package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.GeminiDocVerificationService;
import com.roost.service.RateLimiterService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Characterisation tests for {@link DocumentVerificationController}, which had
 * no tests: the role check on {@code POST /api/documents/verify} and how the
 * request is handled once a caller is let through.
 *
 * <p>These tests record the current behaviour; they do not argue for it.
 * The endpoint requires the {@code LANDLORD} role and nothing else: an
 * anonymous caller gets 401, a tenant or a platform admin gets 403. The name
 * the document is compared against always comes from the signed-in account,
 * never from the request body. Each landlord may make ten attempts an hour; every
 * attempt counts, including one that turns out to be unusable, and the eleventh
 * gets 429 before anything is sent to the checker.
 *
 * <p>The target design makes document submission independent of the global
 * landlord role, so this gate is expected to change. Until then, every case
 * here must keep passing, or the change in behaviour must be a deliberate,
 * reviewed decision.
 */
class DocumentVerificationControllerTest {

    private static final String URL = "/api/documents/verify";
    private static final String JSON = "application/json";
    private static final byte[] IMAGE = "fake-image-bytes".getBytes(StandardCharsets.UTF_8);
    private static final String IMAGE_BASE64 = Base64.getEncoder().encodeToString(IMAGE);

    private static final String LANDLORD_RATE_KEY = "doc-verify:user:1";

    private GeminiDocVerificationService geminiService;
    private RateLimiterService rateLimiterService;
    private MockMvc mockMvc;

    private User landlord;
    private User tenant;
    private User admin;

    @BeforeEach
    void setUp() {
        geminiService = mock(GeminiDocVerificationService.class);
        rateLimiterService = mock(RateLimiterService.class);

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new DocumentVerificationController(geminiService, rateLimiterService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        landlord = user(1L, Role.LANDLORD);
        landlord.setName("Jane Landlord");
        tenant = user(2L, Role.TENANT);
        admin = user(3L, Role.ADMIN);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("an anonymous caller gets 401 and the document is not checked")
    void anonymousCallerGets401() throws Exception {
        verifyRequest("{\"data\":\"" + IMAGE_BASE64 + "\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        verifyNoInteractions(geminiService, rateLimiterService);
    }

    @ParameterizedTest(name = "a {0} gets 403 and the document is not checked")
    @ValueSource(strings = {"tenant", "admin"})
    @DisplayName("only the LANDLORD role may have a document checked")
    void callerWithoutLandlordRoleGets403(String caller) throws Exception {
        authenticateAs("tenant".equals(caller) ? tenant : admin);

        verifyRequest("{\"data\":\"" + IMAGE_BASE64 + "\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").isNotEmpty());

        verifyNoInteractions(geminiService, rateLimiterService);
    }

    @ParameterizedTest(name = "a landlord sending {0} gets 400 and the document is not checked")
    @ValueSource(strings = {"{}", "{\"data\":\"   \"}", "{\"data\":\"not base64!!\"}"})
    @DisplayName("a landlord is let through the gate and stopped by request validation")
    void landlordWithAnUnusableRequestGets400(String body) throws Exception {
        authenticateAs(landlord);

        verifyRequest(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());

        verifyNoInteractions(geminiService);
    }

    @Test
    @DisplayName("the name the document is compared against comes from the account, not from the request")
    void landlordNameComesFromTheAccount() throws Exception {
        authenticateAs(landlord);
        when(geminiService.verify(any(byte[].class), eq("Title deed"), eq("Jane Landlord")))
                .thenReturn(Map.of("verdict", "consistent"));

        verifyRequest("{\"data\":\"" + IMAGE_BASE64 + "\","
                + "\"declaredDocType\":\"Title deed\",\"landlordName\":\"Mallory\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("consistent"));

        ArgumentCaptor<byte[]> sent = ArgumentCaptor.forClass(byte[].class);
        verify(geminiService).verify(sent.capture(), eq("Title deed"), eq("Jane Landlord"));
        assertArrayEquals(IMAGE, sent.getValue());
    }

    @Test
    @DisplayName("a request without a declared document type is checked as Unknown")
    void declaredDocumentTypeDefaultsToUnknown() throws Exception {
        authenticateAs(landlord);
        when(geminiService.verify(any(byte[].class), eq("Unknown"), eq("Jane Landlord")))
                .thenReturn(Map.of("verdict", "unclear"));

        verifyRequest("{\"data\":\"" + IMAGE_BASE64 + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("unclear"));
    }

    @Test
    @DisplayName("every attempt by a landlord is counted against their limit, even an unusable request")
    void everyAttemptIsCounted() throws Exception {
        authenticateAs(landlord);

        verifyRequest("{}").andExpect(status().isBadRequest());

        verify(rateLimiterService).record(LANDLORD_RATE_KEY);
    }

    @Test
    @DisplayName("a landlord over ten attempts an hour gets 429 and nothing is sent to the checker")
    void landlordOverTheLimitGets429() throws Exception {
        authenticateAs(landlord);
        when(rateLimiterService.isBlocked(LANDLORD_RATE_KEY, 10, Duration.ofHours(1))).thenReturn(true);

        verifyRequest("{\"data\":\"" + IMAGE_BASE64 + "\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").isNotEmpty());

        verify(rateLimiterService, never()).record(any());
        verifyNoInteractions(geminiService);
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

    private ResultActions verifyRequest(String body) throws Exception {
        return mockMvc.perform(post(URL).contentType(JSON).content(body));
    }
}
