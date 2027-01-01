package com.roost.service;

import com.roost.dto.AssignStaffRequestDto;
import com.roost.dto.AssignmentDto;
import com.roost.dto.AssignmentPageDto;
import com.roost.exception.ApiException;
import com.roost.model.AssignmentStatus;
import com.roost.model.AssignmentType;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationAuditEvent;
import com.roost.model.OrganisationMembership;
import com.roost.model.Property;
import com.roost.model.PropertyAssignment;
import com.roost.model.User;
import com.roost.repository.OrganisationAuditEventRepository;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.OrganisationRepository;
import com.roost.repository.PropertyAssignmentRepository;
import com.roost.repository.PropertyRepository;
import com.roost.service.AuthorizationService.Action;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Who works on an organisation's listing, and who its named contact is. Every
 * change locks the organisation, so it cannot cross a member being removed,
 * and is written to the organisation audit log.
 */
@Service
@ConditionalOnProperty(name = "roost.organisations.enabled", havingValue = "true")
public class ListingAssignmentService {

    private final PropertyRepository properties;
    private final PropertyAssignmentRepository assignments;
    private final OrganisationRepository organisations;
    private final OrganisationMembershipRepository memberships;
    private final OrganisationAuditEventRepository audit;
    private final AuthorizationService authorization;

    public ListingAssignmentService(PropertyRepository properties,
                                    PropertyAssignmentRepository assignments,
                                    OrganisationRepository organisations,
                                    OrganisationMembershipRepository memberships,
                                    OrganisationAuditEventRepository audit,
                                    AuthorizationService authorization) {
        this.properties = properties;
        this.assignments = assignments;
        this.organisations = organisations;
        this.memberships = memberships;
        this.audit = audit;
        this.authorization = authorization;
    }

    /**
     * Assigns a member to listings, all or none. A listing they already manage
     * is left as it is.
     *
     * @param user           an organisation admin, or a manager of every listing named
     * @param organisationId the publishing organisation
     * @param request        the member and the listings
     * @return their assignment on each listing
     * @throws ApiException 404 for a listing or member that is not the organisation's
     */
    @Transactional
    public List<AssignmentDto> assign(User user, Long organisationId, AssignStaffRequestDto request) {
        Organisation organisation = lock(organisationId);
        List<Property> listings = request.propertyIds().stream().distinct().map(id -> {
            Property listing = listing(id);
            if (listing.getPublisherOrganisation() == null
                    || !organisationId.equals(listing.getPublisherOrganisation().getId())) {
                throw noListing();
            }
            require(user, Action.ASSIGN_STAFF, listing);
            return listing;
        }).toList();
        User member = activeMember(organisationId, request.userId()).getUser();

        LocalDateTime now = LocalDateTime.now();
        return listings.stream().map(listing -> AssignmentDto.from(assignments
                .findByProperty_IdAndUserAndTypeAndStatus(
                        listing.getId(), member, AssignmentType.MANAGER, AssignmentStatus.ACTIVE)
                .orElseGet(() -> {
                    PropertyAssignment granted = assignments.save(PropertyAssignment.grant(
                            listing, organisation, member, AssignmentType.MANAGER, user, now));
                    record(organisationId, user, "ASSIGNMENT_GRANTED", "ASSIGNMENT", granted.getId(),
                            null, userState(member.getId()));
                    return granted;
                }))).toList();
    }

    /**
     * @param user       someone who manages the listing
     * @param propertyId the listing
     * @param pageable   page and order
     * @return its active assignments
     */
    @Transactional(readOnly = true)
    public AssignmentPageDto list(User user, Long propertyId, Pageable pageable) {
        require(user, Action.VIEW_ASSIGNMENTS, listing(propertyId));
        return AssignmentPageDto.from(
                assignments.findByProperty_IdAndStatus(propertyId, AssignmentStatus.ACTIVE, pageable));
    }

    /**
     * @param user         someone who manages the listing
     * @param propertyId   the listing
     * @param assignmentId the assignment to end
     * @throws ApiException 409 when it would leave the contact without access
     */
    @Transactional
    public void revoke(User user, Long propertyId, Long assignmentId) {
        Property listing = listing(propertyId);
        Long organisationId = publisherId(listing);
        lock(organisationId);
        require(user, Action.ASSIGN_STAFF, listing);
        PropertyAssignment assignment = assignments.findById(assignmentId)
                .filter(a -> a.getProperty().getId().equals(propertyId) && a.getStatus() == AssignmentStatus.ACTIVE)
                .orElseThrow(() -> ApiException.notFound("Assignment not found"));
        User assignee = assignment.getUser();
        // An admin keeps access to every listing, so may stay its contact.
        if (listing.getContactUser() != null && listing.getContactUser().getId().equals(assignee.getId())
                && activeMember(organisationId, assignee.getId()).getRole() != MembershipRole.ORG_ADMIN) {
            throw ApiException.conflict("Choose another contact for this listing first");
        }
        assignment.revoke(user, null, LocalDateTime.now());
        record(organisationId, user, "ASSIGNMENT_REVOKED", "ASSIGNMENT", assignmentId,
                userState(assignee.getId()), null);
    }

    /**
     * Names the listing's contact: an organisation admin, or a member assigned
     * to the listing.
     *
     * @param user       someone who manages the listing
     * @param propertyId the listing
     * @param contactId  the new contact
     * @throws ApiException 409 when that person has no access to the listing
     */
    @Transactional
    public void setContact(User user, Long propertyId, Long contactId) {
        Property listing = listing(propertyId);
        Long organisationId = publisherId(listing);
        Organisation organisation = lock(organisationId);
        require(user, Action.SET_CONTACT, listing);
        OrganisationMembership member = activeMember(organisationId, contactId);
        User contact = member.getUser();
        if (member.getRole() != MembershipRole.ORG_ADMIN && assignments.findByProperty_IdAndUserAndTypeAndStatus(
                propertyId, contact, AssignmentType.MANAGER, AssignmentStatus.ACTIVE).isEmpty()) {
            throw ApiException.conflict("Assign this person to the listing first");
        }
        Long previous = listing.getContactUser().getId();
        if (previous.equals(contactId)) return;
        listing.setPublisher(organisation, contact);
        record(organisationId, user, "CONTACT_CHANGED", "LISTING", propertyId,
                userState(previous), userState(contactId));
    }

    private Property listing(Long id) {
        return properties.findById(id).orElseThrow(ListingAssignmentService::noListing);
    }

    private static Long publisherId(Property listing) {
        if (listing.getPublisherOrganisation() == null) throw noListing();
        return listing.getPublisherOrganisation().getId();
    }

    private Organisation lock(Long organisationId) {
        return organisations.findForUpdate(organisationId).orElseThrow(ListingAssignmentService::noListing);
    }

    private OrganisationMembership activeMember(Long organisationId, Long userId) {
        return memberships.findByOrganisation_IdAndUser_IdAndStatus(organisationId, userId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> ApiException.notFound("Member not found"));
    }

    private void require(User user, Action action, Property listing) {
        var decision = authorization.can(user, action, listing);
        if (decision.allowed()) return;
        throw switch (decision.denial()) {
            case NOT_A_MEMBER -> noListing();
            case IDENTITY_NOT_VERIFIED -> ApiException.forbidden("Verify your identity first");
            case ORGANISATION_BLOCKED -> ApiException.forbidden("This organisation is suspended");
            default -> ApiException.forbidden("You do not manage this listing");
        };
    }

    private void record(Long organisationId, User actor, String action, String targetType, Long targetId,
                        String before, String after) {
        audit.save(new OrganisationAuditEvent(
                organisationId, actor.getId(), action, targetType, targetId, null, before, after));
    }

    private static String userState(Long userId) {
        return "{\"userId\":" + userId + "}";
    }

    private static ApiException noListing() {
        return ApiException.notFound("Listing not found");
    }
}
