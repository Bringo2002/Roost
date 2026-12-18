package com.roost.service;

import com.roost.exception.PublicationViolation;
import com.roost.model.Property;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rule-by-rule tests for {@link ListingLimits}; no Spring context needed. */
class ListingLimitsTest {

    private static Property withinLimits() {
        Property p = new Property();
        p.setTitle("Sunny 1BR in Kilimani");
        p.setPrice(25_000);
        p.setImageUrls(new ArrayList<>(List.of("a.jpg", "b.jpg", "c.jpg")));
        return p;
    }

    private static List<String> codes(Property p) {
        return ListingLimits.validate(p).stream().map(PublicationViolation::code).toList();
    }

    private static List<String> fields(Property p) {
        return ListingLimits.validate(p).stream().map(PublicationViolation::field).toList();
    }

    private static List<String> many(int n) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add("p" + i + ".jpg");
        }
        return list;
    }

    @Test
    @DisplayName("a typical listing is within limits")
    void typicalListingPasses() {
        assertTrue(ListingLimits.validate(withinLimits()).isEmpty());
    }

    @Test
    @DisplayName("an empty draft is within limits; completeness is the publication policy's job")
    void emptyDraftPasses() {
        assertTrue(ListingLimits.validate(new Property()).isEmpty());
    }

    @Test
    @DisplayName("exactly the maximum number of photos is allowed, one more is not")
    void photoCapIsInclusive() {
        Property p = withinLimits();
        p.setImageUrls(many(ListingLimits.MAX_PHOTOS));
        assertTrue(ListingLimits.validate(p).isEmpty());

        p.setImageUrls(many(ListingLimits.MAX_PHOTOS + 1));
        assertEquals(List.of("imageUrls"), fields(p));
        assertEquals(List.of("TOO_MANY"), codes(p));
    }

    @Test
    @DisplayName("documents and extra amenities are capped too")
    void documentAndAmenityCaps() {
        Property p = withinLimits();
        p.setDocumentUrls(many(ListingLimits.MAX_DOCUMENTS + 1));
        p.setCustomAmenities(many(ListingLimits.MAX_CUSTOM_AMENITIES + 1));
        assertEquals(List.of("documentUrls", "customAmenities"), fields(p));
    }

    @Test
    @DisplayName("a title that no longer fits its column is refused, 255 characters is fine")
    void textColumnWidth() {
        Property p = withinLimits();
        p.setTitle("x".repeat(255));
        assertTrue(ListingLimits.validate(p).isEmpty());

        p.setTitle("x".repeat(256));
        assertEquals(List.of("title"), fields(p));
        assertEquals(List.of("TEXT_TOO_LONG"), codes(p));
    }

    @Test
    @DisplayName("an over-long link inside a list is refused")
    void longEntryInsideAList() {
        Property p = withinLimits();
        p.setImageUrls(new ArrayList<>(List.of("a.jpg", "b.jpg", "https://x/" + "y".repeat(300))));
        assertEquals(List.of("imageUrls"), fields(p));
    }

    @Test
    @DisplayName("the request key must fit its column")
    void requestKeyLimit() {
        Property p = withinLimits();
        p.setClientRequestId("k".repeat(ListingLimits.MAX_REQUEST_ID_LENGTH));
        assertTrue(ListingLimits.validate(p).isEmpty());

        p.setClientRequestId("k".repeat(ListingLimits.MAX_REQUEST_ID_LENGTH + 1));
        assertEquals(List.of("clientRequestId"), fields(p));
    }

    @Test
    @DisplayName("description has its own, larger limit")
    void descriptionLimit() {
        Property p = withinLimits();
        p.setDescription("d".repeat(ListingLimits.MAX_DESCRIPTION_LENGTH));
        assertTrue(ListingLimits.validate(p).isEmpty());

        p.setDescription("d".repeat(ListingLimits.MAX_DESCRIPTION_LENGTH + 1));
        assertEquals(List.of("description"), fields(p));
    }

    @Test
    @DisplayName("rent must be a sane amount: not negative, NaN or beyond the cap")
    void priceRange() {
        for (double bad : new double[] {-1, Double.NaN, ListingLimits.MAX_AMOUNT + 1, Double.POSITIVE_INFINITY}) {
            Property p = withinLimits();
            p.setPrice(bad);
            assertEquals(List.of("price"), fields(p), "price " + bad);
        }
        Property atCap = withinLimits();
        atCap.setPrice(ListingLimits.MAX_AMOUNT);
        assertTrue(ListingLimits.validate(atCap).isEmpty());
    }

    @Test
    @DisplayName("fees, room counts and deposit months are range-checked")
    void numericRanges() {
        Property p = withinLimits();
        p.setWaterFee(-5);
        p.setServiceCharge(ListingLimits.MAX_AMOUNT + 1);
        p.setBedrooms(ListingLimits.MAX_ROOMS + 1);
        p.setBathrooms(-1);
        p.setDepositMonths(ListingLimits.MAX_DEPOSIT_MONTHS + 1);
        assertEquals(List.of("waterFee", "serviceCharge", "bedrooms", "bathrooms", "depositMonths"), fields(p));
    }

    @Test
    @DisplayName("every exceeded limit is reported at once")
    void reportsAllAtOnce() {
        Property p = withinLimits();
        p.setTitle("x".repeat(300));
        p.setImageUrls(many(ListingLimits.MAX_PHOTOS + 5));
        p.setPrice(-10);
        assertEquals(3, ListingLimits.validate(p).size());
    }
}
