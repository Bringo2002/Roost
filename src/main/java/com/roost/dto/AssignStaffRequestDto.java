package com.roost.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request body for assigning one member to one or more listings.
 *
 * @param userId      the member
 * @param propertyIds the listings
 */
public record AssignStaffRequestDto(
        @NotNull(message = "userId is required")
        Long userId,

        @NotEmpty(message = "Choose at least one listing")
        @Size(max = 50, message = "Choose at most 50 listings at a time")
        List<@NotNull Long> propertyIds) {
}
