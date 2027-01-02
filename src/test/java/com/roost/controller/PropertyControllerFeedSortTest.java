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
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The {@code sort} parameter on GET /api/properties. The For You feed is gone, but app
 * versions that still send {@code sort=for_you} must keep getting the plain feed, not a 400.
 */
class PropertyControllerFeedSortTest {

    private PropertyService propertyService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        when(propertyService.getAllProperties(any(), any(), any(Pageable.class))).thenReturn(List.of());
        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), mock(AdminListingService.class), PropertyControllerTestSupport.authorization());
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                // Same pinning as the other standalone controller tests: avoid the XML converter.
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    @Test
    @DisplayName("the legacy sort=for_you is served as the plain feed with the position and page given")
    void legacyForYouServesThePlainFeed() throws Exception {
        mockMvc.perform(get("/api/properties")
                        .param("sort", "for_you").param("lat", "-1.28").param("lng", "36.82")
                        .param("page", "2").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(propertyService).getAllProperties(eq(-1.28), eq(36.82), pageable.capture());
        assertEquals(2, pageable.getValue().getPageNumber());
        assertEquals(10, pageable.getValue().getPageSize());
    }

    @Test
    @DisplayName("the legacy sort is case-insensitive and ignores surrounding spaces")
    void legacySortIsCaseInsensitive() throws Exception {
        mockMvc.perform(get("/api/properties").param("sort", " For_You "))
                .andExpect(status().isOk());

        verify(propertyService).getAllProperties(any(), any(), any(Pageable.class));
    }

    @Test
    @DisplayName("an unknown sort is rejected, not silently ignored")
    void unknownSortIsRejected() throws Exception {
        mockMvc.perform(get("/api/properties").param("sort", "popular"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(propertyService);
    }

    @Test
    @DisplayName("no sort and a blank sort both keep the existing feed")
    void noSortKeepsExistingFeed() throws Exception {
        mockMvc.perform(get("/api/properties").param("lat", "-1.28").param("lng", "36.82"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/properties").param("sort", "  "))
                .andExpect(status().isOk());

        verify(propertyService).getAllProperties(eq(-1.28), eq(36.82), any(Pageable.class));
        verify(propertyService).getAllProperties(isNull(), isNull(), any(Pageable.class));
    }

    @Test
    @DisplayName("a country code limits the feed to that country, whatever its case")
    void countryLimitsTheFeed() throws Exception {
        mockMvc.perform(get("/api/properties")
                        .param("country", " ke ").param("lat", "-1.28").param("lng", "36.82"))
                .andExpect(status().isOk());

        verify(propertyService).getAllPropertiesInCountry(
                eq("KE"), eq(-1.28), eq(36.82), any(Pageable.class));
    }

    @Test
    @DisplayName("a country that is not a two-letter code is rejected")
    void badCountryIsRejected() throws Exception {
        mockMvc.perform(get("/api/properties").param("country", "Kenya"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(propertyService);
    }
}
