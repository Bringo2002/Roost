package com.roost.dto;

import com.roost.model.PropertyAssignment;
import org.springframework.data.domain.Slice;

import java.util.List;

/** One page of a listing's assignments. */
public record AssignmentPageDto(List<AssignmentDto> items, int page, int size, boolean hasNext) {

    /**
     * @param result a page of assignments
     * @return the page as the app reads it
     */
    public static AssignmentPageDto from(Slice<PropertyAssignment> result) {
        return new AssignmentPageDto(result.getContent().stream().map(AssignmentDto::from).toList(),
                result.getNumber(), result.getSize(), result.hasNext());
    }
}
