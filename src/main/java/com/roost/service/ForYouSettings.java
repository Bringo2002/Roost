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
 * @param seenPenalty        a listing the user was already shown keeps this fraction of its score (0 to 1), so
 *                           the feed favours things they have not seen without hiding them
 * @param candidateLimit     most published listings (newest first) considered for one feed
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
        double minAnchorWeight,
        double seenPenalty,
        int candidateLimit) {

    /** The anchor settings alone, with the default seen penalty and candidate limit. */
    public ForYouSettings(double clickWeight, double saveWeight, double chatWeight, double applicationWeight,
                          double decayDays, int windowDays, int maxEvents, double clusterRadiusMeters,
                          int maxAnchors, double minAnchorWeight) {
        this(clickWeight, saveWeight, chatWeight, applicationWeight, decayDays, windowDays, maxEvents,
                clusterRadiusMeters, maxAnchors, minAnchorWeight, DEFAULT_SEEN_PENALTY, DEFAULT_CANDIDATE_LIMIT);
    }

    static final double DEFAULT_SEEN_PENALTY = 0.3;
    static final int DEFAULT_CANDIDATE_LIMIT = 1000;

    public ForYouSettings {
        if (decayDays <= 0 || windowDays <= 0 || maxEvents <= 0 || clusterRadiusMeters <= 0 || maxAnchors <= 0) {
            throw new IllegalArgumentException(
                    "decayDays, windowDays, maxEvents, clusterRadiusMeters and maxAnchors must be positive");
        }
        if (candidateLimit <= 0) {
            throw new IllegalArgumentException("candidateLimit must be positive");
        }
        if (seenPenalty <= 0 || seenPenalty > 1) {
            throw new IllegalArgumentException("seenPenalty must be above 0 and at most 1");
        }
        if (clickWeight < 0 || saveWeight < 0 || chatWeight < 0 || applicationWeight < 0 || minAnchorWeight < 0) {
            throw new IllegalArgumentException("weights cannot be negative");
        }
    }

    public static ForYouSettings defaults() {
        return new ForYouSettings(1.0, 3.0, 5.0, 8.0, 14.0, 30, 200, 3000.0, 2, 2.5);
    }
}
