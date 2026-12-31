package com.roost.dto;

import com.roost.model.MembershipRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for inviting someone to an organisation.
 *
 * @param phone the number to invite
 * @param role  what they will be
 */
public record InviteMemberRequestDto(
        @NotBlank(message = "Phone number is required")
        @Size(max = 30, message = "Phone number is too long")
        String phone,

        @NotNull(message = "Role is required")
        MembershipRole role) {
}
