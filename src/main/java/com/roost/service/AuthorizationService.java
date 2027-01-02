package com.roost.service;

import com.roost.model.AssignmentStatus;
import com.roost.model.AssignmentType;
import com.roost.model.IdentityStatus;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationStatus;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.PropertyAssignmentRepository;
import org.springframework.stereotype.Service;

/**
 * The one place that answers whether a person may do something to a resource.
 * It denies by default. Its listing rules match what {@code PropertyController}
 * enforced inline before, and the controller now asks it for them.
 */
@Service
public class AuthorizationService {

    /** Things a person can ask to do. */
    public enum Action {
        EDIT_LISTING, PUBLISH_LISTING, DELETE_LISTING, CONFIRM_AVAILABILITY, VERIFY_LOCATION,
        VIEW_MEMBERS, INVITE_MEMBER, REMOVE_MEMBER,
        VIEW_ASSIGNMENTS, ASSIGN_STAFF, SET_CONTACT
    }

    /** Which kind of authority allowed it. */
    public enum Path { INDIVIDUAL, ORGANISATION, ADMIN, NONE }

    /** Why it was refused. */
    public enum Denial { NONE, NOT_PERMITTED, NOT_A_MEMBER, ORGANISATION_BLOCKED, IDENTITY_NOT_VERIFIED }

    /** The answer. */
    public record Decision(Path path, Denial denial) {
        /** @return whether the action may go ahead */
        public boolean allowed() {
            return denial == Denial.NONE;
        }
    }

    private final OrganisationMembershipRepository memberships;

    private final PropertyAssignmentRepository assignments;

    public AuthorizationService(OrganisationMembershipRepository memberships,
                                PropertyAssignmentRepository assignments) {
        this.memberships = memberships;
        this.assignments = assignments;
    }

    /**
     * @param user    who is asking
     * @param action  a listing action
     * @param listing the listing
     * @return whether they may
     */
    public Decision can(User user, Action action, Property listing) {
        if (action == Action.VIEW_ASSIGNMENTS || action == Action.ASSIGN_STAFF || action == Action.SET_CONTACT) {
            return canStaff(user, action, listing);
        }
        boolean ownsAsLandlord = user.getRole() == Role.LANDLORD && listing.getOwner() != null
                && listing.getOwner().getId().equals(user.getId());
        return switch (action) {
            case EDIT_LISTING, PUBLISH_LISTING, CONFIRM_AVAILABILITY, VERIFY_LOCATION -> ownsAsLandlord ? allow(Path.INDIVIDUAL) : deny(Denial.NOT_PERMITTED);
            case DELETE_LISTING -> ownsAsLandlord ? allow(Path.INDIVIDUAL)
                    : user.getRole() == Role.ADMIN ? allow(Path.ADMIN) : deny(Denial.NOT_PERMITTED);
            default -> deny(Denial.NOT_PERMITTED);
        };
    }

    /**
     * Member management belongs to an active organisation admin. Changing who
     * is a member also needs a verified identity. A platform admin has no path
     * here.
     *
     * @param user         who is asking
     * @param action       a member action
     * @param organisation the organisation
     * @return whether they may
     */
    public Decision can(User user, Action action, Organisation organisation) {
        if (action != Action.VIEW_MEMBERS && action != Action.INVITE_MEMBER && action != Action.REMOVE_MEMBER) {
            return deny(Denial.NOT_PERMITTED);
        }
        var membership = memberships.findByOrganisation_IdAndUserAndStatus(
                organisation.getId(), user, MembershipStatus.ACTIVE);
        if (membership.isEmpty()) return deny(Denial.NOT_A_MEMBER);
        if (!user.isEnabled() || !user.isAccountNonLocked()
                || membership.get().getRole() != MembershipRole.ORG_ADMIN) {
            return deny(Denial.NOT_PERMITTED);
        }
        if (organisation.getStatus() == OrganisationStatus.SUSPENDED
                || organisation.getStatus() == OrganisationStatus.REVOKED) {
            return deny(Denial.ORGANISATION_BLOCKED);
        }
        if (action != Action.VIEW_MEMBERS && user.getIdentityStatus() != IdentityStatus.VERIFIED) {
            return deny(Denial.IDENTITY_NOT_VERIFIED);
        }
        return allow(Path.ORGANISATION);
    }

    /**
     * Who works on an organisation's listing is decided by that organisation's
     * admins, and by a manager assigned to the listing.
     */
    private Decision canStaff(User user, Action action, Property listing) {
        Organisation publisher = listing.getPublisherOrganisation();
        if (publisher == null) return deny(Denial.NOT_A_MEMBER);
        var membership = memberships.findByOrganisation_IdAndUserAndStatus(
                publisher.getId(), user, MembershipStatus.ACTIVE);
        if (membership.isEmpty()) return deny(Denial.NOT_A_MEMBER);
        MembershipRole role = membership.get().getRole();
        boolean manages = role == MembershipRole.ORG_ADMIN
                || (role == MembershipRole.MANAGER && assignments.findByProperty_IdAndUserAndTypeAndStatus(
                        listing.getId(), user, AssignmentType.MANAGER, AssignmentStatus.ACTIVE).isPresent());
        if (!user.isEnabled() || !user.isAccountNonLocked() || !manages) return deny(Denial.NOT_PERMITTED);
        if (publisher.getStatus() == OrganisationStatus.SUSPENDED
                || publisher.getStatus() == OrganisationStatus.REVOKED) {
            return deny(Denial.ORGANISATION_BLOCKED);
        }
        if (action != Action.VIEW_ASSIGNMENTS && user.getIdentityStatus() != IdentityStatus.VERIFIED) {
            return deny(Denial.IDENTITY_NOT_VERIFIED);
        }
        return allow(Path.ORGANISATION);
    }

    private static Decision allow(Path path) {
        return new Decision(path, Denial.NONE);
    }

    private static Decision deny(Denial denial) {
        return new Decision(Path.NONE, denial);
    }
}
