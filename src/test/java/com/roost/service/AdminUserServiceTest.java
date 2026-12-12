package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Plain unit tests for the user enable/lock operations: no Spring context, no database. */
class AdminUserServiceTest {

    private UserRepository userRepository;
    private AdminAuditService auditService;
    private AdminUserService service;
    private User admin;
    private User target;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        auditService = mock(AdminAuditService.class);
        service = new AdminUserService(userRepository, auditService);

        admin = new User();
        admin.setId(99L);
        admin.setEmail("admin@example.com");
        admin.setRole(Role.ADMIN);

        target = new User();
        target.setId(42L);
        target.setRole(Role.TENANT);
        target.setEnabled(true);
        target.setAccountNonLocked(true);

        when(userRepository.findById(42L)).thenReturn(Optional.of(target));
        when(userRepository.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    @DisplayName("disabling a user turns the account off, saves it, and returns it")
    void disablesAUser() {
        User result = service.setEnabled(admin, 42L, false);

        assertSame(target, result);
        assertFalse(result.isEnabled());
        verify(userRepository).save(target);
    }

    @Test
    @DisplayName("enabling a user turns the account back on")
    void enablesAUser() {
        target.setEnabled(false);

        User result = service.setEnabled(admin, 42L, true);

        assertTrue(result.isEnabled());
        verify(userRepository).save(target);
    }

    @Test
    @DisplayName("locking a user makes the account non-locked flag false, and unlocking makes it true")
    void locksAndUnlocksAUser() {
        User locked = service.setLocked(admin, 42L, true);
        assertFalse(locked.isAccountNonLocked());

        User unlocked = service.setLocked(admin, 42L, false);
        assertTrue(unlocked.isAccountNonLocked());
    }

    @Test
    @DisplayName("changing one flag leaves the other alone")
    void flagsAreIndependent() {
        service.setEnabled(admin, 42L, false);
        assertTrue(target.isAccountNonLocked());

        service.setLocked(admin, 42L, true);
        assertFalse(target.isEnabled());
    }

    @Test
    @DisplayName("an unknown user is a 404, nothing is saved and nothing is recorded")
    void unknownUserIsNotFound() {
        ApiException disable = assertThrows(ApiException.class, () -> service.setEnabled(admin, 7L, false));
        ApiException lock = assertThrows(ApiException.class, () -> service.setLocked(admin, 7L, true));

        assertEquals(HttpStatus.NOT_FOUND, disable.getStatus());
        assertEquals(HttpStatus.NOT_FOUND, lock.getStatus());
        verify(userRepository, never()).save(any(User.class));
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("disabling a user records USER_DISABLED with the state before and after")
    void recordsADisable() {
        service.setEnabled(admin, 42L, false);

        verify(auditService).record(eq(admin), eq(AdminAction.USER_DISABLED), eq(42L), isNull(),
                eq(Map.of("enabled", true)), eq(Map.of("enabled", false)));
    }

    @Test
    @DisplayName("enabling a user records USER_ENABLED with the state before and after")
    void recordsAnEnable() {
        target.setEnabled(false);

        service.setEnabled(admin, 42L, true);

        verify(auditService).record(eq(admin), eq(AdminAction.USER_ENABLED), eq(42L), isNull(),
                eq(Map.of("enabled", false)), eq(Map.of("enabled", true)));
    }

    @Test
    @DisplayName("locking and unlocking record USER_LOCKED and USER_UNLOCKED with the state before and after")
    void recordsALockAndAnUnlock() {
        service.setLocked(admin, 42L, true);
        verify(auditService).record(eq(admin), eq(AdminAction.USER_LOCKED), eq(42L), isNull(),
                eq(Map.of("locked", false)), eq(Map.of("locked", true)));

        service.setLocked(admin, 42L, false);
        verify(auditService).record(eq(admin), eq(AdminAction.USER_UNLOCKED), eq(42L), isNull(),
                eq(Map.of("locked", true)), eq(Map.of("locked", false)));
    }

    @Test
    @DisplayName("a change that leaves the account as it was is still recorded")
    void recordsAChangeThatChangesNothing() {
        service.setEnabled(admin, 42L, true);

        verify(auditService).record(eq(admin), eq(AdminAction.USER_ENABLED), eq(42L), isNull(),
                eq(Map.of("enabled", true)), eq(Map.of("enabled", true)));
    }

    @Test
    @DisplayName("if recording fails the failure is not swallowed, so the change rolls back with it")
    void auditFailurePropagates() {
        doThrow(new IllegalStateException("audit down"))
                .when(auditService).record(any(), any(), any(), any(), any(), any());

        assertThrows(IllegalStateException.class, () -> service.setEnabled(admin, 42L, false));
        assertThrows(IllegalStateException.class, () -> service.setLocked(admin, 42L, true));
    }

    // ── safety rules ─────────────────────────────────────────────────────

    private User anAdmin(long id) {
        User other = new User();
        other.setId(id);
        other.setEmail("admin" + id + "@example.com");
        other.setRole(Role.ADMIN);
        other.setEnabled(true);
        other.setAccountNonLocked(true);
        when(userRepository.findById(id)).thenReturn(Optional.of(other));
        return other;
    }

    private void assertRefused(HttpStatus status, Runnable action) {
        ApiException error = assertThrows(ApiException.class, action::run);
        assertEquals(status, error.getStatus());
        verify(userRepository, never()).save(any(User.class));
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("an admin cannot disable or lock their own account")
    void cannotRemoveOwnAccess() {
        when(userRepository.findById(99L)).thenReturn(Optional.of(admin));

        assertRefused(HttpStatus.FORBIDDEN, () -> service.setEnabled(admin, 99L, false));
        assertRefused(HttpStatus.FORBIDDEN, () -> service.setLocked(admin, 99L, true));
    }

    @Test
    @DisplayName("an admin may still enable or unlock their own account")
    void mayRestoreOwnAccess() {
        admin.setEnabled(false);
        admin.setAccountNonLocked(false);
        when(userRepository.findById(99L)).thenReturn(Optional.of(admin));

        service.setEnabled(admin, 99L, true);
        service.setLocked(admin, 99L, false);

        assertTrue(admin.isEnabled());
        assertTrue(admin.isAccountNonLocked());
    }

    @Test
    @DisplayName("the only active admin cannot be disabled or locked by someone else")
    void cannotRemoveTheLastActiveAdmin() {
        anAdmin(50L);
        when(userRepository.countActiveAdminsExcept(50L)).thenReturn(0L);

        assertRefused(HttpStatus.CONFLICT, () -> service.setEnabled(admin, 50L, false));
        assertRefused(HttpStatus.CONFLICT, () -> service.setLocked(admin, 50L, true));
    }

    @Test
    @DisplayName("an admin can be disabled or locked while another active admin remains")
    void mayRemoveAnAdminWhenAnotherRemains() {
        User other = anAdmin(50L);
        when(userRepository.countActiveAdminsExcept(50L)).thenReturn(1L);

        service.setEnabled(admin, 50L, false);
        assertFalse(other.isEnabled());

        service.setLocked(admin, 50L, true);
        assertFalse(other.isAccountNonLocked());
        verify(auditService).record(eq(admin), eq(AdminAction.USER_DISABLED), eq(50L), isNull(), any(), any());
    }

    @Test
    @DisplayName("an admin who cannot sign in anyway is not protected, even when they are the last one listed")
    void anAdminWhoCannotSignInIsNotProtected() {
        User disabled = anAdmin(50L);
        disabled.setEnabled(false);
        User leaving = anAdmin(51L);
        leaving.setDeletionScheduledAt(LocalDateTime.now().plusDays(10));
        User locked = anAdmin(52L);
        locked.setAccountNonLocked(false);
        when(userRepository.countActiveAdminsExcept(any())).thenReturn(0L);

        service.setEnabled(admin, 50L, false);
        service.setLocked(admin, 51L, true);
        service.setEnabled(admin, 52L, false);

        verify(userRepository, never()).countActiveAdminsExcept(any());
    }

    @Test
    @DisplayName("enabling or unlocking an admin is never blocked by the last-admin rule")
    void restoringAnAdminIsNeverBlocked() {
        User other = anAdmin(50L);
        other.setEnabled(false);
        other.setAccountNonLocked(false);
        when(userRepository.countActiveAdminsExcept(50L)).thenReturn(0L);

        service.setEnabled(admin, 50L, true);
        service.setLocked(admin, 50L, false);

        assertTrue(other.isEnabled());
        assertTrue(other.isAccountNonLocked());
        verify(userRepository, never()).countActiveAdminsExcept(any());
    }

    @Test
    @DisplayName("tenants and landlords are never subject to the last-admin rule")
    void nonAdminsAreNotChecked() {
        service.setEnabled(admin, 42L, false);
        service.setLocked(admin, 42L, true);

        verify(userRepository, never()).countActiveAdminsExcept(any());
    }

    // ── changing a role ──────────────────────────────────────────────────

    @Test
    @DisplayName("changing a role saves it and records USER_ROLE_CHANGED with the role before and after, and the reason")
    void changesARole() {
        User result = service.setRole(admin, 42L, "landlord", "  moved to host listings  ");

        assertSame(target, result);
        assertEquals(Role.LANDLORD, target.getRole());
        verify(userRepository).save(target);
        verify(auditService).record(eq(admin), eq(AdminAction.USER_ROLE_CHANGED), eq(42L),
                eq("moved to host listings"), eq(Map.of("role", "TENANT")), eq(Map.of("role", "LANDLORD")));
    }

    @Test
    @DisplayName("moving between tenant and landlord needs no reason")
    void ordinaryRoleChangesNeedNoReason() {
        service.setRole(admin, 42L, "LANDLORD", null);
        service.setRole(admin, 42L, "TENANT", "   ");

        assertEquals(Role.TENANT, target.getRole());
        verify(auditService).record(eq(admin), eq(AdminAction.USER_ROLE_CHANGED), eq(42L), isNull(),
                eq(Map.of("role", "TENANT")), eq(Map.of("role", "LANDLORD")));
    }

    @Test
    @DisplayName("granting or removing admin access needs a reason")
    void adminAccessNeedsAReason() {
        User other = anAdmin(50L);
        when(userRepository.countActiveAdminsExcept(50L)).thenReturn(1L);

        assertRefused(HttpStatus.BAD_REQUEST, () -> service.setRole(admin, 42L, "ADMIN", null));
        assertRefused(HttpStatus.BAD_REQUEST, () -> service.setRole(admin, 42L, "ADMIN", "   "));
        assertRefused(HttpStatus.BAD_REQUEST, () -> service.setRole(admin, 50L, "TENANT", null));
        assertEquals(Role.TENANT, target.getRole());
        assertEquals(Role.ADMIN, other.getRole());

        service.setRole(admin, 42L, "ADMIN", "new support lead");
        assertEquals(Role.ADMIN, target.getRole());
        service.setRole(admin, 50L, "TENANT", "left the team");
        assertEquals(Role.TENANT, other.getRole());
    }

    @Test
    @DisplayName("an admin cannot change their own role")
    void cannotChangeYourOwnRole() {
        when(userRepository.findById(99L)).thenReturn(Optional.of(admin));

        assertRefused(HttpStatus.FORBIDDEN, () -> service.setRole(admin, 99L, "TENANT", "stepping down"));
        assertEquals(Role.ADMIN, admin.getRole());
    }

    @Test
    @DisplayName("giving a user the role they already have is a 400")
    void sameRoleIsRefused() {
        assertRefused(HttpStatus.BAD_REQUEST, () -> service.setRole(admin, 42L, "TENANT", null));
    }

    @Test
    @DisplayName("a missing or unknown role is a 400, and an unknown role names the valid ones")
    void badRolesAreRefused() {
        assertRefused(HttpStatus.BAD_REQUEST, () -> service.setRole(admin, 42L, null, null));
        assertRefused(HttpStatus.BAD_REQUEST, () -> service.setRole(admin, 42L, "  ", null));
        ApiException unknown = assertThrows(ApiException.class, () -> service.setRole(admin, 42L, "superuser", null));
        assertEquals(HttpStatus.BAD_REQUEST, unknown.getStatus());
        assertTrue(unknown.getMessage().contains("TENANT") && unknown.getMessage().contains("ADMIN"));
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("a reason longer than the log holds is a 400, before anything changes")
    void overlongRoleReasonIsRefused() {
        String reason = "x".repeat(com.roost.model.AdminAuditLog.REASON_MAX_LENGTH + 1);

        assertRefused(HttpStatus.BAD_REQUEST, () -> service.setRole(admin, 42L, "LANDLORD", reason));
        assertEquals(Role.TENANT, target.getRole());
    }

    @Test
    @DisplayName("the only active admin cannot be demoted, but can be once another admin remains")
    void cannotDemoteTheLastActiveAdmin() {
        User other = anAdmin(50L);
        when(userRepository.countActiveAdminsExcept(50L)).thenReturn(0L);

        assertRefused(HttpStatus.CONFLICT, () -> service.setRole(admin, 50L, "TENANT", "left the team"));
        assertEquals(Role.ADMIN, other.getRole());

        when(userRepository.countActiveAdminsExcept(50L)).thenReturn(1L);
        service.setRole(admin, 50L, "TENANT", "left the team");
        assertEquals(Role.TENANT, other.getRole());
    }

    @Test
    @DisplayName("an admin who cannot sign in anyway can be demoted, and promoting never consults the count")
    void lastAdminRuleOnlyProtectsAdminsWhoCanSignIn() {
        User disabled = anAdmin(50L);
        disabled.setEnabled(false);
        when(userRepository.countActiveAdminsExcept(any())).thenReturn(0L);

        service.setRole(admin, 50L, "TENANT", "account was disabled");
        service.setRole(admin, 42L, "ADMIN", "new support lead");

        assertEquals(Role.TENANT, disabled.getRole());
        assertEquals(Role.ADMIN, target.getRole());
        verify(userRepository, never()).countActiveAdminsExcept(any());
    }

    @Test
    @DisplayName("an unknown user is a 404")
    void roleChangeOfAnUnknownUserIsNotFound() {
        assertRefused(HttpStatus.NOT_FOUND, () -> service.setRole(admin, 7L, "LANDLORD", null));
    }

    @Test
    @DisplayName("if recording the change fails the failure is not swallowed, so the change rolls back")
    void roleChangeFailsClosedWhenTheEntryFails() {
        doThrow(new IllegalStateException("audit down"))
                .when(auditService).record(any(), any(), any(), any(), any(), any());

        assertThrows(IllegalStateException.class, () -> service.setRole(admin, 42L, "LANDLORD", null));
    }
}
