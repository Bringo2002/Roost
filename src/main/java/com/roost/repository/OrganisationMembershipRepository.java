package com.roost.repository;

import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.OrganisationMembership;
import com.roost.model.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

/** Who belongs to which organisation. */
@Repository
public interface OrganisationMembershipRepository extends JpaRepository<OrganisationMembership, Long> {

    /**
     * @param user     the member
     * @param status   the membership status wanted
     * @param pageable page and order
     * @return one page of that person's memberships, organisations loaded
     */
    @EntityGraph(attributePaths = "organisation")
    Slice<OrganisationMembership> findByUserAndStatus(User user, MembershipStatus status, Pageable pageable);

    /**
     * @param organisationId the organisation
     * @param user           the person asking
     * @param status         the membership status wanted
     * @return that person's membership of that organisation, organisation loaded
     */
    @EntityGraph(attributePaths = "organisation")
    Optional<OrganisationMembership> findByOrganisation_IdAndUserAndStatus(
            Long organisationId, User user, MembershipStatus status);

    /**
     * @param phone    a verified number in E.164 form
     * @param status   normally {@code INVITED}
     * @param now      invitations expiring at or before this are left out
     * @param pageable page and order
     * @return one page of invitations to that number, organisations loaded
     */
    @EntityGraph(attributePaths = "organisation")
    Slice<OrganisationMembership> findByInvitedPhoneAndStatusAndExpiresAtAfter(
            String phone, MembershipStatus status, LocalDateTime now, Pageable pageable);

    /**
     * @param organisationId the organisation
     * @param phone          an invited number in E.164 form
     * @param status         normally {@code INVITED}
     * @return the invitation, expired or not
     */
    Optional<OrganisationMembership> findByOrganisation_IdAndInvitedPhoneAndStatus(
            Long organisationId, String phone, MembershipStatus status);

    /**
     * @param organisationId the organisation
     * @param excluded       the status to leave out
     * @param pageable       page and order
     * @return one page of members and invitations, users loaded
     */
    @EntityGraph(attributePaths = "user")
    Slice<OrganisationMembership> findByOrganisation_IdAndStatusNot(
            Long organisationId, MembershipStatus excluded, Pageable pageable);

    /**
     * @param id             the membership
     * @param organisationId the organisation it must belong to
     * @return the membership, only if it is that organisation's
     */
    Optional<OrganisationMembership> findByIdAndOrganisation_Id(Long id, Long organisationId);

    /**
     * @param organisationId the organisation
     * @param role           the role to count
     * @param status         the status to count
     * @return how many memberships match
     */
    long countByOrganisation_IdAndRoleAndStatus(Long organisationId, MembershipRole role, MembershipStatus status);

    /**
     * Locks the row, so an invitation cannot be accepted and withdrawn at once.
     *
     * @param id the membership
     * @return the membership
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from OrganisationMembership m where m.id = :id")
    Optional<OrganisationMembership> findForUpdate(@Param("id") Long id);

    /**
     * @param organisationId the organisation
     * @param user           the person
     * @param excluded       the status to ignore, normally {@code REMOVED}
     * @return whether that person already has a membership
     */
    boolean existsByOrganisation_IdAndUserAndStatusNot(Long organisationId, User user, MembershipStatus excluded);

    /**
     * @param organisationId the organisation
     * @param userId         the person
     * @param status         the membership status wanted
     * @return that person's membership, user loaded
     */
    @EntityGraph(attributePaths = "user")
    Optional<OrganisationMembership> findByOrganisation_IdAndUser_IdAndStatus(
            Long organisationId, Long userId, MembershipStatus status);
}
