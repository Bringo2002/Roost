package com.roost.dto;

import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.OrganisationMembership;

import java.time.LocalDateTime;

/** A member or open invitation, as an organisation admin sees it. */
public record MemberDto(Long id, Long userId, String name, MembershipRole role, MembershipStatus status,
                        String invitedPhone, LocalDateTime expiresAt) {

    /**
     * @param m the membership, user loaded if it has one
     * @return the row an admin sees
     */
    public static MemberDto from(OrganisationMembership m) {
        return new MemberDto(m.getId(),
                m.getUser() == null ? null : m.getUser().getId(),
                m.getUser() == null ? null : m.getUser().getName(),
                m.getRole(), m.getStatus(), m.getInvitedPhone(), m.getExpiresAt());
    }
}
