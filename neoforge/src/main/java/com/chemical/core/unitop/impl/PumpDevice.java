package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * Pressure-boosting pump on a connected stream.
 *
 * <p>Tier-1 model: the pump is a pressure boundary, not a new material source.
 * It passes the suction composition, flow, temperature and phase through
 * unchanged and raises the static pressure by its head (or to an explicitly
 * requested discharge pressure). This keeps the device mass-conservative;
 * the actual volumetric throughput is imposed by the upstream hydraulics, which
 * is also why no invented density is needed.</p>
 *
 * <ul>
 *   <li>{@code head_pa} (default constructor value) is added to the suction
 *       pressure, unless {@code outlet_pressure_pa} &gt; 0 is given;</li>
 *   <li>{@code running = 0} stops the machine: the outlet is empty (no flow);</li>
 *   <li>an energised pump with zero suction flow fails with
 *       {@link UnitOpDiagnostics#PUMP_DRY_RUN};</li>
 *   <li>a discharge above {@code max_discharge_pressure_pa} (&gt; 0) fails with
 *       {@link UnitOpDiagnostics#PUMP_OVERPRESSURE};</li>
 *   <li>a pump without a connected suction port fails with
 *       {@link UnitOpDiagnostics#MISSING_INPUT}.</li>
 * </ul>
 */
public final class PumpDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_HEAD = "head_pa";
    public static final String PARAMETER_OUTLET_PRESSURE = "outlet_pressure_pa";
    public static final String PARAMETER_MAX_DISCHARGE_PRESSURE = "max_discharge_pressure_pa";
    public static final String PARAMETER_RUNNING = "running";

    private final double defaultHeadPa;

    public PumpDevice(String id, double headPa)
    {
        super(id, List.<PortSpec>of(inlet("in"), outlet("out",
                com.chemical.core.flowsheet.FlowsheetApi.PortType.LIQUID)));
        if (!Double.isFinite(headPa) || headPa < 0.0)
            throw new IllegalArgumentException("pump head must be finite and >= 0 Pa, got " + headPa);
        this.defaultHeadPa = headPa;
    }

    public double headPa()
    {
        return defaultHeadPa;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MutableMaterialStream out = output(context, "out");
        boolean running = flag(context, PARAMETER_RUNNING, true);
        if (!running)
        {
            if (out != null) out.clear();
            return;
        }

        MaterialStream in = requireInput(context, "in");
        verifyStream(in, "pump suction");
        double suctionFlow = in.totalMolarFlow();
        if (!(suctionFlow > 0.0))
        {
            throw failure(UnitOpDiagnostics.PUMP_DRY_RUN,
                    "pump '" + id() + "' is running but its suction stream has zero molar flow");
        }

        double head = nonNegativeParameter(context, PARAMETER_HEAD, defaultHeadPa);
        double requestedDischarge = parameter(context, PARAMETER_OUTLET_PRESSURE, 0.0);
        if (!Double.isFinite(requestedDischarge) || requestedDischarge < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "outlet_pressure_pa must be finite and >= 0 Pa, got " + requestedDischarge);
        double discharge = requestedDischarge > 0.0
                ? requestedDischarge
                : in.pressurePa() + head;

        double maximumDischarge = nonNegativeParameter(context, PARAMETER_MAX_DISCHARGE_PRESSURE, 0.0);
        if (maximumDischarge > 0.0 && discharge > maximumDischarge + 1.0e-9)
        {
            throw failure(UnitOpDiagnostics.PUMP_OVERPRESSURE,
                    "pump '" + id() + "' discharge pressure " + discharge + " Pa exceeds the maximum "
                            + maximumDischarge + " Pa");
        }

        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>(flowsOf(in));
        if (out != null) writeStream(out, flows, in.temperatureK(), discharge, in.phase());
    }
}
