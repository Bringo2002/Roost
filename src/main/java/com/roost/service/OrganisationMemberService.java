package com.roost.service;

import com.roost.dto.InvitationPageDto;
import com.roost.dto.InviteMemberRequestDto;
import com.roost.dto.MemberDto;
import com.roost.dto.MemberPageDto;
import com.roost.model.AssignmentStatus;
import com.roost.exception.ApiException;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationAuditEvent;
import com.roost.model.OrganisationMembership;
import com.roost.model.OrganisationStatus;
import com.roost.model.User;
import com.roost.repository.OrganisationAuditEventRepository;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.OrganisationRepository;
import com.roost.repository.PropertyAssignmentRepository;
import com.roost.repository.PropertyRepository;
import com.roost.service.AuthorizationService.Action;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Inviting, accepting, listing and removing members. Every change is written
 * to the organisation audit log in the same transaction.
 */
@Service
@ConditionalOnProperty(name = "roost.organisations.enabled", havingValue = "true")
public class OrganisationMemberService {

    /** How long an invitation can be accepted. */
    static final int INVITATION_DAYS = 14;

    private final OrganisationRepository organisations;
    private final OrganisationMembershipRepository memberships;
    private final OrganisationAuditEventRepository audit;
    private final AuthorizationService authorization;
    private final PropertyRepository properties;
    private final PropertyAssignmentRepository assignments;

    public OrganisationMemberService(OrganisationRepository organisations,
                                     OrganisationMembershipRepository memberships,
                                     OrganisationAuditEventRepository audit,
                                     AuthorizationService authorization,
                                     PropertyRepository properties,
                                     PropertyAssignmentRepository assignments) {
        this.organisations = organisations;
        this.memberships = memberships;
        this.audit = audit;
        this.authorization = authorization;
        this.properties = properties;
        this.assignments = assignments;
    }

    /**
     * Invites a phone number. An expired invitation to it is replaced.
     *
     * @param user           the organisation admin
     * @param organisationId the organisation
     * @param request        number and role
     * @return the invitation
     * @throws ApiException 400 for a bad number, 409 if it is already invited
     */
    @Transactional
    public MemberDto invite(User user, Long organisationId, InviteMemberRequestDto request) {
        Organisation organisation = organisations.findForUpdate(organisationId)
                .orElseThrow(OrganisationMemberService::noOrganisation);
        require(user, Action.INVITE_MEMBER, organisation);
        String phone = PhoneNumbers.e164(request.phone());
        if (phone == null) throw ApiException.badRequest("Enter a valid phone number");

        LocalDateTime now = LocalDateTime.now();
        memberships.findByOrganisation_IdAndInvitedPhoneAndStatus(organisationId, phone, MembershipStatus.INVITED)
                .ifPresent(old -> {
                    if (old.getExpiresAt().isAfter(now)) {
                        throw ApiException.conflict("That number already has an invitation");
                    }
                    old.end(user, "Expired", now);
                    // Written first: the unique index allows one open invitation per number.
                    memberships.saveAndFlush(old);
                });

        OrganisationMembership invitation = memberships.save(OrganisationMembership.invitation(
                organisation, phone, request.role(), user, now, now.plusDays(INVITATION_DAYS)));
        record(organisationId, user, "MEMBER_INVITED", invitation);
        return MemberDto.from(invitation);
    }

    /**
     * @param user           the organisation admin
     * @param organisationId the organisation
     * @param pageable       page and order
     * @return members and open invitations
     */
    @Transactional(readOnly = true)
    public MemberPageDto members(User user, Long organisationId, Pageable pageable) {
        Organisation organisation = organisations.findById(organisationId)
                .orElseThrow(OrganisationMemberService::noOrganisation);
        require(user, Action.VIEW_MEMBERS, organisation);
        return MemberPageDto.from(memberships.findByOrganisation_IdAndStatusNot(
                organisationId, MembershipStatus.REMOVED, pageable));
    }

    /**
     * @param user     the signed-in person
     * @param pageable page and order
     * @return open invitations to their verified number; none if it is unverified
     */
    @Transactional(readOnly = true)
    public InvitationPageDto myInvitations(User user, Pageable pageable) {
        String phone = provenPhone(user);
        if (phone == null) {
            return InvitationPageDto.from(new SliceImpl<>(List.of(), pageable, false));
        }
        return InvitationPageDto.from(memberships.findByInvitedPhoneAndStatusAndExpiresAtAfter(
                phone, MembershipStatus.INVITED, LocalDateTime.now(), pageable));
    }

    /**
     * Accepts an invitation sent to the caller's verified number.
     *
     * @param user         the signed-in person
     * @param invitationId the invitation
     * @return their new membership
     * @throws ApiException 403 without a verified number; 404 if the invitation
     *                      is not open or not theirs; 409 if it cannot be used
     */
    @Transactional
    public MemberDto accept(User user, Long invitationId) {
        String phone = provenPhone(user);
        if (phone == null) throw ApiException.forbidden("Verify your phone number to accept invitations");

        OrganisationMembership invitation = memberships.findForUpdate(invitationId)
                .filter(m -> m.getStatus() == MembershipStatus.INVITED && phone.equals(m.getInvitedPhone()))
                .orElseThrow(() -> ApiException.notFound("Invitation not found"));
        LocalDateTime now = LocalDateTime.now();
        if (!invitation.getExpiresAt().isAfter(now)) throw ApiException.conflict("This invitation has expired");

        Organisation organisation = invitation.getOrganisation();
        if (organisation.getStatus() == OrganisationStatus.SUSPENDED
                || organisation.getStatus() == OrganisationStatus.REVOKED) {
            throw ApiException.conflict("This organisation is not taking new members");
        }
        if (memberships.existsByOrganisation_IdAndUserAndStatusNot(
                organisation.getId(), user, MembershipStatus.REMOVED)) {
            throw ApiException.conflict("You are already a member of this organisation");
        }
        invitation.accept(user, now);
        record(organisation.getId(), user, "MEMBER_JOINED", invitation);
        return MemberDto.from(invitation);
    }

    /**
     * Removes a member or withdraws an invitation. A member's listing
     * assignments end with it.
     *
     * @param user           the organisation admin
     * @param organisationId the organisation
     * @param membershipId   the member or invitation
     * @throws ApiException 409 when it would leave no active admin, or a listing
     *                      without its contact
     */
    @Transactional
    public void remove(User user, Long organisationId, Long membershipId) {
        Organisation organisation = organisations.findForUpdate(organisationId)
                .orElseThrow(OrganisationMemberService::noOrganisation);
        require(user, Action.REMOVE_MEMBER, organisation);
        OrganisationMembership target = memberships.findForUpdate(membershipId)
                .filter(m -> m.getOrganisation().getId().equals(organisationId)
                        && m.getStatus() != MembershipStatus.REMOVED)
                .orElseThrow(() -> ApiException.notFound("Member not found"));
        if (target.getStatus() == MembershipStatus.ACTIVE && target.getRole() == MembershipRole.ORG_ADMIN
                && memberships.countByOrganisation_IdAndRoleAndStatus(
                        organisationId, MembershipRole.ORG_ADMIN, MembershipStatus.ACTIVE) <= 1) {
            throw ApiException.conflict("An organisation needs at least one admin");
        }
        String action = target.getStatus() == MembershipStatus.INVITED ? "INVITATION_WITHDRAWN" : "MEMBER_REMOVED";
        LocalDateTime now = LocalDateTime.now();
        User member = target.getUser();
        if (member != null) {
            if (properties.existsByPublisherOrganisation_IdAndContactUser(organisationId, member)) {
                throw ApiException.conflict("Choose another contact for this person's listings first");
            }
            assignments.findByOrganisation_IdAndUserAndStatus(organisationId, member, AssignmentStatus.ACTIVE)
                    .forEach(a -> a.revoke(user, "Removed from the organisation", now));
        }
        target.end(user, null, now);
        record(organisationId, user, action, target);
    }

    private void require(User user, Action action, Organisation organisation) {
        var decision = authorization.can(user, action, organisation);
        if (decision.allowed()) return;
        throw switch (decision.denial()) {
            case NOT_A_MEMBER -> noOrganisation();
            case IDENTITY_NOT_VERIFIED -> ApiException.forbidden("Verify your identity first");
            case ORGANISATION_BLOCKED -> ApiException.forbidden("This organisation is suspended");
            default -> ApiException.forbidden("Only an organisation admin can do that");
        };
    }

    /** The log cannot be erased, so it takes the role and never the phone number. */
    private void record(Long organisationId, User actor, String action, OrganisationMembership membership) {
        audit.save(new OrganisationAuditEvent(organisationId, actor.getId(), action, "MEMBERSHIP",
                membership.getId(), null, null, "{\"role\":\"" + membership.getRole().name() + "\"}"));
    }

    private static String provenPhone(User user) {
        return user.isPhoneVerified() ? PhoneNumbers.e164(user.getPhone()) : null;
    }

    private static ApiException noOrganisation() {
        return ApiException.notFound("Organisation not found");
    }
}
