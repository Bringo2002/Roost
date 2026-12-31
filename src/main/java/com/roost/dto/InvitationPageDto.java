package com.roost.dto;

import com.roost.model.OrganisationMembership;
import org.springframework.data.domain.Slice;

import java.util.List;

/** One page of invitations to the signed-in person. */
public record InvitationPageDto(List<InvitationDto> items, int page, int size, boolean hasNext) {

    /**
     * @param result a page of invitations
     * @return the page as the app reads it
     */
    public static InvitationPageDto from(Slice<OrganisationMembership> result) {
        return new InvitationPageDto(result.getContent().stream().map(InvitationDto::from).toList(),
                result.getNumber(), result.getSize(), result.hasNext());
    }
}
