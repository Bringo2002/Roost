package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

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
}
