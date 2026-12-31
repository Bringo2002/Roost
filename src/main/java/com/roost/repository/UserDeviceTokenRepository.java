package com.roost.repository;

import com.roost.model.UserDeviceToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Device tokens. Writes are single statements, so none rewrites a user row. */
public interface UserDeviceTokenRepository extends JpaRepository<UserDeviceToken, Long> {

    List<UserDeviceToken> findByUserId(Long userId);

    /** Gives the device to this account, moving it from any other. */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO user_device_tokens (user_id, token, updated_at)
            VALUES (:userId, :token, now())
            ON CONFLICT (token) DO UPDATE SET user_id = :userId, updated_at = now()
            """, nativeQuery = true)
    void register(@Param("userId") Long userId, @Param("token") String token);

    /** Removes a token FCM reports as gone. */
    @Transactional
    @Modifying
    @Query("DELETE FROM UserDeviceToken d WHERE d.token = :token")
    void removeToken(@Param("token") String token);

    /** Removes one of this account's devices. */
    @Transactional
    @Modifying
    @Query("DELETE FROM UserDeviceToken d WHERE d.userId = :userId AND d.token = :token")
    void removeDevice(@Param("userId") Long userId, @Param("token") String token);

    /** Removes all of this account's devices. */
    @Transactional
    @Modifying
    @Query("DELETE FROM UserDeviceToken d WHERE d.userId = :userId")
    void removeAll(@Param("userId") Long userId);
}
