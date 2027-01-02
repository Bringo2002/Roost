package com.roost.service;

import com.roost.model.IdentityStatus;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationMembership;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.service.AuthorizationService.Action;
import com.roost.service.AuthorizationService.Denial;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Listing rules match today's controller; member rules match the matrix. */
class AuthorizationServiceTest {

    private final OrganisationMembershipRepository memberships = mock(OrganisationMembershipRepository.class);
    private final AuthorizationService authorization = new AuthorizationService(memberships,
            mock(com.roost.repository.PropertyAssignmentRepository.class));

    private static User user(long id, Role role) {
        User u = new User();
        u.setId(id);
        u.setRole(role);
        return u;
    }

    private boolean allowed(User user, Action action, Property listing) {
        return authorization.can(user, action, listing).allowed();
    }

    @Test
    @DisplayName("only the owning landlord edits and publishes; an admin may also delete")
    void listingRules() {
        Property listing = new Property();
        listing.setOwner(user(1, Role.LANDLORD));
        for (Action action : new Action[]{Action.EDIT_LISTING, Action.PUBLISH_LISTING, Action.DELETE_LISTING}) {
            assertTrue(allowed(user(1, Role.LANDLORD), action, listing));
            assertFalse(allowed(user(1, Role.TENANT), action, listing));
            assertFalse(allowed(user(2, Role.LANDLORD), action, listing));
            assertFalse(allowed(user(2, Role.LANDLORD), action, new Property()));
            assertEquals(action == Action.DELETE_LISTING, allowed(user(3, Role.ADMIN), action, listing));
        }
    }

    @Test
    @DisplayName("confirming availability and verifying the location follow the same owner rule")
    void ownerOnlyActions() {
        Property listing = new Property();
        listing.setOwner(user(1, Role.LANDLORD));
        for (Action action : new Action[]{Action.CONFIRM_AVAILABILITY, Action.VERIFY_LOCATION}) {
            assertTrue(allowed(user(1, Role.LANDLORD), action, listing));
            assertFalse(allowed(user(1, Role.TENANT), action, listing));
            assertFalse(allowed(user(2, Role.LANDLORD), action, listing));
            assertFalse(allowed(user(3, Role.ADMIN), action, listing));
        }
    }

    @Test
    @DisplayName("a listing with no owner can be deleted only by an admin")
    void ownerlessListing() {
        Property seeded = new Property();
        for (Action action : new Action[]{Action.EDIT_LISTING, Action.PUBLISH_LISTING,
                Action.CONFIRM_AVAILABILITY, Action.VERIFY_LOCATION}) {
            assertFalse(allowed(user(1, Role.LANDLORD), action, seeded));
            assertFalse(allowed(user(3, Role.ADMIN), action, seeded));
        }
        assertFalse(allowed(user(1, Role.LANDLORD), Action.DELETE_LISTING, seeded));
        assertTrue(allowed(user(3, Role.ADMIN), Action.DELETE_LISTING, seeded));
    }

    @Test
    @DisplayName("the decision names the path: the owner is individual, an admin delete is admin")
    void decisionPath() {
        Property listing = new Property();
        listing.setOwner(user(1, Role.LANDLORD));
        assertEquals(AuthorizationService.Path.INDIVIDUAL,
                authorization.can(user(1, Role.LANDLORD), Action.DELETE_LISTING, listing).path());
        assertEquals(AuthorizationService.Path.ADMIN,
                authorization.can(user(3, Role.ADMIN), Action.DELETE_LISTING, listing).path());
        assertEquals(AuthorizationService.Path.NONE,
                authorization.can(user(2, Role.LANDLORD), Action.DELETE_LISTING, listing).path());
    }

    private Denial denial(User user, Action action, MembershipRole role) {
        User creator = user(9, Role.TENANT);
        Organisation organisation = new Organisation("Acme", "Acme", null, null, creator);
        when(memberships.findByOrganisation_IdAndUserAndStatus(any(), any(), any())).thenReturn(
                role == null ? Optional.empty() : Optional.of(new OrganisationMembership(
                        organisation, user, role, MembershipStatus.ACTIVE)));
        return authorization.can(user, action, organisation).denial();
    }

    @Test
    @DisplayName("member changes need an org admin with a verified identity")
    void memberRules() {
        User person = user(1, Role.TENANT);
        assertEquals(Denial.NOT_A_MEMBER, denial(person, Action.INVITE_MEMBER, null));
        assertEquals(Denial.NOT_PERMITTED, denial(person, Action.INVITE_MEMBER, MembershipRole.MANAGER));
        assertEquals(Denial.IDENTITY_NOT_VERIFIED, denial(person, Action.INVITE_MEMBER, MembershipRole.ORG_ADMIN));
        assertEquals(Denial.NONE, denial(person, Action.VIEW_MEMBERS, MembershipRole.ORG_ADMIN));
        person.setIdentityStatus(IdentityStatus.VERIFIED);
        assertEquals(Denial.NONE, denial(person, Action.REMOVE_MEMBER, MembershipRole.ORG_ADMIN));
    }
}
