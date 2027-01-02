package com.roost.controller;

import com.roost.dto.PropertyResponseDto;
import com.roost.model.Property;
import com.roost.service.AdminListingService;
import com.roost.service.PropertyRiskService;
import com.roost.service.PropertyService;
import com.roost.service.RateLimiterService;
import com.roost.service.RentEstimateService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The endorsement link needs no login, so it must not show private details. */
class PropertyControllerEndorsementTest {

    private final PropertyService propertyService = mock(PropertyService.class);
    private final PropertyController controller = new PropertyController(
            propertyService, mock(PropertyRiskService.class), mock(RentEstimateService.class),
            mock(RateLimiterService.class), mock(AdminListingService.class), PropertyControllerTestSupport.authorization());

    private static Property listing() {
        Property property = new Property();
        property.setTitle("Sunny 1BR");
        property.setDocumentUrls(List.of("private-doc:7"));
        property.setEndorsementToken("token");
        property.setOwnerVerifyName("Owner");
        property.setOwnerVerifyPhone("+254700000001");
        return property;
    }

    private static void assertNoPrivateDetails(Object body) {
        PropertyResponseDto dto = (PropertyResponseDto) body;
        assertEquals("Sunny 1BR", dto.getTitle());
        assertTrue(dto.getDocumentUrls().isEmpty());
        assertEquals("token", dto.getEndorsementToken());
        assertNull(dto.getOwnerVerifyName());
        assertNull(dto.getOwnerVerifyPhone());
    }

    @Test
    void openingTheLinkShowsNoPrivateDetails() {
        when(propertyService.getByEndorsementToken("token")).thenReturn(listing());

        assertNoPrivateDetails(controller.getEndorsementListing("token").getBody());
    }

    @Test
    void endorsingReturnsNoPrivateDetails() {
        when(propertyService.endorseListing("token", "A", "1")).thenReturn(listing());

        assertNoPrivateDetails(controller
                .endorseListing("token", Map.of("verifierName", "A", "idToken", "1"))
                .getBody());
    }
}
