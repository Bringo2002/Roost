package com.roost.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for PropertyService#tokenizeSearchQuery -- pure function,
 *  no Spring context or DB needed. See PropertyRepository's
 *  filterProperties doc for how these tokens are used in the query. */
class PropertySearchTokenizerTest {

    @Test
    void nullOrBlankQueryProducesAllNullTokens() {
        assertThat(PropertyService.tokenizeSearchQuery(null)).containsOnlyNulls();
        assertThat(PropertyService.tokenizeSearchQuery("")).containsOnlyNulls();
        assertThat(PropertyService.tokenizeSearchQuery("   ")).containsOnlyNulls();
    }

    @Test
    void singleWordBecomesFirstTokenLowercased() {
        String[] tokens = PropertyService.tokenizeSearchQuery("Kilimani");
        assertThat(tokens[0]).isEqualTo("kilimani");
        assertThat(tokens).hasSize(6);
        for (int i = 1; i < tokens.length; i++) assertThat(tokens[i]).isNull();
    }

    @Test
    void fillerWordsAreDropped() {
        String[] tokens = PropertyService.tokenizeSearchQuery("Kilimani apartment for rent");
        assertThat(tokens[0]).isEqualTo("kilimani");
        assertThat(tokens[1]).isNull();
    }

    @Test
    void allFillerQueryProducesAllNullTokens() {
        assertThat(PropertyService.tokenizeSearchQuery("a house for rent")).containsOnlyNulls();
    }

    @Test
    void punctuationIsSplitOn() {
        String[] tokens = PropertyService.tokenizeSearchQuery("pet-friendly, kileleshwa!");
        assertThat(tokens[0]).isEqualTo("pet");
        assertThat(tokens[1]).isEqualTo("friendly");
        assertThat(tokens[2]).isEqualTo("kileleshwa");
    }

    @Test
    void duplicateWordsAreNotRepeated() {
        String[] tokens = PropertyService.tokenizeSearchQuery("bedsitter bedsitter kilimani");
        assertThat(tokens[0]).isEqualTo("bedsitter");
        assertThat(tokens[1]).isEqualTo("kilimani");
        assertThat(tokens[2]).isNull();
    }

    @Test
    void moreThanSixWordsIsTruncatedNotRejected() {
        String[] tokens = PropertyService.tokenizeSearchQuery("one two three four five six seven eight");
        assertThat(tokens).containsExactly("one", "two", "three", "four", "five", "six");
    }

    @Test
    void extraSpacesAndPunctuationCollapse() {
        String[] tokens = PropertyService.tokenizeSearchQuery("  kilimani!!   westlands  ");
        assertThat(tokens[0]).isEqualTo("kilimani");
        assertThat(tokens[1]).isEqualTo("westlands");
        assertThat(tokens[2]).isNull();
    }

    @Test
    void unicodeLettersAreKeptAndSingleCharactersAreDropped() {
        String[] tokens = PropertyService.tokenizeSearchQuery("São Paulo 2 🏠");
        assertThat(tokens[0]).isEqualTo("são");
        assertThat(tokens[1]).isEqualTo("paulo");
        assertThat(tokens[2]).isNull();
    }

    @Test
    void wordOrderIsPreservedUntilTheQueryIsMatched() {
        String[] tokens = PropertyService.tokenizeSearchQuery("marina dubai");
        assertThat(tokens[0]).isEqualTo("marina");
        assertThat(tokens[1]).isEqualTo("dubai");
    }

    @Test
    void opinionAndRequestWordsAreDropped() {
        String[] tokens = PropertyService.tokenizeSearchQuery("cheap nice spacious kilimani please");
        assertThat(tokens[0]).isEqualTo("kilimani");
        assertThat(tokens[1]).isNull();
    }

    @Test
    void swahiliFillerIsDropped() {
        String[] tokens = PropertyService.tokenizeSearchQuery("nyumba ya kupanga kilimani");
        assertThat(tokens[0]).isEqualTo("kilimani");
        assertThat(tokens[1]).isNull();
    }

    @Test
    void pluralPropertyTypesFoldToTheSingular() {
        String[] tokens = PropertyService.tokenizeSearchQuery("bedsitters studios kilimani");
        assertThat(tokens[0]).isEqualTo("bedsitter");
        assertThat(tokens[1]).isEqualTo("studio");
        assertThat(tokens[2]).isEqualTo("kilimani");
    }

    @Test
    void placeNamesEndingInSAreNotFolded() {
        String[] tokens = PropertyService.tokenizeSearchQuery("westlands parklands");
        assertThat(tokens[0]).isEqualTo("westlands");
        assertThat(tokens[1]).isEqualTo("parklands");
    }

    @Test
    void pluralAndSingularCollapseToOneToken() {
        String[] tokens = PropertyService.tokenizeSearchQuery("bedsitter bedsitters");
        assertThat(tokens[0]).isEqualTo("bedsitter");
        assertThat(tokens[1]).isNull();
    }
}
