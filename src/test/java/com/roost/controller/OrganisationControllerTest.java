package com.roost.controller;

import com.roost.dto.OrganisationDto;
import com.roost.dto.OrganisationPageDto;
import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.MembershipRole;
import com.roost.model.OrganisationStatus;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.OrganisationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** MockMvc tests for the organisation endpoints. */
class OrganisationControllerTest {

    private static final String URL = "/api/organisations";

    private OrganisationService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(OrganisationService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new OrganisationController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        User user = new User();
        user.setId(1L);
        user.setEmail("me@example.com");
        user.setPassword("hash");
        user.setRole(Role.TENANT);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("POST answers 201 with the new organisation")
    void createAnswersCreated() throws Exception {
        when(service.create(any(), any())).thenReturn(new OrganisationDto(7L, "Acme Ltd", "Acme", null,
                "KE", OrganisationStatus.DRAFT, null, MembershipRole.ORG_ADMIN, LocalDateTime.now()));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"legalName\":\"Acme Ltd\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.myRole").value("ORG_ADMIN"));
    }

    @Test
    @DisplayName("a missing legal name or bad country answers 400")
    void invalidRequestIsRefused() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"registeredCountry\":\"Kenya\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("GET /mine caps the page size at 50")
    void mineCapsPageSize() throws Exception {
        when(service.listMine(any(), any())).thenReturn(new OrganisationPageDto(List.of(), 0, 50, false));

        mockMvc.perform(get(URL + "/mine").param("page", "-1").param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNext").value(false));

        verify(service).listMine(any(), eq(PageRequest.of(0, 50, Sort.by(Sort.Direction.DESC, "id"))));
    }

    @Test
    @DisplayName("anonymous callers get 401")
    void anonymousIsRefused() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(get(URL + "/mine")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(URL + "/7")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"legalName\":\"Acme\"}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }
}
