package com.roost.controller;

import com.roost.dto.AdminUserPageDto;
import com.roost.dto.AdminUserRowDto;
import com.roost.exception.ApiException;
import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.IdentityStatus;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminUserSearchService;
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

import java.util.List;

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

/** The admin console's user list over HTTP: admins only, and the query reaches the service. */
class AdminUserListControllerTest {

    private AdminUserSearchService service;
    private MockMvc mockMvc;
    private User admin;

    @BeforeEach
    void setUp() {
        service = mock(AdminUserSearchService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminUserListController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
        admin = user(99L, Role.ADMIN);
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

    private static AdminUserPageDto aPage() {
        User u = user(7L, Role.LANDLORD);
        u.setName("Wanjiku Mwangi");
        u.setEmail("wanjiku@example.com");
        u.setIdentityStatus(IdentityStatus.PENDING);
        u.setPassword("must-never-be-shown");
        u.setDeviceToken("must-never-be-shown-either");
        return new AdminUserPageDto(List.of(AdminUserRowDto.from(u)), 0, 25, 1, 1);
    }

    @Test
    @DisplayName("an admin gets the rows and the page details, and never a password or device token")
    void adminListsUsers() throws Exception {
        loginAs(admin);
        when(service.search(any(), any(), any(), any())).thenReturn(aPage());

        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users[0].id").value(7))
                .andExpect(jsonPath("$.users[0].name").value("Wanjiku Mwangi"))
                .andExpect(jsonPath("$.users[0].email").value("wanjiku@example.com"))
                .andExpect(jsonPath("$.users[0].role").value("LANDLORD"))
                .andExpect(jsonPath("$.users[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.users[0].identityStatus").value("PENDING"))
                .andExpect(jsonPath("$.users[0].password").doesNotExist())
                .andExpect(jsonPath("$.users[0].deviceToken").doesNotExist())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(25));
    }

    @Test
    @DisplayName("the search text, role and paging reach the service as given")
    void passesTheQueryThrough() throws Exception {
        loginAs(admin);
        when(service.search(any(), any(), any(), any())).thenReturn(aPage());

        mockMvc.perform(get("/api/admin/users")
                        .param("q", "wanjiku").param("role", "landlord")
                        .param("page", "2").param("size", "10"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/users")).andExpect(status().isOk());

        verify(service).search(eq("wanjiku"), eq("landlord"), eq(2), eq(10));
        verify(service).search(isNull(), isNull(), isNull(), isNull());
    }

    @Test
    @DisplayName("an anonymous caller gets a 401 and a non-admin gets a 403, and the service is never asked")
    void onlyAdminsMayList() throws Exception {
        mockMvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());

        loginAs(user(3L, Role.TENANT));
        mockMvc.perform(get("/api/admin/users")).andExpect(status().isForbidden());

        loginAs(user(1L, Role.LANDLORD));
        mockMvc.perform(get("/api/admin/users")).andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("an unknown role comes back as a 400")
    void anUnknownRoleIsABadRequest() throws Exception {
        loginAs(admin);
        when(service.search(any(), any(), any(), any()))
                .thenThrow(ApiException.badRequest("Unknown role."));

        mockMvc.perform(get("/api/admin/users").param("role", "superuser"))
                .andExpect(status().isBadRequest());
    }
}
