package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.service.AdminListingService;
import com.roost.service.PropertyRiskService;
import com.roost.service.PropertyService;
import com.roost.service.PropertySort;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The {@code sort} parameter on GET /api/properties/filter: "recommended" switches to
 * the score-ordered search, "newest", "price_asc" and "price_desc" to the explicit-order
 * search; anything else is rejected rather than silently ignored; leaving it out keeps
 * the existing behaviour.
 */
class PropertyControllerSortTest {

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
                // Same pinning as PropertyControllerPrivacyTest: standalone MockMvc would
                // otherwise pick an XML converter that the S3 SDK pulls onto the classpath.
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
        when(propertyService.filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(propertyService.filter(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(propertyService.filterOrdered(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(PropertySort.class), any(Pageable.class)))
                .thenReturn(List.of());
    }

    private void verifyRecommendedUsed() {
        verify(propertyService).filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class));
        verify(propertyService, never()).filter(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class));
    }

    @Test
    @DisplayName("sort=recommended uses the score-ordered search with the requested page, unsorted")
    void recommendedUsesScoreOrderedSearch() throws Exception {
        mockMvc.perform(get("/api/properties/filter")
                        .param("sort", "recommended").param("page", "2").param("size", "10").param("q", "sunny"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(propertyService).filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), pageable.capture());
        assertEquals(2, pageable.getValue().getPageNumber());
        assertEquals(10, pageable.getValue().getPageSize());
        // The ORDER BY lives in the query; a Sort here would be appended to it.
        assertFalse(pageable.getValue().getSort().isSorted());
    }

    @Test
    @DisplayName("sort is case-insensitive and still gets the position, which only bounds the area")
    void recommendedIsCaseInsensitiveAndPassesLocation() throws Exception {
        mockMvc.perform(get("/api/properties/filter")
                        .param("sort", " Recommended ").param("size", "10")
                        .param("lat", "-1.28").param("lng", "36.82"))
                .andExpect(status().isOk());

        verifyRecommendedUsed();
        verify(propertyService).filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                eq(-1.28), eq(36.82), any(Pageable.class));
    }

    @Test
    @DisplayName("no sort keeps the existing search")
    void noSortKeepsExistingBehaviour() throws Exception {
        mockMvc.perform(get("/api/properties/filter").param("size", "10"))
                .andExpect(status().isOk());

        verify(propertyService).filter(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class));
        verify(propertyService, never()).filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class));
    }

    @Test
    @DisplayName("a blank sort counts as absent")
    void blankSortCountsAsAbsent() throws Exception {
        mockMvc.perform(get("/api/properties/filter").param("sort", "  ").param("size", "10"))
                .andExpect(status().isOk());

        verify(propertyService, never()).filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class));
    }

    @Test
    @DisplayName("an unknown sort is a 400, not silently ignored")
    void unknownSortIs400() throws Exception {
        mockMvc.perform(get("/api/properties/filter").param("sort", "cheapest").param("size", "10"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(propertyService);
    }

    @Test
    @DisplayName("sort without size still sorts, on the default first page of 20")
    void sortWithoutSizeUsesTheDefaultPage() throws Exception {
        mockMvc.perform(get("/api/properties/filter").param("sort", "recommended"))
                .andExpect(status().isOk());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(propertyService).filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), pageable.capture());
        assertEquals(0, pageable.getValue().getPageNumber());
        assertEquals(20, pageable.getValue().getPageSize());
    }

    @Test
    @DisplayName("newest and the price orders use the explicit-order search, with the position and page")
    void explicitOrdersUseTheOrderedSearch() throws Exception {
        for (String value : List.of("newest", "price_asc", "price_desc")) {
            mockMvc.perform(get("/api/properties/filter")
                            .param("sort", value).param("page", "3").param("size", "15")
                            .param("lat", "-1.28").param("lng", "36.82"))
                    .andExpect(status().isOk());
        }

        ArgumentCaptor<PropertySort> order = ArgumentCaptor.forClass(PropertySort.class);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(propertyService, times(3)).filterOrdered(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                eq(-1.28), eq(36.82), order.capture(), pageable.capture());
        assertEquals(List.of(PropertySort.NEWEST, PropertySort.PRICE_ASC, PropertySort.PRICE_DESC),
                order.getAllValues());
        assertEquals(3, pageable.getValue().getPageNumber());
        assertEquals(15, pageable.getValue().getPageSize());
        // The Sort belongs to the service; a Sort here would be applied twice.
        assertFalse(pageable.getValue().getSort().isSorted());
        verify(propertyService, never()).filter(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class));
        verify(propertyService, never()).filterRecommended(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(Pageable.class));
    }

    @Test
    @DisplayName("explicit orders are case-insensitive and ignore surrounding spaces")
    void explicitOrdersAreCaseInsensitive() throws Exception {
        mockMvc.perform(get("/api/properties/filter").param("sort", " Price_Asc ").param("size", "10"))
                .andExpect(status().isOk());

        verify(propertyService).filterOrdered(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                eq(PropertySort.PRICE_ASC), any(Pageable.class));
    }

    @Test
    @DisplayName("the 400 for an unknown sort lists every accepted value")
    void unknownSortListsAcceptedValues() throws Exception {
        mockMvc.perform(get("/api/properties/filter").param("sort", "cheapest"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "Unknown sort 'cheapest'. Expected: recommended, newest, price_asc, price_desc"));
    }
}
