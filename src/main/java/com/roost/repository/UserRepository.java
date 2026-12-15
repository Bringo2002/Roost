package com.roost.repository;

import com.roost.model.IdentityStatus;
import com.roost.model.Role;
import com.roost.model.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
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
     * An FCM token identifies one physical install, so it may belong to one
     * account at a time. Called when a token is registered, so that a device
     * that was previously signed in as someone else stops receiving that
     * person's pushes.
     *
     * @param token the token being registered
     * @param userId the account that now owns it, which is left alone
     * @return how many other accounts had it cleared
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update User u set u.deviceToken = null where u.deviceToken = :token and u.id <> :userId")
    int clearDeviceTokenFromOtherUsers(@Param("token") String token, @Param("userId") Long userId);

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

    /**
     * Finds accounts for the admin console by a piece of the name or email.
     *
     * <p>{@code pattern} is a ready-made SQL {@code LIKE} pattern, <em>lower-cased</em>,
     * in which {@code !} escapes a literal {@code %}, {@code _} or {@code !}. The
     * caller builds it from the admin's text, so what the admin typed is matched
     * literally. It is never null: use {@code "%"} to match everyone. There is
     * deliberately no nullable parameter here, because PostgreSQL cannot infer the
     * type of a null bind parameter. The caller chooses the order through the
     * {@link Pageable}'s sort.
     *
     * @param pattern a lower-cased LIKE pattern using {@code !} as its escape character
     * @param role only accounts with this role, or null for every role
     * @param pageable the page and sort to return
     * @return one page of matching accounts
     */
    default Page<User> search(String pattern, Role role, Pageable pageable) {
        return role == null ? searchAnyRole(pattern, pageable) : searchByRole(role, pattern, pageable);
    }

    /**
     * @param pattern a lower-cased LIKE pattern using {@code !} as its escape character
     * @param pageable the page and sort to return
     * @return one page of accounts whose name or email matches, whatever their role
     * @see #search
     */
    @Query("""
            select u from User u
            where lower(u.name) like :pattern escape '!'
               or lower(u.email) like :pattern escape '!'
            """)
    Page<User> searchAnyRole(@Param("pattern") String pattern, Pageable pageable);

    /**
     * @param role the role to keep
     * @param pattern a lower-cased LIKE pattern using {@code !} as its escape character
     * @param pageable the page and sort to return
     * @return one page of accounts with that role whose name or email matches
     * @see #search
     */
    @Query("""
            select u from User u
            where u.role = :role
              and (lower(u.name) like :pattern escape '!'
                or lower(u.email) like :pattern escape '!')
            """)
    Page<User> searchByRole(@Param("role") Role role, @Param("pattern") String pattern, Pageable pageable);
}
