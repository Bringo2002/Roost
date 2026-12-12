package com.roost.dto;

import com.roost.model.User;

import java.time.LocalDateTime;

/**
 * One account in the admin console's user list. This is an allow-list: it
 * carries what an admin needs to find and judge an account, and nothing
 * secret. There is no password hash and no device token, and a test pins the
 * exact set of fields so one cannot be added by accident.
 *
 * @param id the account's id
 * @param name the name on the account
 * @param email the account's email
 * @param role {@code TENANT}, {@code LANDLORD} or {@code ADMIN}
 * @param status the account's overall state: {@code DELETION_SCHEDULED}, else {@code DISABLED},
 *               else {@code LOCKED}, else {@code ACTIVE}
 * @param enabled false if an admin has disabled the account
 * @param locked true if the account is locked
 * @param identityStatus where identity verification stands, for example {@code PENDING}
 * @param emailVerified whether the email address has been confirmed
 * @param deletionScheduledAt when the account will be erased, or null if no deletion is pending
 */
public record AdminUserRowDto(Long id, String name, String email, String role, String status,
                              boolean enabled, boolean locked, String identityStatus,
                              boolean emailVerified, LocalDateTime deletionScheduledAt) {

    /**
     * @param user an account
     * @return the account as the console lists it
     */
    public static AdminUserRowDto from(User user) {
        boolean enabled = user.isEnabled();
        boolean locked = !user.isAccountNonLocked();
        return new AdminUserRowDto(user.getId(), user.getName(), user.getEmail(),
                user.getRole() == null ? null : user.getRole().name(),
                status(user.getDeletionScheduledAt(), enabled, locked), enabled, locked,
                user.getIdentityStatus() == null ? null : user.getIdentityStatus().name(),
                user.isEmailVerified(), user.getDeletionScheduledAt());
    }

    private static String status(LocalDateTime deletionScheduledAt, boolean enabled, boolean locked) {
        if (deletionScheduledAt != null) return "DELETION_SCHEDULED";
        if (!enabled) return "DISABLED";
        if (locked) return "LOCKED";
        return "ACTIVE";
    }
}
