package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Plain unit tests for the user enable/lock operations: no Spring context, no database. */
class AdminUserServiceTest {

    private UserRepository userRepository;
    private AdminUserService service;
    private User target;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        service = new AdminUserService(userRepository);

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
        User result = service.setEnabled(42L, false);

        assertSame(target, result);
        assertFalse(result.isEnabled());
        verify(userRepository).save(target);
    }

    @Test
    @DisplayName("enabling a user turns the account back on")
    void enablesAUser() {
        target.setEnabled(false);

        User result = service.setEnabled(42L, true);

        assertTrue(result.isEnabled());
        verify(userRepository).save(target);
    }

    @Test
    @DisplayName("locking a user makes the account non-locked flag false, and unlocking makes it true")
    void locksAndUnlocksAUser() {
        User locked = service.setLocked(42L, true);
        assertFalse(locked.isAccountNonLocked());

        User unlocked = service.setLocked(42L, false);
        assertTrue(unlocked.isAccountNonLocked());
    }

    @Test
    @DisplayName("changing one flag leaves the other alone")
    void flagsAreIndependent() {
        service.setEnabled(42L, false);
        assertTrue(target.isAccountNonLocked());

        service.setLocked(42L, true);
        assertFalse(target.isEnabled());
    }

    @Test
    @DisplayName("an unknown user is a 404 and nothing is saved")
    void unknownUserIsNotFound() {
        ApiException disable = assertThrows(ApiException.class, () -> service.setEnabled(7L, false));
        ApiException lock = assertThrows(ApiException.class, () -> service.setLocked(7L, true));

        assertEquals(HttpStatus.NOT_FOUND, disable.getStatus());
        assertEquals(HttpStatus.NOT_FOUND, lock.getStatus());
        verify(userRepository, never()).save(any(User.class));
    }
}
