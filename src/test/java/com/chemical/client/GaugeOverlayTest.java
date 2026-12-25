package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2.9b: pure JUnit coverage of the gauge HUD placement
 * ({@link GaugeOverlay#panelY(int)}). The overlay itself needs a client, but
 * the coordinate function is plain arithmetic, so the bottom-left anchor and
 * the clearance from {@link TopologyOverlay}'s 6,6 corner are verified here.
 */
class GaugeOverlayTest
{
    @Test
    void panelSitsInTheBottomLeftCorner()
    {
        // 36 px panel + 40 px hotbar clearance: y = height - 76
        assertEquals(1080 - 76, GaugeOverlay.panelY(1080));
        assertEquals(480 - 76, GaugeOverlay.panelY(480));
    }

    @Test
    void panelKeepsClearOfTheTopLeftTopologyOverlay()
    {
        assertTrue(GaugeOverlay.panelY(240) > 6);
        // TopologyOverlay starts at 6,6 and is at most 22 rows of 10 px tall.
        assertTrue(GaugeOverlay.panelY(480) > 6 + 22 * 10);
    }

    @Test
    void panelStaysAboveTheHotbar()
    {
        int top = GaugeOverlay.panelY(1080);
        assertEquals(36, GaugeOverlay.PANEL_HEIGHT);
        assertTrue(top + GaugeOverlay.PANEL_HEIGHT <= 1080 - 40);
    }

    @Test
    void shortWindowClampsToTheTopMargin()
    {
        assertEquals(6, GaugeOverlay.panelY(70));
        assertEquals(6, GaugeOverlay.panelY(0));
    }

    @Test
    void safetyRowsGrowThePanelUpwards()
    {
        // V10.2: four rendered lines (one safety row + three readings) make a
        // 46 px panel, still anchored above the hotbar.
        assertEquals(36, GaugeOverlay.panelHeight(3));
        assertEquals(46, GaugeOverlay.panelHeight(4));
        assertEquals(1080 - 40 - 46, GaugeOverlay.panelY(1080, 4));
        assertEquals(1080 - 76, GaugeOverlay.panelY(1080, 3));
        int top = GaugeOverlay.panelY(1080, 4);
        assertTrue(top + GaugeOverlay.panelHeight(4) <= 1080 - 40);
    }

    @Test
    void safetyRowsWithActionsGrowThePanelUpwards()
    {
        // UX-017: two always-visible statuses become four safety lines (message
        // plus action each), plus the three readings: seven lines in total.
        assertEquals(76, GaugeOverlay.panelHeight(7));
        assertEquals(1080 - 40 - 76, GaugeOverlay.panelY(1080, 7));
        int top = GaugeOverlay.panelY(1080, 7);
        assertTrue(top + GaugeOverlay.panelHeight(7) <= 1080 - 40);
    }
}
