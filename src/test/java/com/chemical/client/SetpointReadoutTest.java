package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.4 setpoint vs measured: the pure readout shared by
 * {@link ControllerScreen} and {@link ReactorScreen}. Both screens build one
 * {@link SetpointReadout} from (setpoint, measured), so this test pins the
 * pair formatting, the unavailable fallbacks and the precision each panel
 * shows; the side-by-side rendering itself is cited in the P4 report.
 */
class SetpointReadoutTest
{
    @Test
    void bothHalvesOfThePairAreFormattedAndDistinct()
    {
        SetpointReadout readout = SetpointReadout.of(120.04, 118.446);

        assertTrue(readout.complete());
        assertEquals("120.0", readout.setpointText());
        assertEquals("118.45", readout.measuredText());
        assertNotEquals(readout.setpointText(), readout.measuredText(),
                "a setpoint and a measured value must not collapse to one reading");
        assertEquals(-1.594, readout.deviationC(), 1e-9);

        // the reactor panel keeps its historical 1-decimal temperature
        assertEquals("118.4", readout.measuredText(SetpointReadout.REACTOR_TEMPERATURE_DECIMALS));
        assertEquals(SetpointReadout.SETPOINT_DECIMALS, 1);
        assertEquals(SetpointReadout.MEASURED_DECIMALS, 2);
    }

    @Test
    void unavailableReadingsFallBackToThePlaceholder()
    {
        SetpointReadout noPv = SetpointReadout.of(80.0, Double.NaN);
        assertFalse(noPv.complete());
        assertEquals("80.0", noPv.setpointText());
        assertEquals(SetpointReadout.NONE, noPv.measuredText());
        assertEquals(SetpointReadout.NONE, noPv.measuredText(1));
        assertTrue(Double.isNaN(noPv.deviationC()));

        SetpointReadout none = SetpointReadout.of(Double.NaN, Double.POSITIVE_INFINITY);
        assertEquals(SetpointReadout.NONE, none.setpointText());
        assertEquals(SetpointReadout.NONE, none.measuredText());
        assertFalse(none.setpointAvailable());
        assertFalse(none.measuredAvailable());
    }

    @Test
    void negativeAndHighPrecisionValuesStayLegible()
    {
        SetpointReadout cold = SetpointReadout.of(-18.4, -17.98);
        assertEquals("-18.4", cold.setpointText());
        assertEquals("-17.98", cold.measuredText());
        assertEquals(0.42, cold.deviationC(), 1e-9);

        // an explicit decimal count is clamped to the supported range
        assertEquals("1.23", SetpointReadout.of(0.0, 1.2345).measuredText(2));
        assertEquals("1", SetpointReadout.of(0.0, 1.2345).measuredText(0));
        assertEquals("1.235", SetpointReadout.of(0.0, 1.2345).measuredText(3));
        assertEquals("1.235", SetpointReadout.of(0.0, 1.2345).measuredText(99));
    }

    @Test
    void aReadingThatCannotBeFormattedNeverLeaksNanOrInfinity()
    {
        SetpointReadout[] samples = {
                SetpointReadout.of(Double.NaN, Double.NaN),
                SetpointReadout.of(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY),
                SetpointReadout.of(20.0, Double.NaN)
        };
        for (SetpointReadout readout : samples)
        {
            for (String text : new String[]{readout.setpointText(), readout.measuredText(),
                    readout.measuredText(1)})
            {
                assertFalse(text.contains("NaN"), "unformatted NaN in '" + text + "'");
                assertFalse(text.contains("Infinity"), "unformatted Infinity in '" + text + "'");
                assertFalse(text.isBlank());
            }
        }
    }
}
