package com.roost.controller;

import com.roost.exception.ApiException;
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
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may delete a listing, and which path an admin's deletion takes. */
class PropertyControllerDeleteTest {

    private PropertyService propertyService;
    private AdminListingService adminListingService;
    private MockMvc mockMvc;
    private User admin;
    private User owner;
    private Property listing;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        adminListingService = mock(AdminListingService.class);
        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), adminListingService, PropertyControllerTestSupport.authorization());
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        admin = user(99L, Role.ADMIN);
        owner = user(1L, Role.LANDLORD);
        listing = new Property();
        listing.setId(100L);
        listing.setOwner(owner);
        when(propertyService.getPropertyById(100L)).thenReturn(listing);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static User user(Long id, Role role) {
        User u = new User();
        u.setId(id);
        u.setRole(role);
        return u;
    }

    private static void loginAs(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    @Test
    @DisplayName("an admin's deletion goes through the audited path, with the reason")
    void adminDeletionIsAudited() throws Exception {
        loginAs(admin);

        mockMvc.perform(delete("/api/properties/100").param("reason", "scam listing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Deleted successfully"));

        verify(adminListingService).deleteListing(admin, 100L, "scam listing");
        verify(propertyService, never()).deleteProperty(anyLong());
    }

    @Test
    @DisplayName("the reason is optional for an admin")
    void adminDeletionWithoutAReason() throws Exception {
        loginAs(admin);

        mockMvc.perform(delete("/api/properties/100")).andExpect(status().isOk());

        verify(adminListingService).deleteListing(admin, 100L, null);
    }

    @Test
    @DisplayName("an owner deleting their own listing is unchanged and is not an admin action")
    void ownerDeletionIsUnchanged() throws Exception {
        loginAs(owner);

        mockMvc.perform(delete("/api/properties/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Deleted successfully"));

        verify(propertyService).deleteProperty(100L);
        verifyNoInteractions(adminListingService);
    }

    @Test
    @DisplayName("another landlord and a tenant cannot delete the listing")
    void othersAreRefused() throws Exception {
        loginAs(user(2L, Role.LANDLORD));
        mockMvc.perform(delete("/api/properties/100")).andExpect(status().isForbidden());

        loginAs(user(3L, Role.TENANT));
        mockMvc.perform(delete("/api/properties/100")).andExpect(status().isForbidden());

        verify(propertyService, never()).deleteProperty(anyLong());
        verifyNoInteractions(adminListingService);
    }

    @Test
    @DisplayName("an anonymous caller gets a 401 and nothing is deleted")
    void anonymousIsRefused() throws Exception {
        mockMvc.perform(delete("/api/properties/100")).andExpect(status().isUnauthorized());

        verify(propertyService, never()).deleteProperty(anyLong());
        verifyNoInteractions(adminListingService);
    }

    @Test
    @DisplayName("deleting an unknown listing is a 404 for an admin, and nothing is deleted")
    void unknownListingIsNotFound() throws Exception {
        when(propertyService.getPropertyById(7L)).thenThrow(ApiException.notFound("Property not found with id: 7"));
        loginAs(admin);

        mockMvc.perform(delete("/api/properties/7")).andExpect(status().isNotFound());

        verify(adminListingService, never()).deleteListing(any(), anyLong(), any());
        verify(propertyService, never()).deleteProperty(anyLong());
    }
}
