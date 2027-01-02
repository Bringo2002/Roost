package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.service.AdminListingService;
import com.roost.service.PropertyRiskService;
import com.roost.service.PropertyService;
import com.roost.service.RateLimiterService;
import com.roost.service.RentEstimateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * lat/lng on the endpoints that take a position: one that cannot be on Earth is a 400, not a
 * silent empty list. The service is a plain mock (it returns empty lists), so these only
 * exercise the controller's checks.
 */
class PropertyControllerPositionTest {

    /** Every endpoint that takes a position; nearby needs both coordinates, so tests give both. */
    private static final List<String> ENDPOINTS =
            List.of("/api/properties", "/api/properties/filter", "/api/properties/nearby");

    private PropertyService propertyService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), mock(AdminListingService.class), PropertyControllerTestSupport.authorization());
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    @Test
    @DisplayName("a latitude outside -90..90, or not a number, is rejected on every endpoint")
    void badLatitudeIsRejected() throws Exception {
        for (String endpoint : ENDPOINTS) {
            for (String lat : List.of("90.0001", "-91", "1000", "NaN", "Infinity", "-Infinity")) {
                mockMvc.perform(get(endpoint).param("lat", lat).param("lng", "36.82"))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error").value("lat must be a number between -90 and 90"));
            }
        }
        verifyNoInteractions(propertyService);
    }

    @Test
    @DisplayName("a longitude outside -180..180, or not a number, is rejected on every endpoint")
    void badLongitudeIsRejected() throws Exception {
        for (String endpoint : ENDPOINTS) {
            for (String lng : List.of("180.0001", "-181", "360", "NaN", "Infinity")) {
                mockMvc.perform(get(endpoint).param("lat", "-1.28").param("lng", lng))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error").value("lng must be a number between -180 and 180"));
            }
        }
        verifyNoInteractions(propertyService);
    }

    @Test
    @DisplayName("the exact edges of the valid range are accepted")
    void edgesAreAccepted() throws Exception {
        for (String endpoint : ENDPOINTS) {
            for (String[] position : new String[][] {{"90", "180"}, {"-90", "-180"}, {"0", "0"}}) {
                mockMvc.perform(get(endpoint).param("lat", position[0]).param("lng", position[1]))
                        .andExpect(status().isOk());
            }
        }
    }

    @Test
    @DisplayName("half a position is still allowed on the optional endpoints, as before")
    void halfAPositionIsStillAllowed() throws Exception {
        for (String endpoint : List.of("/api/properties", "/api/properties/filter")) {
            mockMvc.perform(get(endpoint).param("lat", "-1.28")).andExpect(status().isOk());
            mockMvc.perform(get(endpoint).param("lng", "36.82")).andExpect(status().isOk());
            mockMvc.perform(get(endpoint)).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("a bad coordinate is rejected even when only that one is sent")
    void badHalfPositionIsRejected() throws Exception {
        mockMvc.perform(get("/api/properties/filter").param("lat", "95"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/properties").param("lng", "-200"))
                .andExpect(status().isBadRequest());
    }
}
