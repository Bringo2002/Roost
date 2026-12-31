package com.roost.controller;

import com.roost.service.OrganisationMemberService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Every member endpoint refuses an anonymous caller. */
class OrganisationMemberControllerTest {

    private final OrganisationMemberService service = mock(OrganisationMemberService.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new OrganisationMemberController(service))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .build();

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("anonymous callers get 401")
    void anonymousIsRefused() throws Exception {
        mockMvc.perform(get("/api/organisations/1/members")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/organisations/1/members/2")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/invitations/mine")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/invitations/2/accept")).andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }
}
