package com.roost.dto;

import com.roost.model.MembershipRole;
import com.roost.model.Organisation;
import com.roost.model.OrganisationMembership;
import com.roost.model.OrganisationStatus;

import java.time.LocalDateTime;

/**
 * An organisation as one of its members sees it.
 *
 * @param myRole the signed-in person's role in it
 */
public record OrganisationDto(Long id, String legalName, String displayName, String registrationNumber,
                              String registeredCountry, OrganisationStatus status, String statusReason,
                              MembershipRole myRole, LocalDateTime createdAt) {

    /**
     * @param membership the signed-in person's membership, organisation loaded
     * @return the organisation as that person sees it
     */
    public static OrganisationDto from(OrganisationMembership membership) {
        Organisation o = membership.getOrganisation();
        return new OrganisationDto(o.getId(), o.getLegalName(), o.getDisplayName(), o.getRegistrationNumber(),
                o.getRegisteredCountry(), o.getStatus(), o.getStatusReason(),
                membership.getRole(), o.getCreatedAt());
    }
}
