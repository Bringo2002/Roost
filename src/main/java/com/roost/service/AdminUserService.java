package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.AdminAuditLog;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * Admin operations on a user account's state. Each call changes the account
 * and records it in the audit log inside one transaction, so the two commit or
 * roll back together.
 *
 * <p>Two rules keep the admin console from locking everyone out, and they apply
 * only when access is being <em>removed</em> (disable, lock); restoring access is
 * never refused:
 * <ul>
 *   <li>an admin cannot disable or lock their own account (403);</li>
 *   <li>nobody can disable or lock the only admin who can still sign in (409).</li>
 * </ul>
 * Changing a role has its own rules: an admin cannot change their own role (403),
 * the only active admin cannot be demoted (409), and granting or removing admin
 * access needs a reason (400).
 *
 * <p>The count behind the last-admin rule is read, not locked, so two admins removing
 * each other at the same instant could both pass it. That needs a row lock on the
 * admin accounts and is a known follow-up, not something this class prevents.
 *
 * <p>Who may call these, and the notification a user gets afterwards, belong
 * to the controller: a notification must only go out once the change has
 * committed, which is after these methods return.
 */
@Service
@Transactional
public class AdminUserService {

    private final UserRepository userRepository;
    private final AdminAuditService auditService;

    public AdminUserService(UserRepository userRepository, AdminAuditService auditService) {
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    /**
     * Turns a user's account on or off. A disabled account's token is refused
     * by the security filter on every later request. Recorded as
     * {@code USER_ENABLED} or {@code USER_DISABLED}, even if the account was
     * already in that state.
     *
     * @param admin the admin making the change
     * @param userId the user to change
     * @param enabled true to enable the account, false to disable it
     * @return the saved user
     * @throws ApiException with status 404 if there is no such user, 403 if an admin
     *         disables their own account, 409 if it is the only active admin
     */
    public User setEnabled(User admin, Long userId, boolean enabled) {
        User target = find(userId);
        if (!enabled) {
            requireAccessMayBeRemoved(admin, target, "disable", "disabled");
        }
        boolean before = target.isEnabled();
        target.setEnabled(enabled);
        User saved = userRepository.save(target);
        auditService.record(admin, enabled ? AdminAction.USER_ENABLED : AdminAction.USER_DISABLED, userId, null,
                Map.of("enabled", before), Map.of("enabled", enabled));
        return saved;
    }

    /**
     * Locks or unlocks a user's account. A locked account fails authentication
     * straight away, by the same route as a disabled one. Recorded as
     * {@code USER_LOCKED} or {@code USER_UNLOCKED}, even if the account was
     * already in that state.
     *
     * @param admin the admin making the change
     * @param userId the user to change
     * @param locked true to lock the account, false to unlock it
     * @return the saved user
     * @throws ApiException with status 404 if there is no such user, 403 if an admin
     *         locks their own account, 409 if it is the only active admin
     */
    public User setLocked(User admin, Long userId, boolean locked) {
        User target = find(userId);
        if (locked) {
            requireAccessMayBeRemoved(admin, target, "lock", "locked");
        }
        boolean before = !target.isAccountNonLocked();
        target.setAccountNonLocked(!locked); // locked means accountNonLocked is false
        User saved = userRepository.save(target);
        auditService.record(admin, locked ? AdminAction.USER_LOCKED : AdminAction.USER_UNLOCKED, userId, null,
                Map.of("locked", before), Map.of("locked", locked));
        return saved;
    }

    /**
     * Changes a user's role. The new role takes effect on the user's next
     * request: the security filter rebuilds their authorities from the database
     * every time, so no sign-out is needed. A demoted landlord keeps their
     * listings but can no longer manage them, because ownership checks require
     * the landlord role.
     *
     * @param admin the admin making the change
     * @param userId the user to change
     * @param role the new role, ignoring case: TENANT, LANDLORD or ADMIN
     * @param reason why, or null; required when granting or removing admin access
     * @return the saved user
     * @throws ApiException 400 if the role is missing or unknown, is the one the user already has, the
     *         reason is too long, or admin access is changed without a reason; 403 if an admin changes
     *         their own role; 404 if there is no such user; 409 if it would demote the only active admin
     */
    public User setRole(User admin, Long userId, String role, String reason) {
        if (role == null || role.isBlank()) {
            throw ApiException.badRequest("A role is required.");
        }
        Role newRole = AdminUserSearchService.parseRole(role);
        String why = reason == null || reason.isBlank() ? null : reason.strip();
        if (why != null && why.length() > AdminAuditLog.REASON_MAX_LENGTH) {
            throw ApiException.badRequest(
                    "The reason must be at most " + AdminAuditLog.REASON_MAX_LENGTH + " characters.");
        }

        User target = find(userId);
        if (admin.getId() != null && admin.getId().equals(target.getId())) {
            throw ApiException.forbidden("You can't change your own role.");
        }
        Role before = target.getRole() == null ? Role.TENANT : target.getRole(); // as User.getAuthorities reads it
        if (before == newRole) {
            throw ApiException.badRequest("The user already has that role.");
        }
        if ((before == Role.ADMIN || newRole == Role.ADMIN) && why == null) {
            throw ApiException.badRequest("A reason is required when granting or removing admin access.");
        }
        requireNotTheLastActiveAdmin(target, "demoted");

        target.setRole(newRole);
        User saved = userRepository.save(target);
        auditService.record(admin, AdminAction.USER_ROLE_CHANGED, userId, why,
                Map.of("role", before.name()), Map.of("role", newRole.name()));
        return saved;
    }

    /**
     * Refuses a change that would take the admin console away from the person
     * making it, or from everyone.
     *
     * @param verb the action, as in "You can't {@code verb} your own account"
     * @param pastTense the same action as in "it can't be {@code pastTense}"
     */
    private void requireAccessMayBeRemoved(User admin, User target, String verb, String pastTense) {
        if (admin.getId() != null && admin.getId().equals(target.getId())) {
            throw ApiException.forbidden("You can't " + verb + " your own account.");
        }
        requireNotTheLastActiveAdmin(target, pastTense);
    }

    /** An admin who cannot sign in anyway has no access left to protect, so only an active admin is checked. */
    private void requireNotTheLastActiveAdmin(User target, String pastTense) {
        if (target.getRole() == Role.ADMIN && canSignIn(target)
                && userRepository.countActiveAdminsExcept(target.getId()) == 0) {
            throw ApiException.conflict("That is the only active admin, so it can't be " + pastTense
                    + ". Make another admin active first.");
        }
    }

    /** The same test the repository count applies: enabled, unlocked, and not about to be deleted. */
    private static boolean canSignIn(User user) {
        return user.isEnabled() && user.isAccountNonLocked() && user.getDeletionScheduledAt() == null;
    }

    private User find(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
