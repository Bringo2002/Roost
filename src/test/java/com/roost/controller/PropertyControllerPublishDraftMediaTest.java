package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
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
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The one-tap publish of a draft must apply the same media rules as saving a
 * listing: a draft that refers to a photo, video or document that did not come
 * through Roost cannot go live. A listing that is already live is left alone, so
 * an older one that still holds such a link can be confirmed again.
 */
class PropertyControllerPublishDraftMediaTest {

    private static final String BASE = "https://media.roost.co.ke";

    private PropertyService propertyService;
    private MockMvc mockMvc;
    private User landlord;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        R2StorageService storage = mock(R2StorageService.class);
        when(storage.getPublicBaseUrl()).thenReturn(BASE);
        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), mock(AdminListingService.class), PropertyControllerTestSupport.authorization());
        ReflectionTestUtils.setField(controller, "r2StorageService", storage);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        landlord = new User();
        landlord.setId(1L);
        landlord.setRole(Role.LANDLORD);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(landlord, null, landlord.getAuthorities()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private Property stored(String status, List<String> photos) {
        Property property = new Property();
        property.setId(5L);
        property.setOwner(landlord);
        property.setStatus(status);
        property.setImageUrls(photos);
        when(propertyService.getPropertyById(5L)).thenReturn(property);
        when(propertyService.publishDraft(5L)).thenReturn(property);
        when(propertyService.unusableDocuments(any(User.class), any(), any())).thenReturn(List.of());
        return property;
    }

    @Test
    @DisplayName("a draft holding a photo from outside Roost is a 400 and is not published")
    void draftWithForeignPhotoIsRefused() throws Exception {
        stored("DRAFT", List.of("https://res.cloudinary.com/roost-media/image/upload/a.jpg"));

        mockMvc.perform(patch("/api/properties/5/publish"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Photos and videos must be uploaded through Roost."));

        verify(propertyService, never()).publishDraft(anyLong());
    }

    @Test
    @DisplayName("a draft holding a document the lister cannot use is a 400 and is not published")
    void draftWithUnusableDocumentIsRefused() throws Exception {
        stored("DRAFT", List.of(BASE + "/properties/a.jpg"));
        when(propertyService.unusableDocuments(any(User.class), any(), any())).thenReturn(List.of("Title_Deed.pdf"));

        mockMvc.perform(patch("/api/properties/5/publish"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "A document on this listing was not uploaded through Roost. Please upload it again."));

        verify(propertyService, never()).publishDraft(anyLong());
    }

    @Test
    @DisplayName("a draft whose media all came through Roost is published")
    void draftWithOwnMediaIsPublished() throws Exception {
        stored("DRAFT", List.of(BASE + "/properties/a.jpg"));

        mockMvc.perform(patch("/api/properties/5/publish"))
                .andExpect(status().isOk());

        verify(propertyService).publishDraft(5L);
    }

    @Test
    @DisplayName("a listing that is already live is confirmed again even if it holds an older outside link")
    void liveListingIsNotRechecked() throws Exception {
        stored("PUBLISHED", List.of("https://res.cloudinary.com/roost-media/image/upload/a.jpg"));

        mockMvc.perform(patch("/api/properties/5/publish"))
                .andExpect(status().isOk());

        verify(propertyService).publishDraft(5L);
    }
}
