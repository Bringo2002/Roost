package com.roost.dto;

import com.roost.model.OrganisationMembership;
import org.springframework.data.domain.Slice;

import java.util.List;

/** One page of an organisation's members and open invitations. */
public record MemberPageDto(List<MemberDto> items, int page, int size, boolean hasNext) {

    /**
     * @param result a page of memberships
     * @return the page as the app reads it
     */
    public static MemberPageDto from(Slice<OrganisationMembership> result) {
        return new MemberPageDto(result.getContent().stream().map(MemberDto::from).toList(),
                result.getNumber(), result.getSize(), result.hasNext());
    }
}
