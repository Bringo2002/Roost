package com.roost.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import com.roost.service.AdminAuditService;
import com.roost.service.AdminListingService;
import com.roost.service.AdminUserService;
import com.roost.service.PropertyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Standalone MockMvc tests for the user disable/lock admin endpoints added in M2.
 * Uses the same standaloneSetup + SecurityContextHolder pattern as the rest of
 * the controller test suite (no spring-security-test on the classpath).
 */
class AdminControllerUserStateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private UserRepository userRepository;
    private MockMvc mockMvc;

    private User adminUser;
    private User tenantUser;
    private User targetUser;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        PropertyService propertyService = mock(PropertyService.class);

        AdminController controller = new AdminController(propertyService, new AdminUserService(userRepository, mock(AdminAuditService.class)), mock(AdminListingService.class), mock(com.roost.service.FirebasePushService.class));

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        adminUser = new User();
        adminUser.setId(99L);
        adminUser.setRole(Role.ADMIN);

        tenantUser = new User();
        tenantUser.setId(10L);
        tenantUser.setRole(Role.TENANT);

        targetUser = new User();
        targetUser.setId(42L);
        targetUser.setRole(Role.TENANT);
        targetUser.setEnabled(true);
        targetUser.setAccountNonLocked(true);

        when(userRepository.findById(42L)).thenReturn(Optional.of(targetUser));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    // ── disable endpoint ──────────────────────────────────────────────────────

    @Test
    @DisplayName("PATCH /api/admin/users/{id}/enabled with false disables the user")
    void disableUser() throws Exception {
        loginAs(adminUser);

        mockMvc.perform(patch("/api/admin/users/42/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("enabled", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        verify(userRepository).save(any(User.class));
    }

    @Test
    @DisplayName("PATCH /api/admin/users/{id}/enabled with true re-enables the user")
    void enableUser() throws Exception {
        loginAs(adminUser);
        targetUser.setEnabled(false);

        mockMvc.perform(patch("/api/admin/users/42/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("enabled", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    @DisplayName("non-admin tenant gets 403 when trying to disable a user")
    void nonAdminCannotDisable() throws Exception {
        loginAs(tenantUser);

        mockMvc.perform(patch("/api/admin/users/42/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("enabled", false))))
                .andExpect(status().isForbidden());

        verify(userRepository, never()).save(any());
    }

    // ── lock endpoint ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("PATCH /api/admin/users/{id}/locked with true locks the user")
    void lockUser() throws Exception {
        loginAs(adminUser);

        mockMvc.perform(patch("/api/admin/users/42/locked")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("locked", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(true));

        verify(userRepository).save(any(User.class));
    }

    @Test
    @DisplayName("PATCH /api/admin/users/{id}/locked with false unlocks the user")
    void unlockUser() throws Exception {
        loginAs(adminUser);
        targetUser.setAccountNonLocked(false);

        mockMvc.perform(patch("/api/admin/users/42/locked")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("locked", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(false));
    }

    @Test
    @DisplayName("missing 'enabled' field returns 400")
    void missingEnabledFieldIs400() throws Exception {
        loginAs(adminUser);

        mockMvc.perform(patch("/api/admin/users/42/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    // ── safety rules ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("an admin disabling their own account is a 403 and nothing is saved")
    void cannotDisableYourself() throws Exception {
        loginAs(adminUser);
        when(userRepository.findById(99L)).thenReturn(Optional.of(adminUser));

        mockMvc.perform(patch("/api/admin/users/99/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("enabled", false))))
                .andExpect(status().isForbidden());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    @DisplayName("locking the only active admin is a 409 and nothing is saved")
    void cannotLockTheLastAdmin() throws Exception {
        loginAs(adminUser);
        User onlyAdmin = new User();
        onlyAdmin.setId(50L);
        onlyAdmin.setRole(Role.ADMIN);
        when(userRepository.findById(50L)).thenReturn(Optional.of(onlyAdmin));
        when(userRepository.countActiveAdminsExcept(50L)).thenReturn(0L);

        mockMvc.perform(patch("/api/admin/users/50/locked")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("locked", true))))
                .andExpect(status().isConflict());

        verify(userRepository, never()).save(any(User.class));
    }

    // ── changing a role ───────────────────────────────────────────────────────

    private User tenant42() {
        User t = new User();
        t.setId(42L);
        t.setRole(Role.TENANT);
        when(userRepository.findById(42L)).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    @DisplayName("an admin can change a user's role, and the response says which")
    void adminChangesARole() throws Exception {
        loginAs(adminUser);
        User t = tenant42();

        mockMvc.perform(patch("/api/admin/users/42/role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("role", "landlord", "reason", "verified landlord"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.role").value("LANDLORD"));

        verify(userRepository).save(any(User.class));
        org.junit.jupiter.api.Assertions.assertEquals(Role.LANDLORD, t.getRole());
    }

    @Test
    @DisplayName("a request with no role is a 400 and nothing is saved")
    void roleIsRequired() throws Exception {
        loginAs(adminUser);
        tenant42();

        mockMvc.perform(patch("/api/admin/users/42/role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("reason", "because"))))
                .andExpect(status().isBadRequest());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    @DisplayName("an admin changing their own role is a 403 and nothing is saved")
    void cannotChangeYourOwnRole() throws Exception {
        loginAs(adminUser);
        when(userRepository.findById(99L)).thenReturn(Optional.of(adminUser));

        mockMvc.perform(patch("/api/admin/users/99/role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("role", "TENANT", "reason", "stepping down"))))
                .andExpect(status().isForbidden());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    @DisplayName("a tenant cannot change anyone's role")
    void nonAdminsCannotChangeRoles() throws Exception {
        User tenant = new User();
        tenant.setId(3L);
        tenant.setRole(Role.TENANT);
        loginAs(tenant);
        tenant42();

        mockMvc.perform(patch("/api/admin/users/42/role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of("role", "ADMIN", "reason", "me please"))))
                .andExpect(status().isForbidden());

        verify(userRepository, never()).save(any(User.class));
    }
}
