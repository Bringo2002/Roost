package com.roost.service;

import com.roost.dto.UserProfileResponse;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import com.roost.security.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * The profile response tells the app whether the account was created through
 * Google or Apple sign-in. The delete-account screen uses it to decide
 * whether to ask for a password, which social-login accounts do not have.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceProfileTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private GoogleAuthService googleAuthService;
    @Mock private PropertyService propertyService;

    @InjectMocks
    private AuthService authService;

    private User account(boolean emailVerified) {
        User user = new User();
        user.setId(1L);
        user.setName("Ada Lovelace");
        user.setEmail("ada@example.com");
        user.setRole(Role.TENANT);
        user.setEmailVerified(emailVerified);
        return user;
    }

    @Test
    @DisplayName("getProfile reports a social-login account as email-verified")
    void profileReportsSocialLoginAccountAsEmailVerified() {
        UserProfileResponse profile = authService.getProfile(account(true));

        assertTrue(profile.isEmailVerified());
    }

    @Test
    @DisplayName("getProfile reports a password account as not email-verified")
    void profileReportsPasswordAccountAsNotEmailVerified() {
        UserProfileResponse profile = authService.getProfile(account(false));

        assertFalse(profile.isEmailVerified());
    }

    private User verifiedAccount() {
        User user = account(true);
        user.setPhone("+254712345678");
        user.setPhoneVerified(true);
        return user;
    }

    @Test
    @DisplayName("changing the number removes the verified mark and rechecks listings")
    void newNumberIsUnverified() {
        User user = verifiedAccount();

        authService.updateProfile(user, Map.of("phone", "+254700000001"));

        assertEquals("+254700000001", user.getPhone());
        assertFalse(user.isPhoneVerified());
        verify(propertyService).recomputeVerificationForOwner(user);
    }

    @Test
    @DisplayName("the same number spelled differently stays verified")
    void sameNumberStaysVerified() {
        User user = verifiedAccount();

        authService.updateProfile(user, Map.of("phone", "0712 345 678"));

        assertEquals("+254712345678", user.getPhone());
        assertTrue(user.isPhoneVerified());
        verifyNoInteractions(propertyService);
    }

    @Test
    @DisplayName("clearing the number removes the verified mark")
    void clearedNumberIsUnverified() {
        User user = verifiedAccount();

        authService.updateProfile(user, Map.of("phone", ""));

        assertFalse(user.isPhoneVerified());
    }
}
