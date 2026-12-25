package com.roost.service;

import com.roost.service.RoadGeometry.Closest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The expected distances were worked out independently with the same flat projection. */
class RoadGeometryTest {

    // A straight road running north-south along longitude 36.80, from latitude -1.30 to -1.20.
    private static final double[] ROAD = {-1.30, 36.80, -1.20, 36.80};

    private static Closest closest(double lat, double lng, double[] segment) {
        return RoadGeometry.closestPoint(lat, lng, segment[0], segment[1], segment[2], segment[3]);
    }

    @Test
    @DisplayName("the distance to the side of a road is the distance to the nearest point along it")
    void distanceToTheSideOfARoad() {
        Closest c = closest(-1.25, 36.805, ROAD);

        assertEquals(555.84, c.distanceMeters(), 0.1);
        assertEquals(-1.25, c.latitude(), 1e-6);
        assertEquals(36.80, c.longitude(), 1e-6);
    }

    @Test
    @DisplayName("past the end of the road the closest point is the end, not the line beyond it")
    void pastTheEndOfTheRoad() {
        Closest c = closest(-1.19, 36.80, ROAD);

        assertEquals(1111.95, c.distanceMeters(), 0.1);
        assertEquals(-1.20, c.latitude(), 1e-6);
    }

    @Test
    @DisplayName("before the start of the road the closest point is the start")
    void beforeTheStartOfTheRoad() {
        Closest c = closest(-1.31, 36.80, ROAD);

        assertEquals(1111.95, c.distanceMeters(), 0.1);
        assertEquals(-1.30, c.latitude(), 1e-6);
    }

    @Test
    @DisplayName("a point on the road is zero metres from it")
    void aPointOnTheRoad() {
        assertEquals(0.0, closest(-1.25, 36.80, ROAD).distanceMeters(), 0.01);
    }

    @Test
    @DisplayName("an east-west road is measured the same way")
    void anEastWestRoad() {
        Closest c = RoadGeometry.closestPoint(-1.2500, 36.8350, -1.2540, 36.8300, -1.2540, 36.8400);

        assertEquals(444.78, c.distanceMeters(), 0.1);
        assertEquals(-1.254, c.latitude(), 1e-6);
        assertEquals(36.835, c.longitude(), 1e-6);
    }

    @Test
    @DisplayName("a zero-length segment is just a point")
    void aZeroLengthSegment() {
        Closest c = RoadGeometry.closestPoint(-1.25, 36.805, -1.25, 36.80, -1.25, 36.80);

        assertEquals(555.84, c.distanceMeters(), 0.1);
    }

    @Test
    @DisplayName("the label is the name with the reference in brackets")
    void labelWithNameAndReference() {
        assertEquals("Thika Road (A2)", RoadGeometry.label("Thika Road", "A2"));
    }

    @Test
    @DisplayName("the label is whichever of name or reference exists")
    void labelWithOnlyOne() {
        assertEquals("Thika Road", RoadGeometry.label("Thika Road", null));
        assertEquals("A104", RoadGeometry.label(null, "A104"));
        assertEquals("A104", RoadGeometry.label("  ", " A104 "));
    }

    @Test
    @DisplayName("a name that already contains the reference is not repeated")
    void labelDoesNotRepeatTheReference() {
        assertEquals("A2 Highway", RoadGeometry.label("A2 Highway", "A2"));
    }

    @Test
    @DisplayName("a road with neither still gets a label")
    void labelFallback() {
        assertEquals("Major road", RoadGeometry.label(null, null));
        assertEquals("Major road", RoadGeometry.label(" ", ""));
    }
}
