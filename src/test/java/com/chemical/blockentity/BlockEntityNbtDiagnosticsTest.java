package com.chemical.blockentity;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9 NBT hardening: malformed/clamped values read from a save or update tag
 * are reported as diagnostics instead of being silently accepted (a NaN
 * {@code simDTdt} used to reach the reactor panel) or silently clamped.
 *
 * <p>The pure helpers below are the exact functions the block entity loaders
 * use ({@code VesselBlockEntity.load} and
 * {@code ContinuousProcessBlockEntity.load/loadProcessData}), so this test
 * covers the value rules headlessly; the loader plumbing itself is exercised by
 * the server self-test harness and the GUI verification run.</p>
 */
class BlockEntityNbtDiagnosticsTest
{
    @Test
    void nonFiniteVesselValuesUseTheFallbackAndAreReported()
    {
        List<String> diagnostics = new ArrayList<>();
        assertEquals(0.0, VesselBlockEntity.finiteOrFallback(
                Double.NaN, 0.0, "simDTdt", diagnostics), 0.0);
        assertEquals(0.0, VesselBlockEntity.finiteOrFallback(
                Double.NEGATIVE_INFINITY, 0.0, "simDTdt", diagnostics), 0.0);
        assertEquals(2.5, VesselBlockEntity.finiteOrFallback(
                2.5, 0.0, "simDTdt", diagnostics), 0.0);
        assertEquals(List.of("nbt_invalid:simDTdt", "nbt_invalid:simDTdt"), diagnostics);
        // a null diagnostics list is allowed (readers that do not report)
        assertEquals(1.0, VesselBlockEntity.finiteOrFallback(1.0, 0.0, "x", null), 0.0);
        assertEquals(0.0, VesselBlockEntity.finiteOrFallback(Double.NaN, 0.0, "x", null), 0.0);
    }

    @Test
    void clampsAreReportedInsteadOfSilentlyReplacingTheValue()
    {
        List<String> diagnostics = new ArrayList<>();
        assertEquals(50.0, VesselBlockEntity.finiteClamped(
                1.0e308, 0.0, 50.0, 0.0, "dose", diagnostics), 0.0);
        assertEquals(0.0, VesselBlockEntity.finiteClamped(
                Double.NaN, 0.0, 50.0, 0.0, "maxDose", diagnostics), 0.0);
        assertEquals(5.0, VesselBlockEntity.finiteClamped(
                5.0, 0.0, 50.0, 0.0, "dose", diagnostics), 0.0);
        assertEquals(15, VesselBlockEntity.clampedInt(99, 0, 15, "funnelSignal", diagnostics));
        assertEquals(3, VesselBlockEntity.clampedInt(3, 0, 15, "funnelSignal", diagnostics));
        assertEquals(List.of("nbt_clamped:dose", "nbt_invalid:maxDose",
                "nbt_clamped:funnelSignal"), diagnostics);
    }

    @Test
    void dTdtSnapshotIsBoundedAndTextFieldsAreBounded()
    {
        List<String> diagnostics = new ArrayList<>();
        double maximum = VesselBlockEntity.MAX_SIM_DTDT_K_PER_TICK;
        assertEquals(maximum, VesselBlockEntity.finiteClamped(1.0e12, -maximum, maximum, 0.0,
                "simDTdt", diagnostics), 0.0);
        assertEquals(-maximum, VesselBlockEntity.finiteClamped(-1.0e12, -maximum, maximum, 0.0,
                "simDTdt", diagnostics), 0.0);
        assertTrue(diagnostics.contains("nbt_clamped:simDTdt"));
        assertFalse(diagnostics.contains("nbt_invalid:simDTdt"));

        assertEquals("abc", VesselBlockEntity.boundedText("abc", 8, "conditions", diagnostics));
        assertEquals("abcde", VesselBlockEntity.boundedText("abcdefgh", 5, "conditions", diagnostics));
        assertTrue(diagnostics.contains("nbt_too_long:conditions"));
        assertEquals("", VesselBlockEntity.boundedText(null, 5, "conditions", diagnostics));
        assertTrue(VesselBlockEntity.MAX_SNAPSHOT_CONDITION_CHARS
                >= VesselBlockEntity.MAX_SNAPSHOT_TEXT_CHARS);
    }

    @Test
    void continuousSettingsRejectNonFiniteAndClampHugeValues()
    {
        CompoundTag tag = new CompoundTag();
        tag.putDouble(ContinuousProcessBlockEntity.TEMPERATURE_C, 350.0);
        tag.putDouble(ContinuousProcessBlockEntity.HEAT_DUTY_W, Double.NaN);
        tag.putDouble(ContinuousProcessBlockEntity.PRESSURE_PA, 1.0e12);
        tag.putDouble(ContinuousProcessBlockEntity.REFLUX_RATIO, Double.POSITIVE_INFINITY);
        tag.putDouble(ContinuousProcessBlockEntity.EXTRACT_K, -1.0e12);
        Map<String, Double> settings = new LinkedHashMap<>();
        List<String> diagnostics = new ArrayList<>();
        assertEquals(3, ContinuousProcessBlockEntity.readSettings(tag, settings, diagnostics));
        assertEquals(350.0, settings.get(ContinuousProcessBlockEntity.TEMPERATURE_C), 0.0);
        assertEquals(ContinuousProcessBlockEntity.MAX_SETTING_ABSOLUTE,
                settings.get(ContinuousProcessBlockEntity.PRESSURE_PA), 0.0);
        assertEquals(-ContinuousProcessBlockEntity.MAX_SETTING_ABSOLUTE,
                settings.get(ContinuousProcessBlockEntity.EXTRACT_K), 0.0);
        assertFalse(settings.containsKey(ContinuousProcessBlockEntity.HEAT_DUTY_W));
        assertFalse(settings.containsKey(ContinuousProcessBlockEntity.REFLUX_RATIO));
        assertEquals(4, diagnostics.size(), diagnostics.toString());
        assertTrue(diagnostics.contains("nbt_invalid:setting:heat_duty_w"), diagnostics.toString());
        assertTrue(diagnostics.contains("nbt_invalid:setting:reflux_ratio"), diagnostics.toString());
        assertTrue(diagnostics.contains("nbt_clamped:setting:pressure_pa"), diagnostics.toString());
        assertTrue(diagnostics.contains("nbt_clamped:setting:extract_k"), diagnostics.toString());
    }

    @Test
    void continuousSettingsReaderToleratesEmptyAndNullInput()
    {
        List<String> diagnostics = new ArrayList<>();
        Map<String, Double> settings = new LinkedHashMap<>();
        assertEquals(0, ContinuousProcessBlockEntity.readSettings(null, settings, diagnostics));
        assertEquals(0, ContinuousProcessBlockEntity.readSettings(new CompoundTag(), settings,
                diagnostics));
        assertEquals(0, ContinuousProcessBlockEntity.readSettings(new CompoundTag(), null,
                diagnostics));
        assertTrue(diagnostics.isEmpty());
        assertTrue(settings.isEmpty());
    }

    @Test
    void diagnosticBoundConstantsAreSane()
    {
        assertTrue(ContinuousProcessBlockEntity.MAX_LOAD_DIAGNOSTICS >= 4);
        assertTrue(ContinuousProcessBlockEntity.MAX_LOAD_DIAGNOSTIC_CHARS >= 64);
        assertTrue(ContinuousProcessBlockEntity.MAX_SYNCED_METRICS >= 16);
        assertTrue(Double.isFinite(ContinuousProcessBlockEntity.MAX_SETTING_ABSOLUTE));
        assertTrue(Double.isFinite(VesselBlockEntity.MAX_SIM_DTDT_K_PER_TICK));
    }
}
