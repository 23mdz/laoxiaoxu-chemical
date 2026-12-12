package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * P2.9b: pure JUnit coverage of the vessel colour look-up tables
 * ({@link VesselRenderColors}). No Minecraft bootstrap: both LUTs are integer
 * arithmetic over plain doubles, so the exact in-world colours are asserted
 * here instead of in a client render check.
 */
class VesselRenderColorsTest
{
    private static final int DOMINANT = 0x3366CC;

    @Test
    void pureContentsKeepTheDominantColour()
    {
        assertEquals(DOMINANT, VesselRenderColors.purityTint(DOMINANT, 1.0));
        assertEquals(0x000000, VesselRenderColors.purityTint(0x000000, 1.0));
        assertEquals(0xFFFFFF, VesselRenderColors.purityTint(0xFFFFFF, 1.0));
    }

    @Test
    void fullyImpureContentsTurnGreyWhite()
    {
        assertEquals(VesselRenderColors.IMPURE_GREY, VesselRenderColors.purityTint(DOMINANT, 0.0));
        // out-of-range purity clamps instead of wrapping the colour
        assertEquals(VesselRenderColors.IMPURE_GREY, VesselRenderColors.purityTint(DOMINANT, -2.0));
        assertEquals(0xD8D8D8, VesselRenderColors.IMPURE_GREY);
    }

    @Test
    void halfPurityIsALinearChannelMix()
    {
        // 0x33 -> round(51*0.5 + 216*0.5) = 134, 0x66 -> 159, 0xCC -> 210
        assertEquals(0x869FD2, VesselRenderColors.purityTint(DOMINANT, 0.5));
        assertEquals(0x6C6C6C, VesselRenderColors.purityTint(0x000000, 0.5));
        assertEquals(0xECECEC, VesselRenderColors.purityTint(0xFFFFFF, 0.5));
    }

    @Test
    void missingPurityKeepsTheDominantColourAsFallback()
    {
        assertEquals(DOMINANT, VesselRenderColors.purityTint(DOMINANT, Double.NaN));
        assertEquals(0xFFFFFF, VesselRenderColors.purityTint(0xFFFFFF, Double.NaN));
    }

    @Test
    void pressureLutSplitsAtHalfAndFullLimit()
    {
        assertEquals(VesselRenderColors.PRESSURE_GREEN, VesselRenderColors.pressureTint(0.0, 300.0));
        assertEquals(VesselRenderColors.PRESSURE_GREEN, VesselRenderColors.pressureTint(149.9, 300.0));
        assertEquals(VesselRenderColors.PRESSURE_YELLOW, VesselRenderColors.pressureTint(150.0, 300.0));
        assertEquals(VesselRenderColors.PRESSURE_YELLOW, VesselRenderColors.pressureTint(299.9, 300.0));
        assertEquals(VesselRenderColors.PRESSURE_RED, VesselRenderColors.pressureTint(300.0, 300.0));
        assertEquals(VesselRenderColors.PRESSURE_RED, VesselRenderColors.pressureTint(900.0, 300.0));
    }

    @Test
    void negativePressureReadsAsEmpty()
    {
        assertEquals(VesselRenderColors.PRESSURE_GREEN, VesselRenderColors.pressureTint(-5.0, 300.0));
    }

    @Test
    void unusablePressureLimitReadsAsCritical()
    {
        assertEquals(VesselRenderColors.PRESSURE_RED, VesselRenderColors.pressureTint(0.0, 0.0));
        assertEquals(VesselRenderColors.PRESSURE_RED, VesselRenderColors.pressureTint(1.0, -300.0));
        assertEquals(VesselRenderColors.PRESSURE_RED, VesselRenderColors.pressureTint(1.0, Double.NaN));
    }
}
