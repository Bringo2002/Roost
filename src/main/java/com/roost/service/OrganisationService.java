package com.roost.service;

import com.roost.dto.CreateOrganisationRequestDto;
import com.roost.dto.OrganisationDto;
import com.roost.dto.OrganisationPageDto;
import com.roost.exception.ApiException;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationMembership;
import com.roost.model.User;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.OrganisationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

/**
 * Registering and reading organisations. Only an active member can see one.
 * Exists only when {@code roost.organisations.enabled} is true.
 */
@Service
@ConditionalOnProperty(name = "roost.organisations.enabled", havingValue = "true")
public class OrganisationService {

    private static final Logger log = LoggerFactory.getLogger(OrganisationService.class);

    /** How many organisations one person may register, as a guard against abuse. */
    static final int MAX_ORGANISATIONS_PER_USER = 5;

    private static final int MAX_DISPLAY_NAME = 120;

    private final OrganisationRepository organisations;
    private final OrganisationMembershipRepository memberships;

    public OrganisationService(OrganisationRepository organisations,
                               OrganisationMembershipRepository memberships) {
        this.organisations = organisations;
        this.memberships = memberships;
    }

    /**
     * Registers a draft organisation and makes the caller its admin.
     *
     * @param user    the signed-in person
     * @param request the validated company details
     * @return the new organisation
     * @throws ApiException 409 at the registration limit; 400 when no display
     *                      name is given and the legal name is too long to use as one
     */
    @Transactional
    public OrganisationDto create(User user, CreateOrganisationRequestDto request) {
        if (organisations.countByCreatedBy(user) >= MAX_ORGANISATIONS_PER_USER) {
            throw ApiException.conflict(
                    "You can register at most " + MAX_ORGANISATIONS_PER_USER + " organisations");
        }
        String legalName = request.legalName().trim();
        String displayName = trimToNull(request.displayName());
        if (displayName == null) {
            if (legalName.length() > MAX_DISPLAY_NAME) {
                throw ApiException.badRequest(
                        "Display name is required when the legal name is over " + MAX_DISPLAY_NAME + " characters");
            }
            displayName = legalName;
        }
        String country = trimToNull(request.registeredCountry());

        Organisation organisation = organisations.save(new Organisation(
                legalName, displayName, trimToNull(request.registrationNumber()),
                country == null ? null : country.toUpperCase(Locale.ROOT), user));
        OrganisationMembership membership = memberships.save(new OrganisationMembership(
                organisation, user, MembershipRole.ORG_ADMIN, MembershipStatus.ACTIVE));
        log.info("User {} registered organisation {}", user.getId(), organisation.getId());
        return OrganisationDto.from(membership);
    }

    /**
     * @param user     the signed-in person
     * @param pageable page and order
     * @return the organisations they are an active member of
     */
    @Transactional(readOnly = true)
    public OrganisationPageDto listMine(User user, Pageable pageable) {
        return OrganisationPageDto.from(
                memberships.findByUserAndStatus(user, MembershipStatus.ACTIVE, pageable));
    }

    /**
     * @param user           the signed-in person
     * @param organisationId the organisation wanted
     * @return the organisation
     * @throws ApiException 404 when it does not exist or they are not an active
     *                      member, so that its existence is not revealed
     */
    @Transactional(readOnly = true)
    public OrganisationDto get(User user, Long organisationId) {
        return memberships
                .findByOrganisation_IdAndUserAndStatus(organisationId, user, MembershipStatus.ACTIVE)
                .map(OrganisationDto::from)
                .orElseThrow(() -> ApiException.notFound("Organisation not found"));
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
