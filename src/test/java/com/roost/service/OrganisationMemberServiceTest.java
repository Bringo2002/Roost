package com.roost.service;

import com.roost.dto.InviteMemberRequestDto;
import com.roost.exception.ApiException;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationMembership;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.OrganisationAuditEventRepository;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.OrganisationRepository;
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

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Invitation and removal rules. */
@ExtendWith(MockitoExtension.class)
class OrganisationMemberServiceTest {

    @Mock private OrganisationRepository organisations;
    @Mock private OrganisationMembershipRepository memberships;
    @Mock private OrganisationAuditEventRepository audit;
    @Mock private AuthorizationService authorization;
    @Mock private com.roost.repository.PropertyRepository properties;
    @Mock private com.roost.repository.PropertyAssignmentRepository assignments;

    @InjectMocks
    private OrganisationMemberService service;

    private User me;
    private Organisation acme;

    @BeforeEach
    void setUp() {
        me = new User();
        me.setId(1L);
        me.setRole(Role.TENANT);
        me.setPhone("0712345678");
        acme = new Organisation("Acme", "Acme", null, null, me);
    }

    private void adminOfAcme() {
        when(organisations.findForUpdate(5L)).thenReturn(Optional.of(acme));
        when(authorization.can(any(), any(), any(Organisation.class)))
                .thenReturn(new Decision(Path.ORGANISATION, Denial.NONE));
    }

    private OrganisationMembership invitation(String phone, LocalDateTime expiresAt) {
        return OrganisationMembership.invitation(
                acme, phone, MembershipRole.STAFF, me, LocalDateTime.now(), expiresAt);
    }

    @Test
    @DisplayName("an invitation stores the number in one form and is audited")
    void inviteNormalisesTheNumber() {
        adminOfAcme();
        when(memberships.save(any())).thenAnswer(returnsFirstArg());

        var result = service.invite(me, 5L, new InviteMemberRequestDto("0700 000 001", MembershipRole.STAFF));

        assertEquals("+254700000001", result.invitedPhone());
        assertEquals(MembershipStatus.INVITED, result.status());
        verify(audit).save(any());
    }

    @Test
    @DisplayName("an unverified number cannot accept anything")
    void unverifiedPhoneCannotAccept() {
        ApiException refused = assertThrows(ApiException.class, () -> service.accept(me, 3L));

        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        verifyNoInteractions(memberships);
    }

    @Test
    @DisplayName("an invitation to another number is not found")
    void anotherNumbersInvitationIsHidden() {
        me.setPhoneVerified(true);
        when(memberships.findForUpdate(3L))
                .thenReturn(Optional.of(invitation("+254700000001", LocalDateTime.now().plusDays(1))));

        ApiException refused = assertThrows(ApiException.class, () -> service.accept(me, 3L));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatus());
    }

    @Test
    @DisplayName("the invited, verified number joins")
    void invitedNumberJoins() {
        me.setPhoneVerified(true);
        when(memberships.findForUpdate(3L))
                .thenReturn(Optional.of(invitation("+254712345678", LocalDateTime.now().plusDays(1))));

        assertEquals(MembershipStatus.ACTIVE, service.accept(me, 3L).status());
        verify(audit).save(any());
    }

    @Test
    @DisplayName("an expired invitation cannot be accepted")
    void expiredInvitationIsRefused() {
        me.setPhoneVerified(true);
        when(memberships.findForUpdate(3L))
                .thenReturn(Optional.of(invitation("+254712345678", LocalDateTime.now().minusDays(1))));

        ApiException refused = assertThrows(ApiException.class, () -> service.accept(me, 3L));

        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
    }

    @Test
    @DisplayName("a listing's contact cannot be removed")
    void contactCannotBeRemoved() {
        adminOfAcme();
        OrganisationMembership member = new OrganisationMembership(
                org.mockito.Mockito.mock(Organisation.class), me, MembershipRole.STAFF, MembershipStatus.ACTIVE);
        when(member.getOrganisation().getId()).thenReturn(5L);
        when(memberships.findForUpdate(3L)).thenReturn(Optional.of(member));
        when(properties.existsByPublisherOrganisation_IdAndContactUser(5L, me)).thenReturn(true);

        ApiException refused = assertThrows(ApiException.class, () -> service.remove(me, 5L, 3L));

        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertEquals(MembershipStatus.ACTIVE, member.getStatus());
    }
}
