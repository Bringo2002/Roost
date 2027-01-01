package com.roost.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Request body for naming a listing's contact.
 *
 * @param userId the new contact
 */
public record SetContactRequestDto(@NotNull(message = "userId is required") Long userId) {
}
