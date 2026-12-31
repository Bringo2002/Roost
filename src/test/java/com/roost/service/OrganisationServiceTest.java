package com.roost.service;

import com.roost.dto.CreateOrganisationRequestDto;
import com.roost.dto.OrganisationDto;
import com.roost.exception.ApiException;
import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.OrganisationMembership;
import com.roost.model.OrganisationStatus;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.OrganisationMembershipRepository;
import com.roost.repository.OrganisationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Business rules for registering and reading organisations. */
@ExtendWith(MockitoExtension.class)
class OrganisationServiceTest {

    @Mock private OrganisationRepository organisations;
    @Mock private OrganisationMembershipRepository memberships;

    @InjectMocks
    private OrganisationService service;

    private User me;

    @BeforeEach
    void setUp() {
        me = new User();
        me.setId(1L);
        me.setRole(Role.TENANT);
    }

    private void savesSucceed() {
        when(organisations.save(any())).thenAnswer(returnsFirstArg());
        when(memberships.save(any())).thenAnswer(returnsFirstArg());
    }

    private static CreateOrganisationRequestDto request(String legalName, String displayName) {
        return new CreateOrganisationRequestDto(legalName, displayName, " ", "ke");
    }

    @Test
    @DisplayName("create saves a draft with the caller as its active admin")
    void createMakesCallerAdmin() {
        savesSucceed();

        OrganisationDto result = service.create(me, request("  Acme Ltd ", null));

        assertEquals("Acme Ltd", result.legalName());
        assertEquals("Acme Ltd", result.displayName());
        assertNull(result.registrationNumber());
        assertEquals("KE", result.registeredCountry());
        assertEquals(OrganisationStatus.DRAFT, result.status());
        assertEquals(MembershipRole.ORG_ADMIN, result.myRole());
        ArgumentCaptor<OrganisationMembership> saved = ArgumentCaptor.forClass(OrganisationMembership.class);
        verify(memberships).save(saved.capture());
        assertEquals(me, saved.getValue().getUser());
        assertEquals(MembershipStatus.ACTIVE, saved.getValue().getStatus());
    }

    @Test
    @DisplayName("a sixth organisation is refused")
    void limitIsEnforced() {
        when(organisations.countByCreatedBy(me)).thenReturn(5L);

        ApiException refused = assertThrows(ApiException.class,
                () -> service.create(me, request("Acme", null)));

        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        verify(organisations, never()).save(any());
        verifyNoInteractions(memberships);
    }

    @Test
    @DisplayName("a long legal name needs a display name")
    void longLegalNameNeedsDisplayName() {
        ApiException refused = assertThrows(ApiException.class,
                () -> service.create(me, request("a".repeat(121), null)));

        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        verify(organisations, never()).save(any());
    }

    @Test
    @DisplayName("a long legal name is fine with a display name")
    void longLegalNameWithDisplayName() {
        savesSucceed();

        assertEquals("Acme", service.create(me, request("a".repeat(121), "Acme")).displayName());
    }

    @Test
    @DisplayName("someone who is not an active member gets 404")
    void nonMemberGetsNotFound() {
        when(memberships.findByOrganisation_IdAndUserAndStatus(9L, me, MembershipStatus.ACTIVE))
                .thenReturn(Optional.empty());

        ApiException refused = assertThrows(ApiException.class, () -> service.get(me, 9L));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatus());
    }
}
