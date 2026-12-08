package com.roost.service;

import com.roost.service.PlaceFinder.PlaceKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaceKindTest {

    @Test
    @DisplayName("each kind accepts its own map tag")
    void acceptsItsOwnTag() {
        assertTrue(PlaceKind.HOSPITAL.accepts("amenity", "hospital"));
        assertTrue(PlaceKind.MALL.accepts("shop", "mall"));
        assertTrue(PlaceKind.MALL.accepts("amenity", "marketplace"));
        assertTrue(PlaceKind.SUPERMARKET.accepts("shop", "supermarket"));
        assertTrue(PlaceKind.PHARMACY.accepts("amenity", "pharmacy"));
        assertTrue(PlaceKind.SCHOOL.accepts("amenity", "school"));
    }

    @Test
    @DisplayName("a kind refuses other tags, including look-alikes")
    void refusesOtherTags() {
        assertFalse(PlaceKind.SUPERMARKET.accepts("landuse", "commercial"));
        assertFalse(PlaceKind.SUPERMARKET.accepts("shop", "convenience"));
        assertFalse(PlaceKind.HOSPITAL.accepts("amenity", "clinic"));
        assertFalse(PlaceKind.PHARMACY.accepts("shop", "chemist"));
        assertFalse(PlaceKind.SCHOOL.accepts("amenity", "kindergarten"));
        assertFalse(PlaceKind.MALL.accepts("landuse", "retail"));
    }

    @Test
    @DisplayName("a missing tag is never accepted")
    void refusesMissingTags() {
        for (PlaceKind kind : PlaceKind.values()) {
            assertFalse(kind.accepts(null, null), kind.name());
            assertFalse(kind.accepts("shop", null), kind.name());
            assertFalse(kind.accepts(null, "supermarket"), kind.name());
        }
    }
}
