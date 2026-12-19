package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Ideal mixer: several inlet streams combine into one outlet stream.
 *
 * <p>Rules, stated explicitly because they are part of the device contract:</p>
 * <ul>
 *   <li>component flows are summed, so the mixer conserves material exactly;</li>
 *   <li>outlet temperature is the total-molar-flow-weighted average of the
 *       connected inlets (mole weighting, as allowed by the P3.4 spec); when no
 *       inlet carries flow the outlet temperature falls back to the
 *       {@code outlet_temperature_k} parameter (default 298.15 K);</li>
 *   <li>outlet pressure is the <em>minimum</em> inlet pressure of all
 *       flow-carrying inlets (conservative manifold rule), falling back to
 *       {@code outlet_pressure_pa} (default 101325 Pa) when nothing flows.</li>
 * </ul>
 *
 * <p>An inlet port that is not connected is treated as zero flow; this lets a
 * manifold keep spare, valved-off branches without a topology error.</p>
 */
public final class MixerDevice extends AbstractFlowDevice
{
    public static final double DEFAULT_TEMPERATURE_K = 298.15;
    public static final double DEFAULT_PRESSURE_PA = 101_325.0;
    public static final String PARAMETER_OUTLET_TEMPERATURE = "outlet_temperature_k";
    public static final String PARAMETER_OUTLET_PRESSURE = "outlet_pressure_pa";

    private final int inletCount;
    private final Phase outletPhase;

    public MixerDevice(String id, int inletCount)
    {
        this(id, inletCount, Phase.LIQUID);
    }

    public MixerDevice(String id, int inletCount, Phase outletPhase)
    {
        super(id, buildPorts(inletCount, outletPhase));
        if (inletCount < 1)
            throw new IllegalArgumentException("a mixer needs at least one inlet, got " + inletCount);
        this.inletCount = inletCount;
        this.outletPhase = Objects.requireNonNull(outletPhase, "outlet phase");
    }

    private static List<PortSpec> buildPorts(int inletCount, Phase outletPhase)
    {
        Objects.requireNonNull(outletPhase, "outlet phase");
        List<PortSpec> ports = new ArrayList<>(Math.max(1, inletCount) + 1);
        for (int index = 0; index < inletCount; index++)
            ports.add(inlet(portName(index), portTypeFor(outletPhase)));
        ports.add(outlet("out", portTypeFor(outletPhase)));
        return ports;
    }

    /** Inlet port name at {@code index}. */
    public static String portName(int index)
    {
        return "in" + index;
    }

    public int inletCount()
    {
        return inletCount;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        LinkedHashMap<SpeciesId, Double> mixed = new LinkedHashMap<>();
        double weightedTemperature = 0.0;
        double totalFlow = 0.0;
        double minimumPressure = Double.POSITIVE_INFINITY;
        double pressureSum = 0.0;
        int connected = 0;
        int flowing = 0;

        for (int index = 0; index < inletCount; index++)
        {
            MaterialStream stream = input(context, portName(index));
            if (stream == null) continue;
            verifyStream(stream, "mixer inlet '" + portName(index) + "'");
            connected++;
            accumulateFlows(mixed, stream);
            double streamFlow = stream.totalMolarFlow();
            if (streamFlow > 0.0)
            {
                flowing++;
                weightedTemperature += stream.temperatureK() * streamFlow;
                totalFlow += streamFlow;
                minimumPressure = Math.min(minimumPressure, stream.pressurePa());
            }
            pressureSum += stream.pressurePa();
        }

        double temperatureK;
        if (totalFlow > 0.0)
        {
            temperatureK = weightedTemperature / totalFlow;
        }
        else
        {
            temperatureK = parameter(context, PARAMETER_OUTLET_TEMPERATURE, DEFAULT_TEMPERATURE_K);
            requirePositiveTemperature(temperatureK, PARAMETER_OUTLET_TEMPERATURE);
        }

        double pressurePa;
        if (flowing > 0 && Double.isFinite(minimumPressure))
        {
            pressurePa = minimumPressure;
        }
        else
        {
            pressurePa = parameter(context, PARAMETER_OUTLET_PRESSURE,
                    connected > 0 ? pressureSum / connected : DEFAULT_PRESSURE_PA);
            requireNonNegativePressure(pressurePa, PARAMETER_OUTLET_PRESSURE);
        }

        MutableMaterialStream out = output(context, "out");
        if (out != null) writeStream(out, mixed, temperatureK, pressurePa, outletPhase);
    }

    private void requirePositiveTemperature(double temperatureK, String what) throws DeviceException
    {
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + what + "' must be finite and > 0 K, got " + temperatureK);
    }

    private void requireNonNegativePressure(double pressurePa, String what) throws DeviceException
    {
        if (!Double.isFinite(pressurePa) || pressurePa < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + what + "' must be finite and >= 0 Pa, got " + pressurePa);
    }

    /** Read-only view of the outlet phase configured for this mixer. */
    public Phase outletPhase()
    {
        return outletPhase;
    }
}
