package com.roost.config;

import com.roost.controller.OrganisationController;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.OrganisationRepository;
import com.roost.service.OrganisationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The organisation endpoints exist only when they are switched on. */
class OrganisationFeatureSwitchTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(OrganisationService.class, OrganisationController.class)
            .withBean(OrganisationRepository.class, () -> mock(OrganisationRepository.class))
            .withBean(OrganisationMembershipRepository.class,
                    () -> mock(OrganisationMembershipRepository.class));

    @Test
    void organisations_areOffByDefault() {
        runner.run(context -> assertThat(context)
                .doesNotHaveBean(OrganisationController.class)
                .doesNotHaveBean(OrganisationService.class));
    }

    @Test
    void organisations_canBeSwitchedOn() {
        runner.withPropertyValues("roost.organisations.enabled=true")
                .run(context -> assertThat(context)
                        .hasSingleBean(OrganisationController.class)
                        .hasSingleBean(OrganisationService.class));
    }
}
