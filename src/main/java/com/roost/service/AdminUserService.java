package com.roost.service;

import com.roost.exception.ApiException;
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
     * @throws ApiException with status 404 if there is no such user
     */
    public User setEnabled(User admin, Long userId, boolean enabled) {
        User target = find(userId);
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
     * @throws ApiException with status 404 if there is no such user
     */
    public User setLocked(User admin, Long userId, boolean locked) {
        User target = find(userId);
        boolean before = !target.isAccountNonLocked();
        target.setAccountNonLocked(!locked); // locked means accountNonLocked is false
        User saved = userRepository.save(target);
        auditService.record(admin, locked ? AdminAction.USER_LOCKED : AdminAction.USER_UNLOCKED, userId, null,
                Map.of("locked", before), Map.of("locked", locked));
        return saved;
    }

    private User find(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
