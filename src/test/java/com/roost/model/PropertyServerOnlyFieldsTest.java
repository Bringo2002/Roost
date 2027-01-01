package com.roost.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A request body cannot set who publishes a listing, and responses do not carry it. */
class PropertyServerOnlyFieldsTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @DisplayName("publisher and contact are ignored in both directions")
    void publisherAndContactAreIgnored() {
        Property read = json.readValue(
                "{\"title\":\"t\",\"publisherOrganisation\":{\"id\":1},\"contactUser\":{\"id\":2}}",
                Property.class);

        assertNull(read.getPublisherOrganisation());
        assertNull(read.getContactUser());
        String written = json.writeValueAsString(read);
        assertFalse(written.contains("publisherOrganisation"));
        assertFalse(written.contains("contactUser"));
    }
}
