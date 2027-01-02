package com.roost.controller;

import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.PropertyAssignmentRepository;
import com.roost.service.AuthorizationService;

import static org.mockito.Mockito.mock;

/**
 * Builds the {@link AuthorizationService} that controller tests hand to
 * {@link PropertyController}. It is the real service, so these tests keep
 * checking the rules that used to sit inline in the controller. Its
 * repositories are mocks because the individual-landlord and admin paths
 * never read them.
 */
final class PropertyControllerTestSupport {

    private PropertyControllerTestSupport() {
    }

    /** @return a real authorisation service over mocked membership and assignment repositories */
    static AuthorizationService authorization() {
        return new AuthorizationService(
                mock(OrganisationMembershipRepository.class), mock(PropertyAssignmentRepository.class));
    }
}
