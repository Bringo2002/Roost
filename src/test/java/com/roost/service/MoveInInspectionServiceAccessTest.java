package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.MoveInInspection;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.MoveInInspectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Characterisation tests: who may view, list and update move-in inspections
 * in {@link MoveInInspectionService} today.
 *
 * <p>These tests record the current behaviour; they do not argue for it.
 * An inspection is viewable by its tenant and by the owner of its listing,
 * and the owner check looks at ownership only, not at the {@code LANDLORD}
 * role. Listing a property's inspections is limited to its owner. Updating
 * is limited to the inspection's tenant, and anyone else is told the
 * inspection does not exist. A platform admin has no access through this
 * service, and a listing with no owner has no landlord side at all.
 *
 * <p>When these checks move to a central authorisation service, every case
 * here must keep passing, or the change in behaviour must be a deliberate,
 * reviewed decision.
 */
@ExtendWith(MockitoExtension.class)
class MoveInInspectionServiceAccessTest {

    private static final long PROPERTY_ID = 10L;
    private static final long INSPECTION_ID = 70L;

    @Mock private MoveInInspectionRepository moveInInspectionRepository;
    @Mock private PropertyService propertyService;

    @InjectMocks
    private MoveInInspectionService service;

    /** The listing's owner, a landlord. */
    private User owner;
    /** The same person after switching back to a tenant account: same id, no longer a landlord. */
    private User formerOwner;
    /** A landlord who owns nothing here. */
    private User otherLandlord;
    /** The tenant the inspection belongs to. */
    private User tenant;
    private User admin;
    private Property property;
    private MoveInInspection inspection;

    @BeforeEach
    void setUp() {
        owner = user(1L, Role.LANDLORD);
        formerOwner = user(1L, Role.TENANT);
        otherLandlord = user(2L, Role.LANDLORD);
        tenant = user(3L, Role.TENANT);
        admin = user(4L, Role.ADMIN);

        property = new Property();
        property.setId(PROPERTY_ID);
        property.setOwner(owner);

        inspection = new MoveInInspection();
        inspection.setId(INSPECTION_ID);
        inspection.setProperty(property);
        inspection.setTenant(tenant);
    }

    // ── Viewing one inspection ──────────────────────────────────────────────

    @ParameterizedTest(name = "{0} can view the inspection")
    @ValueSource(strings = {"tenant", "owner", "former-owner"})
    @DisplayName("getViewable is open to the inspection's tenant and to the listing's owner, with no role check")
    void getViewable_tenantAndOwnerCanView(String caller) {
        when(moveInInspectionRepository.findById(INSPECTION_ID)).thenReturn(Optional.of(inspection));

        assertSame(inspection, service.getViewable(INSPECTION_ID, callerFor(caller)));
    }

    @ParameterizedTest(name = "{0} is refused")
    @ValueSource(strings = {"other-landlord", "admin"})
    @DisplayName("getViewable refuses everyone else, including a platform admin")
    void getViewable_everyoneElseIsRefused(String caller) {
        when(moveInInspectionRepository.findById(INSPECTION_ID)).thenReturn(Optional.of(inspection));

        assertForbidden(() -> service.getViewable(INSPECTION_ID, callerFor(caller)));
    }

    @Test
    @DisplayName("getViewable on a listing with no owner is open to the tenant only")
    void getViewable_listingWithoutOwnerIsViewableOnlyByTheTenant() {
        property.setOwner(null);
        when(moveInInspectionRepository.findById(INSPECTION_ID)).thenReturn(Optional.of(inspection));

        assertSame(inspection, service.getViewable(INSPECTION_ID, tenant));
        assertForbidden(() -> service.getViewable(INSPECTION_ID, owner));
    }

    @Test
    @DisplayName("getViewable on an unknown inspection is 404")
    void getViewable_unknownInspectionIsNotFound() {
        when(moveInInspectionRepository.findById(INSPECTION_ID)).thenReturn(Optional.empty());

        ApiException thrown = assertThrows(ApiException.class, () -> service.getViewable(INSPECTION_ID, tenant));

        assertEquals(HttpStatus.NOT_FOUND, thrown.getStatus());
    }

    // ── Listing a property's inspections ────────────────────────────────────

    @ParameterizedTest(name = "{0} can list the property's inspections")
    @ValueSource(strings = {"owner", "former-owner"})
    @DisplayName("findForProperty is open to the listing's owner, with no role check")
    void findForProperty_ownerCanList(String caller) {
        when(propertyService.getPropertyById(PROPERTY_ID)).thenReturn(property);
        when(moveInInspectionRepository.findByPropertyOrderByCreatedAtDesc(property))
                .thenReturn(List.of(inspection));

        assertEquals(List.of(inspection), service.findForProperty(PROPERTY_ID, callerFor(caller)));
    }

    @ParameterizedTest(name = "{0} is refused")
    @ValueSource(strings = {"tenant", "other-landlord", "admin"})
    @DisplayName("findForProperty refuses everyone but the owner, including the inspection's own tenant")
    void findForProperty_everyoneElseIsRefused(String caller) {
        when(propertyService.getPropertyById(PROPERTY_ID)).thenReturn(property);

        assertForbidden(() -> service.findForProperty(PROPERTY_ID, callerFor(caller)));

        verify(moveInInspectionRepository, never()).findByPropertyOrderByCreatedAtDesc(any());
    }

    @Test
    @DisplayName("findForProperty refuses everyone on a listing that has no owner")
    void findForProperty_listingWithoutOwnerIsRefused() {
        property.setOwner(null);
        when(propertyService.getPropertyById(PROPERTY_ID)).thenReturn(property);

        assertForbidden(() -> service.findForProperty(PROPERTY_ID, owner));

        verify(moveInInspectionRepository, never()).findByPropertyOrderByCreatedAtDesc(any());
    }

    // ── Updating an inspection ──────────────────────────────────────────────

    @Test
    @DisplayName("update lets the inspection's tenant record readings and signatures and complete it")
    void update_tenantCanRecordAndComplete() {
        when(moveInInspectionRepository.findByIdAndTenant(INSPECTION_ID, tenant))
                .thenReturn(Optional.of(inspection));
        when(moveInInspectionRepository.save(any(MoveInInspection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        MoveInInspection updated = service.update(INSPECTION_ID, tenant, "[]", "1200", "340",
                "tenant-signature", "landlord-signature", true);

        assertEquals("1200", updated.getMeterElectricity());
        assertEquals("340", updated.getMeterWater());
        assertEquals("tenant-signature", updated.getTenantSignature());
        assertEquals("landlord-signature", updated.getLandlordSignature());
        assertNotNull(updated.getCompletedAt());
    }

    @ParameterizedTest(name = "{0} cannot update it and is told it does not exist")
    @ValueSource(strings = {"owner", "other-landlord", "admin"})
    @DisplayName("update is limited to the inspection's tenant; anyone else gets 404, not 403")
    void update_anyoneButTheTenantGetsNotFound(String caller) {
        User requester = callerFor(caller);
        when(moveInInspectionRepository.findByIdAndTenant(INSPECTION_ID, requester)).thenReturn(Optional.empty());

        ApiException thrown = assertThrows(ApiException.class,
                () -> service.update(INSPECTION_ID, requester, null, null, null, null, null, false));

        assertEquals(HttpStatus.NOT_FOUND, thrown.getStatus());
        verify(moveInInspectionRepository, never()).save(any());
    }

    // ── Creating an inspection ──────────────────────────────────────────────

    @Test
    @DisplayName("create records no landlord name when the listing has no owner")
    void create_listingWithoutOwnerHasNoLandlordName() {
        property.setOwner(null);
        when(propertyService.getPropertyById(PROPERTY_ID)).thenReturn(property);
        when(moveInInspectionRepository.save(any(MoveInInspection.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        MoveInInspection created = service.create(PROPERTY_ID, tenant, "[]");

        assertNull(created.getLandlordName());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static User user(long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    private User callerFor(String caller) {
        return switch (caller) {
            case "tenant" -> tenant;
            case "owner" -> owner;
            case "former-owner" -> formerOwner;
            case "other-landlord" -> otherLandlord;
            case "admin" -> admin;
            default -> throw new IllegalArgumentException("Unknown caller: " + caller);
        };
    }

    private static void assertForbidden(Executable action) {
        ApiException thrown = assertThrows(ApiException.class, action);
        assertEquals(HttpStatus.FORBIDDEN, thrown.getStatus());
    }
}
