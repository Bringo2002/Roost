package com.roost.dto;

import com.roost.model.OrganisationMembership;
import org.springframework.data.domain.Slice;

import java.util.List;

/** One page of the signed-in person's organisations. */
public record OrganisationPageDto(List<OrganisationDto> items, int page, int size, boolean hasNext) {

    /**
     * @param result a page of the person's memberships
     * @return the page as the app reads it
     */
    public static OrganisationPageDto from(Slice<OrganisationMembership> result) {
        return new OrganisationPageDto(result.getContent().stream().map(OrganisationDto::from).toList(),
                result.getNumber(), result.getSize(), result.hasNext());
    }
}
