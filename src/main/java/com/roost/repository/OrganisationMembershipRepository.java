package com.roost.repository;

import com.roost.model.MembershipStatus;
import com.roost.model.OrganisationMembership;
import com.roost.model.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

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
}
