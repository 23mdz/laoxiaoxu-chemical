package com.chemical.core.unitop.pfr;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.List;
import java.util.Map;

/**
 * Immutable snapshot of one PFR solve step (the series-of-CSTR profile).
 *
 * <p>This is the evidence/diagnostic view of {@link PfrDevice}: the per-segment
 * temperature, holdup and molar flows, plus the device-level residence time,
 * pressure and energy flows. It is deliberately built from the device's arrays
 * on demand ({@link PfrDevice#lastResult()}), so a solve step does not pay for
 * map/list allocation. The values are core units (K, Pa, mol, mol/s, W).</p>
 *
 * <p>Energy accounting: {@link #inletEnthalpyW()} is the feed enthalpy flow,
 * {@link #outletEnthalpyW()} is the outlet enthalpy flow at the last segment,
 * and {@link #externalDutyW()} is the duty parameter that was supplied. At
 * steady state the steady-flow energy balance is
 * {@code inletEnthalpyW + externalDutyW = outletEnthalpyW} (adiabatic or duty
 * modes); {@link #impliedUtilityDutyW()} is the utility duty implied by the
 * reported enthalpy change and is non-zero only for the isothermal mode.</p>
 */
public record PfrResult(int segmentCount,
                        double residenceTimeSeconds,
                        double inletTotalMolarFlowPerSecond,
                        double outletTotalMolarFlowPerSecond,
                        double pressurePa,
                        double inletEnthalpyW,
                        double outletEnthalpyW,
                        double externalDutyW,
                        boolean isothermal,
                        List<SegmentState> segments)
{
    public PfrResult
    {
        if (segmentCount < PfrDevice.MIN_SEGMENT_COUNT || segmentCount > PfrDevice.MAX_SEGMENT_COUNT)
            throw new IllegalArgumentException("segment count must be within " + PfrDevice.MIN_SEGMENT_COUNT + ".."
                    + PfrDevice.MAX_SEGMENT_COUNT + ", got " + segmentCount);
        if (!Double.isFinite(residenceTimeSeconds) || !(residenceTimeSeconds > 0.0))
            throw new IllegalArgumentException("residence time must be finite and > 0 s, got " + residenceTimeSeconds);
        if (!Double.isFinite(inletTotalMolarFlowPerSecond) || !(inletTotalMolarFlowPerSecond > 0.0))
            throw new IllegalArgumentException("inlet total flow must be finite and > 0 mol/s, got "
                    + inletTotalMolarFlowPerSecond);
        if (!Double.isFinite(outletTotalMolarFlowPerSecond) || outletTotalMolarFlowPerSecond < 0.0)
            throw new IllegalArgumentException("outlet total flow must be finite and >= 0 mol/s, got "
                    + outletTotalMolarFlowPerSecond);
        if (!Double.isFinite(pressurePa) || !(pressurePa > 0.0))
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa, got " + pressurePa);
        if (!Double.isFinite(inletEnthalpyW) || !Double.isFinite(outletEnthalpyW)
                || !Double.isFinite(externalDutyW))
            throw new IllegalArgumentException("energy flows must be finite");
        segments = List.copyOf(segments);
        if (segments.size() != segmentCount)
            throw new IllegalArgumentException("expected " + segmentCount + " segment states, got " + segments.size());
    }

    /** One segment of the cascade (index 0 = inlet segment). */
    public SegmentState segment(int index)
    {
        return segments.get(index);
    }

    /** Temperature of the last segment, which is the device outlet temperature, K. */
    public double outletTemperatureK()
    {
        return segments.get(segments.size() - 1).temperatureK();
    }

    /**
     * Utility duty implied by the reported enthalpy change, W (positive into the
     * reactor). Zero within solver tolerance in adiabatic/duty mode; equal to
     * {@code outletEnthalpyW - inletEnthalpyW} in isothermal mode.
     */
    public double impliedUtilityDutyW()
    {
        return outletEnthalpyW - inletEnthalpyW - externalDutyW;
    }

    /**
     * State of one cascade segment. {@code holdupMol} is the total molar holdup
     * of the segment (constant across segments by the equal-holdup assumption),
     * and {@code molarFlowMolPerSecond} is the segment outlet flow.
     */
    public record SegmentState(int index,
                               double temperatureK,
                               double holdupMol,
                               Map<SpeciesId, Double> molarFlowMolPerSecond)
    {
        public SegmentState
        {
            if (index < 0) throw new IllegalArgumentException("segment index must be >= 0, got " + index);
            if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
                throw new IllegalArgumentException("segment temperature must be finite and > 0 K, got " + temperatureK);
            if (!Double.isFinite(holdupMol) || !(holdupMol > 0.0))
                throw new IllegalArgumentException("segment holdup must be finite and > 0 mol, got " + holdupMol);
            for (Map.Entry<SpeciesId, Double> entry : molarFlowMolPerSecond.entrySet())
            {
                if (entry.getKey() == null || entry.getValue() == null
                        || !Double.isFinite(entry.getValue()) || entry.getValue() < 0.0)
                    throw new IllegalArgumentException("segment flows must be finite and >= 0 mol/s");
            }
            molarFlowMolPerSecond = Map.copyOf(molarFlowMolPerSecond);
        }

        public double totalMolarFlowPerSecond()
        {
            double total = 0.0;
            for (double flow : molarFlowMolPerSecond.values()) total += flow;
            return total;
        }
    }
}
