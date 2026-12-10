package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.User;
import com.roost.service.AdminListingService;
import com.roost.service.PropertyRiskService;
import com.roost.service.PropertyService;
import com.roost.service.RateLimiterService;
import com.roost.service.RentEstimateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Pageable;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The {@code sort} parameter on GET /api/properties: "for_you" switches to the signed-in user's feed. */
class PropertyControllerForYouTest {

    private PropertyService propertyService;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        when(propertyService.getForYouProperties(any(), any(), any(), any(Pageable.class))).thenReturn(List.of());
        when(propertyService.getAllProperties(any(), any(), any(Pageable.class))).thenReturn(List.of());
    }

    private MockMvc mockMvcFor(User principal) {
        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), mock(AdminListingService.class));
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.hasParameterAnnotation(AuthenticationPrincipal.class);
                    }

                    @Override
                    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                        return principal;
                    }
                })
                // Same pinning as the other standalone controller tests: avoid the XML converter.
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    private static User user(long id) {
        User u = new User();
        u.setId(id);
        return u;
    }

    @Test
    @DisplayName("sort=for_you asks for the signed-in user's feed with the position and page given")
    void forYouUsesTheSignedInUser() throws Exception {
        mockMvcFor(user(7)).perform(get("/api/properties")
                        .param("sort", "for_you").param("lat", "-1.28").param("lng", "36.82")
                        .param("page", "2").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(propertyService).getForYouProperties(eq(7L), eq(-1.28), eq(36.82), pageable.capture());
        assertEquals(2, pageable.getValue().getPageNumber());
        assertEquals(10, pageable.getValue().getPageSize());
        verify(propertyService, never()).getAllProperties(any(), any(), any(Pageable.class));
    }

    @Test
    @DisplayName("sort is case-insensitive and ignores surrounding spaces")
    void sortIsCaseInsensitive() throws Exception {
        mockMvcFor(user(7)).perform(get("/api/properties").param("sort", " For_You "))
                .andExpect(status().isOk());

        verify(propertyService).getForYouProperties(eq(7L), isNull(), isNull(), any(Pageable.class));
    }

    @Test
    @DisplayName("without a signed-in user the service is asked with no user id, so it serves the plain feed")
    void anonymousPassesNoUserId() throws Exception {
        mockMvcFor(null).perform(get("/api/properties").param("sort", "for_you"))
                .andExpect(status().isOk());

        verify(propertyService).getForYouProperties(isNull(), isNull(), isNull(), any(Pageable.class));
    }

    @Test
    @DisplayName("an unknown sort is rejected, not silently ignored")
    void unknownSortIsRejected() throws Exception {
        mockMvcFor(user(7)).perform(get("/api/properties").param("sort", "popular"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(propertyService);
    }

    @Test
    @DisplayName("no sort keeps the existing feed")
    void noSortKeepsExistingFeed() throws Exception {
        mockMvcFor(user(7)).perform(get("/api/properties").param("lat", "-1.28").param("lng", "36.82"))
                .andExpect(status().isOk());

        verify(propertyService).getAllProperties(eq(-1.28), eq(36.82), any(Pageable.class));
        verify(propertyService, never()).getForYouProperties(any(), any(), any(), any(Pageable.class));
    }
}
