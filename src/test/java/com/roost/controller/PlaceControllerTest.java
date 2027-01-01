package com.roost.controller;

import com.roost.dto.PlaceSearchResult;
import com.roost.exception.ApiException;
import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.User;
import com.roost.service.PlaceSearchService;
import com.roost.service.RateLimiterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PlaceControllerTest {

    private PlaceSearchService placeSearchService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        placeSearchService = mock(PlaceSearchService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new PlaceController(placeSearchService, new RateLimiterService()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(principalResolver(userWithId(7L)))
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    private static User userWithId(long id) {
        User user = new User();
        user.setId(id);
        return user;
    }

    private static HandlerMethodArgumentResolver principalResolver(User principal) {
        return new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.hasParameterAnnotation(AuthenticationPrincipal.class);
            }

            @Override
            public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                          NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                return principal;
            }
        };
    }

    @Test
    @DisplayName("returns the places as name, latitude and longitude")
    void returnsPlaces() throws Exception {
        when(placeSearchService.search("London", null)).thenReturn(List.of(
                new PlaceSearchResult("London, England, United Kingdom", 51.5072, -0.1276)));

        mockMvc.perform(get("/api/places/search").param("q", "London"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("London, England, United Kingdom"))
                .andExpect(jsonPath("$[0].latitude").value(51.5072))
                .andExpect(jsonPath("$[0].longitude").value(-0.1276));
    }

    @Test
    @DisplayName("passes the optional country on to the service")
    void passesTheCountry() throws Exception {
        when(placeSearchService.search(any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/places/search").param("q", "Westlands").param("country", "KE"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/places/search").param("q", "Westlands"))
                .andExpect(status().isOk());

        verify(placeSearchService).search("Westlands", "KE");
        verify(placeSearchService).search(eq("Westlands"), isNull());
    }

    @Test
    @DisplayName("a missing q reaches the service, which answers with its own 400")
    void missingQueryIsLeftToTheService() throws Exception {
        when(placeSearchService.search(isNull(), any())).thenThrow(
                ApiException.badRequest("q must be 2 to 100 characters"));

        mockMvc.perform(get("/api/places/search"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("q must be 2 to 100 characters"));
    }

    @Test
    @DisplayName("the 31st search within ten minutes from one user is a 429, and does not reach the service")
    void searchesAreLimitedPerUser() throws Exception {
        when(placeSearchService.search(any(), any())).thenReturn(List.of());

        for (int i = 0; i < PlaceController.MAX_SEARCHES; i++) {
            mockMvc.perform(get("/api/places/search").param("q", "Nairobi")).andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/places/search").param("q", "Nairobi"))
                .andExpect(status().isTooManyRequests());

        verify(placeSearchService, times(PlaceController.MAX_SEARCHES)).search(any(), any());
    }

    @Test
    @DisplayName("one user's searches do not use up another user's allowance")
    void limitIsPerUser() throws Exception {
        when(placeSearchService.search(any(), any())).thenReturn(List.of());
        RateLimiterService shared = new RateLimiterService();
        MockMvc first = mvcFor(shared, userWithId(1L));
        MockMvc second = mvcFor(shared, userWithId(2L));

        for (int i = 0; i < PlaceController.MAX_SEARCHES; i++) {
            first.perform(get("/api/places/search").param("q", "Nairobi")).andExpect(status().isOk());
        }
        first.perform(get("/api/places/search").param("q", "Nairobi")).andExpect(status().isTooManyRequests());

        second.perform(get("/api/places/search").param("q", "Nairobi")).andExpect(status().isOk());
    }

    private MockMvc mvcFor(RateLimiterService limiter, User principal) {
        return MockMvcBuilders.standaloneSetup(new PlaceController(placeSearchService, limiter))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(principalResolver(principal))
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }
}
