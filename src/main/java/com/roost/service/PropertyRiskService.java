package com.roost.service;

import com.roost.model.Property;
import com.roost.repository.CommunityCheckRepository;
import com.roost.repository.PropertyReportRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Computes tenant-facing caution flags for a listing from data Roost
 * already collects -- report history, community-check responses, and
 * price relative to comparable listings. Deliberately rules-based, no
 * AI call: every signal here is a plain aggregation query, which means
 * it's free to recompute, instant to serve, and fully auditable (a
 * tenant or admin can see exactly why a flag fired, unlike a model's
 * opinion).
 *
 * Mutates and does NOT save [property] -- matches recomputeVerification
 * in PropertyService, which every call site already calls right before
 * its own single save. Called from PropertyService.addProperty,
 * updateProperty, reportProperty, and submitCommunityCheck.
 *
 * Thresholds are @Value-injected from application.properties (risk.*)
 * rather than hardcoded constants, so they can be tuned via an env var
 * in /etc/roost/env (followed by a service restart) once real usage data
 * suggests they need it, without a code change or redeploy.
 */
@Service
public class PropertyRiskService {

    private final double priceOutlierRatio;
    private final int minReportsToFlag;
    private final int minVisitedResponsesForRatio;
    private final double negativeRatioThreshold;
    private final double comparableRadiusKm;

    private final PropertyReportRepository propertyReportRepository;
    private final CommunityCheckRepository communityCheckRepository;
    private final ComparableListingFinder comparableFinder;

    public PropertyRiskService(PropertyReportRepository propertyReportRepository,
                                CommunityCheckRepository communityCheckRepository,
                                ComparableListingFinder comparableFinder,
                                @Value("${risk.price-outlier-ratio:0.55}") double priceOutlierRatio,
                                @Value("${risk.min-reports-to-flag:1}") int minReportsToFlag,
                                @Value("${risk.min-visited-responses-for-ratio:3}") int minVisitedResponsesForRatio,
                                @Value("${risk.negative-ratio-threshold:0.5}") double negativeRatioThreshold,
                                @Value("${risk.comparable-radius-km:2.0}") double comparableRadiusKm) {
        this.propertyReportRepository = propertyReportRepository;
        this.communityCheckRepository = communityCheckRepository;
        this.comparableFinder = comparableFinder;
        this.priceOutlierRatio = priceOutlierRatio;
        this.minReportsToFlag = minReportsToFlag;
        this.minVisitedResponsesForRatio = minVisitedResponsesForRatio;
        this.negativeRatioThreshold = negativeRatioThreshold;
        this.comparableRadiusKm = comparableRadiusKm;
    }

    /**
     * Recomputes [property]'s risk flags in place. Always fully
     * replaces the flag list from scratch rather than incrementally
     * patching it, so there's no way for a stale flag to linger after
     * whatever caused it is resolved (e.g. a landlord raising a
     * flagged-as-cheap price on a later edit).
     */
    public void recompute(Property property) {
        List<String> flags = new ArrayList<>();

        long reportCount = propertyReportRepository.countByProperty(property);
        if (reportCount >= minReportsToFlag) {
            flags.add("REPORTED");
        }

        long visited = communityCheckRepository.countVisitedResponses(property);
        if (visited >= minVisitedResponsesForRatio) {
            long inaccurate = communityCheckRepository.countInaccurateVisitedResponses(property);
            if ((double) inaccurate / visited >= negativeRatioThreshold) {
                flags.add("COMMUNITY_INACCURATE");
            }
        }

        ComparableStats comparable = findComparableStats(property);
        if (comparable != null && comparable.average() > 0
                && property.getPrice() < comparable.average() * priceOutlierRatio) {
            flags.add("PRICE_BELOW_MARKET");
        }

        property.setRiskFlags(flags);
    }

    /**
     * Plain price-comparison data for the "is this a fair price?"
     * detail-page feature. Shares the comparable-listings match the
     * PRICE_BELOW_MARKET flag above uses (see findComparableStats).
     * Returns null when there are too few comparables to say anything,
     * rather than a comparison resting on one or two listings.
     *
     * <p>{@code averagePrice} is the <em>median</em> of the comparables'
     * prices. The name is kept because it is the field the app already reads,
     * and a median is what a "typical rent" should be: one outlier listing
     * (a penthouse, or a typo) moves a mean a long way and a median hardly at
     * all. It also agrees with the median shown by the market estimate.
     */
    public record PriceComparison(double averagePrice, int sampleSize, double percentDifference) {}

    public PriceComparison getPriceComparison(Property property) {
        ComparableStats comparable = findComparableStats(property);
        if (comparable == null || comparable.average() <= 0) {
            return null;
        }
        double percentDifference = ((property.getPrice() - comparable.average()) / comparable.average()) * 100;
        return new PriceComparison(comparable.average(), comparable.sampleSize(), percentDifference);
    }

    private record ComparableStats(double average, int sampleSize) {}

    /**
     * Median price and sample size of the listings comparable with
     * [property] (see {@link ComparableListingFinder} for what comparable
     * means), or null when there are fewer than
     * {@link ComparableListingFinder#MIN_COMPARABLES}: a single cheap
     * neighbour must not be enough to tell a tenant a listing is "well below
     * market", or to put a warning on a landlord's listing.
     */
    private ComparableStats findComparableStats(Property property) {
        List<Property> comparables = comparableFinder.find(
                property, comparableRadiusKm, ComparableListingFinder.MAX_COMPARABLES);
        if (comparables.size() < ComparableListingFinder.MIN_COMPARABLES) {
            return null;
        }
        return new ComparableStats(median(comparables), comparables.size());
    }

    private static double median(List<Property> comparables) {
        double[] prices = comparables.stream().mapToDouble(Property::getPrice).sorted().toArray();
        int mid = prices.length / 2;
        return prices.length % 2 == 1 ? prices[mid] : (prices[mid - 1] + prices[mid]) / 2.0;
    }
}
