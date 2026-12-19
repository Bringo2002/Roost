package com.roost.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PropertySortTest {

    @Test
    @DisplayName("each request value maps to its order, ignoring case and spaces")
    void parsesEveryValue() {
        assertEquals(Optional.of(PropertySort.RECOMMENDED), PropertySort.fromParam("recommended"));
        assertEquals(Optional.of(PropertySort.NEWEST), PropertySort.fromParam(" Newest "));
        assertEquals(Optional.of(PropertySort.PRICE_ASC), PropertySort.fromParam("PRICE_ASC"));
        assertEquals(Optional.of(PropertySort.PRICE_DESC), PropertySort.fromParam("price_desc"));
    }

    @Test
    @DisplayName("anything else is empty, so the caller can reject it")
    void rejectsUnknownValues() {
        assertTrue(PropertySort.fromParam("cheapest").isEmpty());
        assertTrue(PropertySort.fromParam("price").isEmpty());
        assertTrue(PropertySort.fromParam("").isEmpty());
        assertTrue(PropertySort.fromParam(null).isEmpty());
    }

    @Test
    @DisplayName("price orders break ties on id, so pages cannot repeat or skip rows")
    void priceOrdersEndInId() {
        assertEquals(Sort.Direction.ASC, PropertySort.PRICE_ASC.order().getOrderFor("price").getDirection());
        assertEquals(Sort.Direction.DESC, PropertySort.PRICE_DESC.order().getOrderFor("price").getDirection());
        assertEquals(Sort.Direction.DESC, PropertySort.PRICE_ASC.order().getOrderFor("id").getDirection());
        assertEquals(Sort.Direction.DESC, PropertySort.PRICE_DESC.order().getOrderFor("id").getDirection());
        assertEquals(Sort.Direction.DESC, PropertySort.NEWEST.order().getOrderFor("id").getDirection());
    }

    @Test
    @DisplayName("recommended carries no Sort, because its ORDER BY lives in its query")
    void recommendedIsUnsorted() {
        assertFalse(PropertySort.RECOMMENDED.order().isSorted());
    }

    @Test
    @DisplayName("the accepted values are listed for the error message")
    void listsAcceptedValues() {
        assertEquals("recommended, newest, price_asc, price_desc", PropertySort.ACCEPTED);
    }
}
