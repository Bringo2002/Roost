package com.roost.controller;

import com.roost.dto.AccountDeletionRequestDto;
import com.roost.dto.AccountDeletionStatusDto;
import com.roost.dto.UserProfileResponse;
import com.roost.model.User;
import com.roost.service.AccountDeletionService;
import com.roost.service.AuthService;
import com.roost.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class UserController {

    // /me and /change-password below intentionally reuse AuthService rather
    // than duplicating that logic here -- they're the same operations
    // AuthController exposes under /api/auth, just also mounted under
    // /api/users for backward compatibility with the frontend.
    private final AuthService authService;
    private final UserService userService;
    private final AccountDeletionService accountDeletionService;

    public UserController(AuthService authService,
                          UserService userService,
                          AccountDeletionService accountDeletionService) {
        this.authService = authService;
        this.userService = userService;
        this.accountDeletionService = accountDeletionService;
    }

    @GetMapping("/me")
    public ResponseEntity<UserProfileResponse> getCurrentUser(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(authService.getProfile(user));
    }

    @PutMapping("/me")
    public ResponseEntity<UserProfileResponse> updateCurrentUser(@AuthenticationPrincipal User user,
                                                                    @RequestBody Map<String, String> body) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(authService.updateProfile(user, body));
    }

    /** Partial update of the authenticated user's profile (e.g. avatarUrl). */
    @PatchMapping("/me")
    public ResponseEntity<UserProfileResponse> patchCurrentUser(@AuthenticationPrincipal User user,
                                                                  @RequestBody Map<String, String> body) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(authService.updateProfile(user, body));
    }


    @GetMapping("/{id}")
    public ResponseEntity<UserProfileResponse> getUserProfile(@AuthenticationPrincipal User user, @PathVariable Long id) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(userService.getUserProfile(id));
    }

    @PutMapping("/public-key")
    public ResponseEntity<Map<String, String>> setPublicKey(@AuthenticationPrincipal User user,
                                                               @RequestBody Map<String, String> payload) {
        if (user == null) return ResponseEntity.status(401).build();
        userService.setPublicKey(user, payload.get("publicKey"));
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    /** Registers/updates this device's FCM token for push notifications. */
    @PostMapping("/me/fcm-token")
    public ResponseEntity<Map<String, String>> setDeviceToken(@AuthenticationPrincipal User user,
                                                                 @RequestBody Map<String, String> payload) {
        if (user == null) return ResponseEntity.status(401).build();
        userService.setDeviceToken(user, payload.get("fcmToken"));
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    /** Unregisters this device's push token (the app calls this on logout). */
    @DeleteMapping("/me/fcm-token")
    public ResponseEntity<Map<String, String>> clearDeviceToken(
            @AuthenticationPrincipal User user,
            @RequestHeader(value = "X-Device-Token", required = false) String token) {
        if (user == null) return ResponseEntity.status(401).build();
        userService.clearDeviceToken(user, token);
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    /**
     * Verifies a Firebase phone-auth ID token the client obtained after
     * completing the SMS OTP flow, and marks the phone verified.
     */
    @PostMapping("/me/verify-phone")
    public ResponseEntity<Map<String, String>> verifyPhone(@AuthenticationPrincipal User user,
                                                              @RequestBody Map<String, String> payload) {
        if (user == null) return ResponseEntity.status(401).build();
        String phone = userService.verifyPhone(user, payload.get("idToken"));
        return ResponseEntity.ok(Map.of("status", "ok", "phone", phone));
    }

    @GetMapping("/{id}/public-key")
    public ResponseEntity<Map<String, String>> getPublicKey(@AuthenticationPrincipal User user, @PathVariable Long id) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(Map.of("publicKey", userService.getPublicKey(id)));
    }

    /**
     * Initiates account deletion with a 14-day grace period. The user must
     * confirm by re-typing their email and re-authenticating with their
     * password. During the grace period the account remains functional and
     * the deletion can be cancelled via {@code POST /me/cancel-deletion}.
     *
     * <p>Uses POST (not DELETE) so the confirmation body survives proxies
     * that drop DELETE request bodies.
     *
     * @param user    the authenticated user requesting deletion
     * @param request email + password confirmation, plus optional reason
     * @return deletion status with the scheduled execution date
     */
    @PostMapping("/me/delete-account")
    public ResponseEntity<AccountDeletionStatusDto> deleteAccount(
            @AuthenticationPrincipal User user,
            @Valid @RequestBody AccountDeletionRequestDto request) {
        if (user == null) return ResponseEntity.status(401).build();
        AccountDeletionStatusDto status = accountDeletionService.requestDeletion(
                user, request.getEmail(), request.getPassword(), request.getReason());
        return ResponseEntity.ok(status);
    }

    /**
     * Cancels a pending account deletion during the grace period.
     *
     * @param user the authenticated user cancelling deletion
     * @return deletion status confirming cancellation
     */
    @PostMapping("/me/cancel-deletion")
    public ResponseEntity<AccountDeletionStatusDto> cancelDeletion(
            @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(accountDeletionService.cancelDeletion(user));
    }

    /**
     * Returns the current account deletion status: whether a deletion is
     * scheduled (with dates), or no deletion is pending.
     *
     * @param user the authenticated user
     * @return deletion status DTO
     */
    @GetMapping("/me/deletion-status")
    public ResponseEntity<AccountDeletionStatusDto> getDeletionStatus(
            @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(accountDeletionService.getDeletionStatus(user));
    }

    @PostMapping({"/me/change-password", "/change-password"})
    public ResponseEntity<Map<String, String>> changePassword(@AuthenticationPrincipal User user,
                                                                  @RequestBody Map<String, String> payload) {
        if (user == null) return ResponseEntity.status(401).build();

        String currentPassword = payload.get("currentPassword");
        if (currentPassword == null) currentPassword = payload.get("oldPassword");
        String newPassword = payload.get("newPassword");
        if (newPassword == null) newPassword = payload.get("password");

        authService.changePassword(user, currentPassword, newPassword);
        return ResponseEntity.ok(Map.of("message", "Password updated successfully"));
    }
}
