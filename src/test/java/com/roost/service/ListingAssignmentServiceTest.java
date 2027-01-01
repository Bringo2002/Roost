package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationMembership;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.OrganisationAuditEventRepository;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.OrganisationRepository;
import com.roost.repository.PropertyAssignmentRepository;
import com.roost.repository.PropertyRepository;
import com.roost.service.AuthorizationService.Decision;
import com.roost.service.AuthorizationService.Denial;
import com.roost.service.AuthorizationService.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Contact rules for an organisation's listing. */
@ExtendWith(MockitoExtension.class)
class ListingAssignmentServiceTest {

    @Mock private PropertyRepository properties;
    @Mock private PropertyAssignmentRepository assignments;
    @Mock private OrganisationRepository organisations;
    @Mock private OrganisationMembershipRepository memberships;
    @Mock private OrganisationAuditEventRepository audit;
    @Mock private AuthorizationService authorization;

    @InjectMocks
    private ListingAssignmentService service;

    private User admin;
    private User staff;
    private Organisation acme;
    private Property flat;

    @BeforeEach
    void setUp() {
        admin = user(1);
        staff = user(2);
        acme = mock(Organisation.class);
        lenient().when(acme.getId()).thenReturn(5L);
        flat = new Property();
        flat.setPublisher(acme, admin);
        when(properties.findById(9L)).thenReturn(Optional.of(flat));
    }

    private static User user(long id) {
        User u = new User();
        u.setId(id);
        u.setRole(Role.TENANT);
        return u;
    }

    private void allowed() {
        when(organisations.findForUpdate(5L)).thenReturn(Optional.of(acme));
        when(authorization.can(any(), any(), any(Property.class)))
                .thenReturn(new Decision(Path.ORGANISATION, Denial.NONE));
    }

    private void staffIsMember() {
        when(memberships.findByOrganisation_IdAndUser_IdAndStatus(any(), any(), any())).thenReturn(Optional.of(
                new OrganisationMembership(acme, staff, MembershipRole.STAFF, MembershipStatus.ACTIVE)));
    }

    @Test
    @DisplayName("staff must be assigned to a listing before becoming its contact")
    void unassignedStaffCannotBeContact() {
        allowed();
        staffIsMember();

        ApiException refused = assertThrows(ApiException.class, () -> service.setContact(admin, 9L, 2L));

        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertEquals(admin, flat.getContactUser());
        verifyNoInteractions(audit);
    }

    @Test
    @DisplayName("an admin can be named contact without an assignment, and it is audited")
    void adminCanBeContact() {
        allowed();
        when(memberships.findByOrganisation_IdAndUser_IdAndStatus(any(), any(), any())).thenReturn(Optional.of(
                new OrganisationMembership(acme, staff, MembershipRole.ORG_ADMIN, MembershipStatus.ACTIVE)));

        service.setContact(admin, 9L, 2L);

        assertEquals(staff, flat.getContactUser());
        verify(audit).save(any());
    }

    @Test
    @DisplayName("an individual landlord's listing is not found here")
    void individualListingIsNotFound() {
        flat.setPublisher(null, null);

        ApiException refused = assertThrows(ApiException.class, () -> service.setContact(admin, 9L, 2L));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatus());
    }
}
