package com.roost.service;

import com.roost.dto.AuthResponse;
import com.roost.dto.GoogleAuthRequest;
import com.roost.dto.SignupRequest;
import com.roost.dto.UserProfileResponse;
import com.roost.exception.ApiException;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import com.roost.security.JwtService;
import com.roost.util.EmailNormalizer;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;

@Service
@Transactional
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final GoogleAuthService googleAuthService;
    private final PropertyService propertyService;

    public AuthService(UserRepository userRepository,
                        PasswordEncoder passwordEncoder,
                        JwtService jwtService,
                        AuthenticationManager authenticationManager,
                        GoogleAuthService googleAuthService,
                        PropertyService propertyService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.authenticationManager = authenticationManager;
        this.googleAuthService = googleAuthService;
        this.propertyService = propertyService;
    }

    public AuthResponse signup(SignupRequest request) {
        String email = EmailNormalizer.normalize(request.getEmail());
        if (userRepository.findByEmail(email).isPresent()) {
            throw ApiException.badRequest("Email is already in use.");
        }

        User user = new User();
        user.setName(request.getName());
        user.setEmail(email);
        user.setPhone(request.getPhone());
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setRole(Role.TENANT);
        user.setEmailVerified(false); // must be verified via social login; never pre-trust a password signup
        userRepository.save(user);

        return AuthResponse.builder().token(jwtService.generateToken(user)).build();
    }

    public AuthResponse login(String rawEmail, String password) {
        String email = EmailNormalizer.normalize(rawEmail);
        // Throws AuthenticationException (a RuntimeException) on bad
        // credentials, which GlobalExceptionHandler already maps to a
        // 400 with the underlying message.
        authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(email, password));

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.badRequest("User not found"));
        return AuthResponse.builder().token(jwtService.generateToken(user)).build();
    }

    /**
     * Handles both Google sign-up and Google sign-in through one endpoint,
     * matched by email (Google/Firebase already verified that email
     * belongs to whoever is signing in, so it's safe to treat "email
     * already registered" as "log this person into that account" rather
     * than rejecting it -- same account, another way in).
     *
     * A brand-new account gets password set to a bcrypt hash of a random
     * UUID: there's no password this user knows or will ever be asked
     * for, it just satisfies the column's NOT NULL constraint and can
     * never coincidentally match anything a real login attempt would send.
     */
    public AuthResponse loginWithGoogle(GoogleAuthRequest request) {
        GoogleAuthService.GoogleIdentity identity = googleAuthService.verifyGoogleToken(request.getIdToken());
        if (identity == null) {
            throw ApiException.badRequest("Google sign-in could not be verified. Please try again.");
        }

        String email = EmailNormalizer.normalize(identity.email());
        return userRepository.findByEmail(email)
                .map(existing -> {
                    // Block the email pre-hijacking attack: if a password-signup
                    // account exists for this email but was never verified by a
                    // trusted provider, refuse to merge. The real owner can
                    // create a new social-login account; the attacker's dead
                    // account cannot be reused.
                    if (!existing.isEmailVerified()) {
                        throw ApiException.conflict(
                                "An account with this email already exists. " +
                                "Please log in with your password, or contact support.");
                    }
                    return AuthResponse.builder()
                            .token(jwtService.generateToken(existing))
                            .isNewUser(false)
                            .build();
                })
                .orElseGet(() -> {
                    User user = new User();
                    user.setName(identity.name());
                    user.setEmail(email);
                    user.setPassword(passwordEncoder.encode(java.util.UUID.randomUUID().toString()));
                    user.setRole(Role.TENANT);
                    user.setEmailVerified(true); // Google has cryptographically verified this email
                    userRepository.save(user);
                    return AuthResponse.builder()
                            .token(jwtService.generateToken(user))
                            .isNewUser(true)
                            .build();
                });
    }

    public UserProfileResponse getProfile(User user) {
        return toProfileResponse(user);
    }

    public UserProfileResponse updateProfile(User user, Map<String, String> updates) {
        if (updates.containsKey("name")) user.setName(updates.get("name"));
        boolean lostPhoneProof = updates.containsKey("phone") && changePhone(user, updates.get("phone"));
        if (updates.containsKey("avatarUrl")) {
            String url = updates.get("avatarUrl");
            if (url == null || url.trim().isEmpty()) {
                user.setAvatarUrl(null);
            } else {
                url = url.trim();
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    throw ApiException.badRequest("Invalid avatar URL format. Must start with http:// or https://");
                }
                user.setAvatarUrl(url);
            }
        }
        userRepository.save(user);
        if (lostPhoneProof) propertyService.recomputeVerificationForOwner(user);
        return toProfileResponse(user);
    }

    /**
     * Stores a new phone number. The SMS check proved one particular number, so
     * a different one is unverified until it is checked too. A verified number
     * sent back in another spelling is left as it was proved.
     *
     * @return true when the account lost its verified mark
     */
    private boolean changePhone(User user, String phone) {
        if (!user.isPhoneVerified()) {
            user.setPhone(phone);
            return false;
        }
        String proved = PhoneNumbers.e164(user.getPhone());
        boolean sameNumber = Objects.equals(user.getPhone(), phone)
                || (proved != null && proved.equals(PhoneNumbers.e164(phone)));
        if (sameNumber) return false;
        user.setPhone(phone);
        user.setPhoneVerified(false);
        return true;
    }

    /**
     * Upgrades a plain (TENANT) account to LANDLORD. This is the only
     * path that ever sets a user's role after signup -- role is never
     * chosen at registration, only granted here when someone explicitly
     * asks to list a property. Idempotent: calling it again on an
     * existing landlord is a no-op rather than an error, since the
     * client can't easily know in advance whether it already ran.
     * Refuses to touch ADMIN accounts, same as revertToTenant below --
     * self-service role changes should never be able to demote an
     * admin, even by accident.
     */
    public UserProfileResponse becomeLandlord(User user) {
        if (user.getRole() == Role.ADMIN) {
            throw ApiException.badRequest("Admin accounts cannot be changed through this endpoint.");
        }
        if (user.getRole() != Role.LANDLORD) {
            user.setRole(Role.LANDLORD);
            userRepository.save(user);
        }
        return toProfileResponse(user);
    }

    /**
     * Reverts a LANDLORD back to a plain browsing (TENANT) account.
     * Existing listings are left as-is -- this only affects what the
     * account can do going forward, not past data. Refuses to touch
     * ADMIN accounts; that role isn't something this self-service
     * endpoint should ever be able to change.
     */
    public UserProfileResponse revertToTenant(User user) {
        if (user.getRole() == Role.ADMIN) {
            throw ApiException.badRequest("Admin accounts cannot be changed through this endpoint.");
        }
        if (user.getRole() != Role.TENANT) {
            user.setRole(Role.TENANT);
            userRepository.save(user);
        }
        return toProfileResponse(user);
    }

    public void changePassword(User user, String currentPassword, String newPassword) {
        if (currentPassword == null || currentPassword.isBlank()) {
            throw ApiException.badRequest("Current password is required");
        }
        if (newPassword == null || newPassword.isBlank()) {
            throw ApiException.badRequest("New password is required");
        }
        if (newPassword.length() < SignupRequest.MIN_PASSWORD_LENGTH) {
            throw ApiException.badRequest("New password must be at least " + SignupRequest.MIN_PASSWORD_LENGTH + " characters long");
        }
        if (!passwordEncoder.matches(currentPassword, user.getPassword())) {
            throw ApiException.badRequest("Current password is incorrect");
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
    }

    public AuthResponse refreshToken(User user) {
        String token = jwtService.generateToken(user);
        return new AuthResponse(token);
    }

    private UserProfileResponse toProfileResponse(User user) {
        return UserProfileResponse.builder()
                .id(user.getId())
                .name(user.getName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .phoneVerified(user.isPhoneVerified())
                .role(user.getRole())
                .publicKey(user.getPublicKey())
                .avatarUrl(user.getAvatarUrl())
                .lastActiveAt(user.getLastActiveAt())
                .deletionScheduledAt(user.getDeletionScheduledAt())
                .emailVerified(user.isEmailVerified())
                .hasPassword(!user.isEmailVerified())
                .build();
    }
}
