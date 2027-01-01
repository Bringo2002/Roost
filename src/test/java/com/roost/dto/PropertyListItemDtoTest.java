package com.roost.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.roost.model.Property;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the JSON contract of {@link PropertyListItemDto}. roost_app's
 * {@code PropertyListItem} parses every key strictly, so a renamed, dropped or
 * newly omitted key breaks the landlord dashboard; the key set is therefore
 * asserted exactly.
 */
class PropertyListItemDtoTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private JsonNode json(Property property) {
        return mapper.valueToTree(PropertyListItemDto.from(property));
    }

    @Test
    @DisplayName("exposes exactly the keys the client parses")
    void exposesExactlyTheClientContract() {
        Set<String> keys = new HashSet<>();
        json(new Property()).fieldNames().forEachRemaining(keys::add);

        assertEquals(Set.of(
                "id", "title", "location", "price", "bedrooms", "type", "available",
                "imageUrl", "verified", "gpsVerified", "status", "listedAt",
                "landlordEndorsed", "endorsementToken", "ownerVerifyName",
                "ownerVerifyPhone", "managerRole", "country"), keys);
    }

    @Test
    @DisplayName("carries the listing's own country, so a client can price it in the right currency")
    void carriesTheListingsCountry() {
        Property uganda = new Property();
        uganda.setCountry("UG");

        assertEquals("UG", PropertyListItemDto.from(uganda).country());
        assertEquals("UG", json(uganda).get("country").asText());
    }

    @Test
    @DisplayName("a listing with no country serializes it as an explicit null, never omits the key")
    void nullCountryIsPresentAsNull() {
        Property legacy = new Property();
        legacy.setCountry(null);

        JsonNode country = json(legacy).get("country");

        assertTrue(country != null && country.isNull());
    }
}
