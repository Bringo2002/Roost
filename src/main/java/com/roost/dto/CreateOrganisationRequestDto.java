package com.roost.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request body for registering an organisation. Only the legal name is required.
 *
 * @param legalName          registered company name
 * @param displayName        name shown to people; the legal name when blank
 * @param registrationNumber company registration number
 * @param registeredCountry  two-letter country code
 */
public record CreateOrganisationRequestDto(
        @NotBlank(message = "Legal name is required")
        @Size(max = 200, message = "Legal name cannot exceed 200 characters")
        String legalName,

        @Size(max = 120, message = "Display name cannot exceed 120 characters")
        String displayName,

        @Size(max = 100, message = "Registration number cannot exceed 100 characters")
        String registrationNumber,

        @Pattern(regexp = "^$|^[A-Za-z]{2}$", message = "Country must be a two-letter code")
        String registeredCountry) {
}
