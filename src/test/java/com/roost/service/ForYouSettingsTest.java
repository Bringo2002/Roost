package com.roost.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForYouSettingsTest {

    @Test
    @DisplayName("the defaults are valid and rank actions application > chat > save > click")
    void defaultsAreValidAndOrdered() {
        ForYouSettings d = ForYouSettings.defaults();

        assertTrue(d.applicationWeight() > d.chatWeight());
        assertTrue(d.chatWeight() > d.saveWeight());
        assertTrue(d.saveWeight() > d.clickWeight());
    }

    @Test
    @DisplayName("the action weights and decay match the listing ranking formula's scale")
    void matchesTheRankingFormulaScale() {
        ForYouSettings d = ForYouSettings.defaults();

        assertEquals(ListingRankingFormula.CLICK_WEIGHT, d.clickWeight());
        assertEquals(ListingRankingFormula.SAVE_WEIGHT, d.saveWeight());
        assertEquals(ListingRankingFormula.CHAT_WEIGHT, d.chatWeight());
        assertEquals(ListingRankingFormula.APPLICATION_WEIGHT, d.applicationWeight());
        assertEquals(ListingRankingFormula.FRESHNESS_DECAY_DAYS, d.decayDays());
    }

    @Test
    @DisplayName("a zero decay, window, cap, radius or anchor count is rejected")
    void nonPositiveLimitsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 0, 30, 200, 3000, 2, 2.5));
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 0, 200, 3000, 2, 2.5));
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 30, 0, 3000, 2, 2.5));
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 0, 2, 2.5));
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 3000, 0, 2.5));
    }

    @Test
    @DisplayName("a negative weight is rejected")
    void negativeWeightsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(-1, 3, 5, 8, 14, 30, 200, 3000, 2, 2.5));
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 3000, 2, -0.1));
    }

    @Test
    @DisplayName("the ten-argument constructor fills in the default seen penalty and candidate limit")
    void shortConstructorUsesDefaults() {
        ForYouSettings s = new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 3000, 2, 2.5);

        assertEquals(ForYouSettings.defaults().seenPenalty(), s.seenPenalty());
        assertEquals(ForYouSettings.defaults().candidateLimit(), s.candidateLimit());
    }

    @Test
    @DisplayName("a seen penalty outside (0, 1] or a non-positive candidate limit is rejected")
    void rankingLimitsAreValidated() {
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 3000, 2, 2.5, 0, 1000));
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 3000, 2, 2.5, 1.1, 1000));
        assertThrows(IllegalArgumentException.class,
                () -> new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 3000, 2, 2.5, 0.3, 0));
        // 1 means "do not demote", which is allowed.
        assertEquals(1.0, new ForYouSettings(1, 3, 5, 8, 14, 30, 200, 3000, 2, 2.5, 1, 1000).seenPenalty());
    }
}
