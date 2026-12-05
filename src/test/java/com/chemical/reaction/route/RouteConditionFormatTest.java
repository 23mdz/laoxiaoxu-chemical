package com.chemical.reaction.route;

import com.chemical.client.RouteScreen;
import com.chemical.reaction.Reaction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.6-7: the condition-window formatter must never print the sentinel values
 * used for an open end ({@code Double.MAX_VALUE}, the -273.15 C lower sentinel)
 * as numbers. The route screen and the command share this formatter, so a
 * regression here would leak e.g. 1.79e308 into the GUI.
 */
class RouteConditionFormatTest
{
    private static RouteConditions window(double minTemperatureC, double maxTemperatureC,
                                          double minPressureKpa, double maxPressureKpa)
    {
        return new RouteConditions(minTemperatureC, maxTemperatureC, 0.0, 14.0,
                minPressureKpa, maxPressureKpa, List.of(), List.of(), 0.0,
                List.of(), List.of(), Reaction.ChannelConditions.Phase.ANY, List.of());
    }

    @Test
    void unboundedUpperTemperatureUsesMarkerInsteadOfSentinel()
    {
        String text = window(20.0, Double.MAX_VALUE, 0.0, Double.MAX_VALUE).summary();
        assertTrue(text.contains("20..— C"), text);
        assertFalse(text.contains("E308"), text);
        assertFalse(text.contains("17976931348623157"), text);
        assertTrue(text.length() < 80, "summary must stay short, got: " + text);
    }

    @Test
    void unboundedLowerTemperatureUsesMarker()
    {
        String text = window(Reaction.ChannelConditions.MIN_TEMPERATURE_C, 95.0,
                0.0, Double.MAX_VALUE).summary();
        assertTrue(text.contains("—..95 C"), text);
        assertFalse(text.contains("E308"), text);
    }

    @Test
    void unboundedMarkerIsLocalizableForTheGui()
    {
        RouteConditions conditions = window(20.0, Double.MAX_VALUE, 0.0, Double.MAX_VALUE);
        String chinese = RouteScreen.conditionText(conditions, "无上限");
        assertTrue(chinese.contains("20..无上限 C"), chinese);
        assertEquals(conditions.summary("无上限"), chinese,
                "the screen must delegate to the shared formatter");
        assertFalse(chinese.contains("E308"), chinese);
    }

    @Test
    void unboundedPressureIsHandledLikeTemperature()
    {
        String upper = window(Reaction.ChannelConditions.MIN_TEMPERATURE_C,
                Reaction.ChannelConditions.MAX_TEMPERATURE_C, 50.0, Double.MAX_VALUE).summary();
        assertTrue(upper.contains("50..— kPa"), upper);
        assertFalse(upper.contains("E308"), upper);

        String lower = window(Reaction.ChannelConditions.MIN_TEMPERATURE_C,
                Reaction.ChannelConditions.MAX_TEMPERATURE_C, 0.0, 500.0).summary();
        assertTrue(lower.contains("—..500 kPa"), lower);
    }

    @Test
    void finiteWindowsKeepTheCompactForm()
    {
        String text = window(60.0, 100.0, 0.0, Double.MAX_VALUE).summary();
        assertTrue(text.contains("60-100 C"), text);
        assertFalse(text.contains(".."), "a fully bounded window needs no open marker: " + text);
    }

    @Test
    void neutralWindowHasNoConditionText()
    {
        assertEquals("", RouteConditions.NONE.summary());
        assertEquals("", RouteConditions.NONE.summary("无上限"));
    }

    @Test
    void blankMarkerFallsBackToTheDefaultMarker()
    {
        String text = window(20.0, Double.MAX_VALUE, 0.0, Double.MAX_VALUE).summary(" ");
        assertTrue(text.contains("20..— C"), text);
    }
}
