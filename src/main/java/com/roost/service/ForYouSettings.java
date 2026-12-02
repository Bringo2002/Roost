package com.roost.service;

/**
 * Every number the For You feed is tuned with, in one place so they can be
 * changed from configuration (see {@code ForYouConfig}) without touching
 * code. The defaults are a starting point, not measured values: the action
 * weights deliberately match the ones {@link ListingRankingFormula} already
 * uses for listing engagement, and the decay matches its freshness decay
 * (1/e after 14 days), so there is one scale for "how strong a signal is".
 *
 * @param clickWeight        value of opening a listing
 * @param saveWeight         value of saving it
 * @param chatWeight         value of starting a chat about it
 * @param applicationWeight  value of applying for it
 * @param decayDays          an action's value falls to 1/e of itself after this many days
 * @param windowDays         how far back a user's activity is read
 * @param maxEvents          most recent actions read per user
 * @param clusterRadiusMeters places closer than this are one area of interest
 * @param maxAnchors         most areas of interest kept per user
 * @param minAnchorWeight    evidence an area needs before it counts, so one stray click cannot move a feed
 */
public record ForYouSettings(
        double clickWeight,
        double saveWeight,
        double chatWeight,
        double applicationWeight,
        double decayDays,
        int windowDays,
        int maxEvents,
        double clusterRadiusMeters,
        int maxAnchors,
        double minAnchorWeight) {

    public ForYouSettings {
        if (decayDays <= 0 || windowDays <= 0 || maxEvents <= 0 || clusterRadiusMeters <= 0 || maxAnchors <= 0) {
            throw new IllegalArgumentException(
                    "decayDays, windowDays, maxEvents, clusterRadiusMeters and maxAnchors must be positive");
        }
        if (clickWeight < 0 || saveWeight < 0 || chatWeight < 0 || applicationWeight < 0 || minAnchorWeight < 0) {
            throw new IllegalArgumentException("weights cannot be negative");
        }
    }

    public static ForYouSettings defaults() {
        return new ForYouSettings(1.0, 3.0, 5.0, 8.0, 14.0, 30, 200, 3000.0, 2, 2.5);
    }
}
