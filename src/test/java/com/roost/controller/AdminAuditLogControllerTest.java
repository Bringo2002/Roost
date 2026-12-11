package com.roost.controller;

import com.roost.dto.AdminAuditLogEntryDto;
import com.roost.dto.AdminAuditLogPageDto;
import com.roost.exception.ApiException;
import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.AdminAuditLog;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminAuditLogService;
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

/** Reading the audit log over HTTP: admins only, and the filters reach the service. */
class AdminAuditLogControllerTest {

    private AdminAuditLogService service;
    private MockMvc mockMvc;
    private User admin;

    @BeforeEach
    void setUp() {
        service = mock(AdminAuditLogService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminAuditLogController(service))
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

    private static AdminAuditLogPageDto aPage() {
        AdminAuditLog entry = AdminAuditLog.builder(99L, "admin@example.com", "USER_DISABLED", "USER")
                .targetId(42L).reason("spam")
                .beforeState("{\"enabled\":true}").afterState("{\"enabled\":false}").build();
        return new AdminAuditLogPageDto(List.of(AdminAuditLogEntryDto.from(entry)), 0, 25, 1, 1);
    }

    @Test
    @DisplayName("an admin gets the entries and the page details")
    void adminReadsTheLog() throws Exception {
        loginAs(admin);
        when(service.list(any(), any(), any(), any(), any(), any())).thenReturn(aPage());

        mockMvc.perform(get("/api/admin/audit-log"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].action").value("USER_DISABLED"))
                .andExpect(jsonPath("$.entries[0].actorEmail").value("admin@example.com"))
                .andExpect(jsonPath("$.entries[0].targetId").value(42))
                .andExpect(jsonPath("$.entries[0].before.enabled").value(true))
                .andExpect(jsonPath("$.entries[0].after.enabled").value(false))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(25));
    }

    @Test
    @DisplayName("the filters and paging reach the service as given")
    void passesTheQueryThrough() throws Exception {
        loginAs(admin);
        when(service.list(any(), any(), any(), any(), any(), any())).thenReturn(aPage());

        mockMvc.perform(get("/api/admin/audit-log")
                        .param("targetType", "USER").param("targetId", "42")
                        .param("page", "2").param("size", "10"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/audit-log").param("actorId", "99"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/audit-log").param("action", "USER_DISABLED"))
                .andExpect(status().isOk());

        verify(service).list(isNull(), eq("USER"), eq(42L), isNull(), eq(2), eq(10));
        verify(service).list(eq(99L), isNull(), isNull(), isNull(), isNull(), isNull());
        verify(service).list(isNull(), isNull(), isNull(), eq("USER_DISABLED"), isNull(), isNull());
    }

    @Test
    @DisplayName("an anonymous caller gets a 401 and a non-admin gets a 403, and the service is never asked")
    void onlyAdminsMayRead() throws Exception {
        mockMvc.perform(get("/api/admin/audit-log")).andExpect(status().isUnauthorized());

        loginAs(user(3L, Role.TENANT));
        mockMvc.perform(get("/api/admin/audit-log")).andExpect(status().isForbidden());

        loginAs(user(1L, Role.LANDLORD));
        mockMvc.perform(get("/api/admin/audit-log")).andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("a refused filter combination comes back as a 400")
    void badFiltersAreABadRequest() throws Exception {
        loginAs(admin);
        when(service.list(any(), any(), any(), any(), any(), any()))
                .thenThrow(ApiException.badRequest("Use one filter at a time."));

        mockMvc.perform(get("/api/admin/audit-log").param("actorId", "99").param("action", "USER_DISABLED"))
                .andExpect(status().isBadRequest());
    }
}
