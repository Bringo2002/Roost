package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin operations on a user account's state. Each call runs in one
 * transaction, which is what lets a later audit entry commit or roll back
 * together with the change.
 *
 * <p>Who may call these, and the notification a user gets afterwards, belong
 * to the controller: a notification must only go out once the change has
 * committed, which is after these methods return.
 */
@Service
@Transactional
public class AdminUserService {

    private final UserRepository userRepository;

    public AdminUserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /**
     * Turns a user's account on or off. A disabled account's token is refused
     * by the security filter on every later request.
     *
     * @param userId the user to change
     * @param enabled true to enable the account, false to disable it
     * @return the saved user
     * @throws ApiException with status 404 if there is no such user
     */
    public User setEnabled(Long userId, boolean enabled) {
        User target = find(userId);
        target.setEnabled(enabled);
        return userRepository.save(target);
    }

    /**
     * Locks or unlocks a user's account. A locked account fails authentication
     * straight away, by the same route as a disabled one.
     *
     * @param userId the user to change
     * @param locked true to lock the account, false to unlock it
     * @return the saved user
     * @throws ApiException with status 404 if there is no such user
     */
    public User setLocked(Long userId, boolean locked) {
        User target = find(userId);
        target.setAccountNonLocked(!locked); // locked means accountNonLocked is false
        return userRepository.save(target);
    }

    private User find(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
