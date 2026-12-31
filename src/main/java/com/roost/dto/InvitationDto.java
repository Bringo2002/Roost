package com.roost.dto;

import com.roost.model.MembershipRole;
import com.roost.model.OrganisationMembership;

import java.time.LocalDateTime;

/** An open invitation, as the invited person sees it. */
public record InvitationDto(Long id, Long organisationId, String organisationName, MembershipRole role,
                            LocalDateTime expiresAt) {

    /**
     * @param m the invitation, organisation loaded
     * @return what the invited person sees
     */
    public static InvitationDto from(OrganisationMembership m) {
        return new InvitationDto(m.getId(), m.getOrganisation().getId(), m.getOrganisation().getDisplayName(),
                m.getRole(), m.getExpiresAt());
    }
}
