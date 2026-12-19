package com.roost.service;

import org.springframework.data.domain.Sort;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The orders GET /api/properties/filter accepts through its {@code sort} parameter.
 * Leaving the parameter out is not a value here: it keeps the existing default
 * (nearest first when a position is sent, otherwise newest first).
 *
 * <p>Every order other than {@link #RECOMMENDED} is a Spring Data {@link Sort} that
 * ends in {@code id}, so page boundaries stay stable when prices tie.
 * RECOMMENDED orders by the stored ranking score inside its own query instead.
 */
public enum PropertySort {
    RECOMMENDED("recommended", Sort.unsorted()),
    NEWEST("newest", Sort.by(Sort.Direction.DESC, "id")),
    PRICE_ASC("price_asc", Sort.by(Sort.Direction.ASC, "price").and(Sort.by(Sort.Direction.DESC, "id"))),
    PRICE_DESC("price_desc", Sort.by(Sort.Direction.DESC, "price").and(Sort.by(Sort.Direction.DESC, "id")));

    /** The accepted values, for an error message. */
    public static final String ACCEPTED =
            Arrays.stream(values()).map(v -> v.param).collect(Collectors.joining(", "));

    private final String param;
    private final Sort order;

    PropertySort(String param, Sort order) {
        this.param = param;
        this.order = order;
    }

    /** The Sort to put on the Pageable; unsorted for {@link #RECOMMENDED}, whose ORDER BY lives in its query. */
    public Sort order() {
        return order;
    }

    /** Parses a request value, ignoring case and surrounding spaces; empty when it is not a known order. */
    public static Optional<PropertySort> fromParam(String raw) {
        if (raw == null) return Optional.empty();
        String wanted = raw.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(v -> v.param.equals(wanted)).findFirst();
    }
}
