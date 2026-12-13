package com.roost.service;

import com.roost.model.Property;
import com.roost.repository.CommunityCheckRepository;
import com.roost.repository.PropertyReportRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.DoubleStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PropertyRiskServiceComparisonTest {

    @Mock
    private PropertyReportRepository propertyReportRepository;
    @Mock
    private CommunityCheckRepository communityCheckRepository;
    @Mock
    private ComparableListingFinder comparableFinder;

    private PropertyRiskService service;

    @BeforeEach
    void setUp() {
        service = new PropertyRiskService(propertyReportRepository, communityCheckRepository, comparableFinder,
                0.55, 1, 3, 0.5, 2.0);
    }

    private static Property priced(double price) {
        Property p = new Property();
        p.setPrice(price);
        return p;
    }

    private void comparablesAt(double... prices) {
        List<Property> comps = DoubleStream.of(prices).mapToObj(PropertyRiskServiceComparisonTest::priced)
                .collect(Collectors.toList());
        when(comparableFinder.find(any(Property.class), anyDouble(), anyInt())).thenReturn(comps);
    }

    @Test
    @DisplayName("no comparison when there are fewer than three comparables")
    void tooFewComparables() {
        comparablesAt(40_000, 45_000);

        assertNull(service.getPriceComparison(priced(50_000)));
    }

    @Test
    @DisplayName("no comparison when there are no comparables at all")
    void noComparables() {
        comparablesAt();

        assertNull(service.getPriceComparison(priced(50_000)));
    }

    @Test
    @DisplayName("the comparison uses the median of an odd number of comparables")
    void medianOdd() {
        comparablesAt(60_000, 40_000, 50_000);

        PropertyRiskService.PriceComparison c = service.getPriceComparison(priced(55_000));

        assertNotNull(c);
        assertEquals(50_000, c.averagePrice(), 1e-9);
        assertEquals(3, c.sampleSize());
        assertEquals(10.0, c.percentDifference(), 1e-9);
    }

    @Test
    @DisplayName("the comparison uses the mean of the middle two for an even number")
    void medianEven() {
        comparablesAt(40_000, 60_000, 50_000, 45_000);

        assertEquals(47_500, service.getPriceComparison(priced(47_500)).averagePrice(), 1e-9);
    }

    @Test
    @DisplayName("one extreme listing does not drag the comparison with it")
    void outlierResistant() {
        // The mean here is 236,000; the median is 45,000.
        comparablesAt(40_000, 45_000, 50_000, 45_000, 1_000_000);

        PropertyRiskService.PriceComparison c = service.getPriceComparison(priced(47_500));

        assertEquals(45_000, c.averagePrice(), 1e-9);
        assertTrue(Math.abs(c.percentDifference()) < 10);
    }

    @Test
    @DisplayName("a price far below the median is flagged as below market")
    void flagRaisedBelowMarket() {
        comparablesAt(80_000, 90_000, 100_000);
        Property p = priced(40_000);

        service.recompute(p);

        assertTrue(p.getRiskFlags().contains("PRICE_BELOW_MARKET"));
    }

    @Test
    @DisplayName("two cheap neighbours are not enough to flag a listing")
    void flagNeedsEnoughComparables() {
        comparablesAt(80_000, 90_000);
        Property p = priced(10_000);

        service.recompute(p);

        assertFalse(p.getRiskFlags().contains("PRICE_BELOW_MARKET"));
    }

    @Test
    @DisplayName("a price near the median is not flagged")
    void noFlagNearMedian() {
        comparablesAt(80_000, 90_000, 100_000);
        Property p = priced(85_000);

        service.recompute(p);

        assertFalse(p.getRiskFlags().contains("PRICE_BELOW_MARKET"));
    }
}
