package com.roost.repository;

import com.roost.model.IdentityStatus;
import com.roost.model.Role;
import com.roost.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    /** Whether any account still uses this file as its profile photo. */
    boolean existsByAvatarUrl(String avatarUrl);
    Optional<User> findByEmail(String email);

    /** Finds users whose grace period has expired and are still enabled. */
    List<User> findByDeletionScheduledAtBeforeAndEnabledTrue(LocalDateTime cutoff);

    /** Listers at the given identity stage, oldest account first. */
    List<User> findByIdentityStatusOrderByIdAsc(IdentityStatus status);

    /**
     * How many admins other than {@code excludedId} could still sign in and
     * run the admin console. Used to refuse any change that would leave no
     * admin at all.
     *
     * @param excludedId the admin being changed, who does not count as "another"
     * @return the number of other admins who can still sign in
     * @see #countActiveWithRoleExcept
     */
    default long countActiveAdminsExcept(Long excludedId) {
        return countActiveWithRoleExcept(Role.ADMIN, excludedId);
    }

    /**
     * How many accounts with a role, other than {@code excludedId}, can still
     * sign in: enabled, not locked, and not waiting out an account-deletion
     * grace period (they are about to be wiped). A flag that is null counts as
     * set, the same rule the {@link User} getters apply.
     *
     * @param role the role to count
     * @param excludedId the account being changed, who does not count as "another"
     * @return the number of other accounts with that role who can still sign in
     */
    @Query("""
            select count(u) from User u
            where u.role = :role
              and u.id <> :excludedId
              and coalesce(u.enabled, true) = true
              and coalesce(u.accountNonLocked, true) = true
              and u.deletionScheduledAt is null
            """)
    long countActiveWithRoleExcept(@Param("role") Role role, @Param("excludedId") Long excludedId);
}
