package com.tricore.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DurationsTest {

    @Test
    void parsesSingleAndCompoundTokens() {
        assertEquals(2L * 24 * 3600 * 1000, Durations.parse("2d"));
        assertEquals(90L * 60 * 1000, Durations.parse("1h30m"));
        assertEquals(7L * 24 * 3600 * 1000, Durations.parse("1w"));
        assertEquals(45_000L, Durations.parse("45s"));
    }

    @Test
    void invalidOrEmptyDurationIsNegativeOne() {
        assertEquals(-1, Durations.parse(""));
        assertEquals(-1, Durations.parse(null));
        assertEquals(-1, Durations.parse("soon"));
    }

    @Test
    void formatIsCompactAndRoundTripsWithParse() {
        assertEquals("0s", Durations.format(0));
        assertEquals("0s", Durations.format(-5)); // clamped
        assertEquals("45s", Durations.format(45_000));
        assertEquals("1h 30m", Durations.format(90L * 60 * 1000));
        assertEquals("3d 4h 5m", Durations.format(Durations.parse("3d4h5m")));
    }
}
