package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.Property;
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
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A listing's documents are private files. The controller must refuse a
 * listing whose document list holds anything the lister cannot attach (a web
 * address, someone else's file), and must still let an older listing be saved
 * with the documents it already holds.
 */
class PropertyControllerDocumentRefsTest {

    private PropertyService propertyService;
    private MockMvc mockMvc;
    private User landlord;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), mock(AdminListingService.class), PropertyControllerTestSupport.authorization());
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

    private static final String BODY =
            "{\"title\": \"Sunny Bedsitter\", \"status\": \"DRAFT\", \"documentUrls\": [\"private-doc:41\"]}";

    @Test
    @DisplayName("creating a listing with a document the lister cannot attach is a 400 and saves nothing")
    void createRefusesUnusableDocuments() throws Exception {
        when(propertyService.unusableDocuments(any(User.class), any(), any())).thenReturn(List.of("private-doc:41"));

        mockMvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "A document on this listing was not uploaded through Roost. Please upload it again."));

        verify(propertyService, never()).addProperty(any(Property.class));
    }

    @Test
    @DisplayName("creating a listing is asked about the caller and the documents sent, with nothing accepted yet")
    void createChecksCallerAndDocuments() throws Exception {
        Property created = new Property();
        created.setId(200L);
        created.setOwner(landlord);
        when(propertyService.addProperty(any(Property.class))).thenReturn(created);
        when(propertyService.unusableDocuments(any(User.class), any(), any())).thenReturn(List.of());

        mockMvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());

        ArgumentCaptor<List<String>> sent = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<java.util.Collection<String>> accepted = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(propertyService).unusableDocuments(eq(landlord), sent.capture(), accepted.capture());
        assertEquals(List.of("private-doc:41"), sent.getValue());
        assertEquals(List.of(), List.copyOf(accepted.getValue()));
    }

    @Test
    @DisplayName("updating passes the documents the stored listing already holds as already accepted")
    void updateKeepsWhatTheListingAlreadyHolds() throws Exception {
        Property existing = new Property();
        existing.setId(5L);
        existing.setOwner(landlord);
        existing.setDocumentUrls(List.of("https://res.cloudinary.com/x/old.jpg"));
        when(propertyService.getPropertyById(5L)).thenReturn(existing);
        when(propertyService.unusableDocuments(any(User.class), any(), any())).thenReturn(List.of());
        when(propertyService.updateProperty(eq(5L), any(Property.class))).thenReturn(existing);

        mockMvc.perform(put("/api/properties/5").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());

        ArgumentCaptor<java.util.Collection<String>> accepted = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(propertyService).unusableDocuments(eq(landlord), any(), accepted.capture());
        assertEquals(List.of("https://res.cloudinary.com/x/old.jpg"), List.copyOf(accepted.getValue()));
    }

    @Test
    @DisplayName("updating with a document the lister cannot attach is a 400 and changes nothing")
    void updateRefusesUnusableDocuments() throws Exception {
        Property existing = new Property();
        existing.setId(5L);
        existing.setOwner(landlord);
        when(propertyService.getPropertyById(5L)).thenReturn(existing);
        when(propertyService.unusableDocuments(any(User.class), any(), any())).thenReturn(List.of("private-doc:41"));

        mockMvc.perform(put("/api/properties/5").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());

        verify(propertyService, never()).updateProperty(anyLong(), any(Property.class));
    }
}
