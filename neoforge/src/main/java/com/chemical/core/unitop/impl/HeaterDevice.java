package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.thermo.ThermoApi;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Steady-flow heater/cooler with a fixed duty.
 *
 * <p>The outlet temperature is the temperature at which the same composition and
 * molar flow carries {@code H_in + Q}; it is solved with the shared
 * {@link ThermoApi.EnthalpyService} (never with a hard-coded heat capacity), so
 * the energy balance closes by construction:</p>
 *
 * <pre>sum_out n_dot*h(T_out) = sum_in n_dot*h(T_in) + Q</pre>
 *
 * <p>The phase does not change at tier 1: a phase change must be modelled by the
 * flash drum. If the requested duty needs a temperature outside the declared
 * property range the device fails with a diagnostic instead of extrapolating.
 * Parameters: {@code duty_w} (W, positive heats the stream; default from the
 * constructor) and an optional {@code outlet_pressure_pa}.</p>
 */
public final class HeaterDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_DUTY = "duty_w";
    public static final String PARAMETER_OUTLET_PRESSURE = "outlet_pressure_pa";

    private final ThermoApi.EnthalpyService enthalpyService;
    private final double defaultDutyW;

    public HeaterDevice(String id, ThermoApi.EnthalpyService enthalpyService, double dutyW)
    {
        super(id, List.<PortSpec>of(inlet("in"), outlet("out",
                com.chemical.core.flowsheet.FlowsheetApi.PortType.LIQUID)));
        if (enthalpyService == null) throw new IllegalArgumentException("enthalpy service is required");
        if (!Double.isFinite(dutyW))
            throw new IllegalArgumentException("heater duty must be finite, got " + dutyW);
        this.enthalpyService = enthalpyService;
        this.defaultDutyW = dutyW;
    }

    public ThermoApi.EnthalpyService enthalpyService()
    {
        return enthalpyService;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream in = requireInput(context, "in");
        verifyStream(in, "heater inlet");
        MutableMaterialStream out = output(context, "out");

        double duty = parameter(context, PARAMETER_DUTY, defaultDutyW);
        double pressureOut = parameter(context, PARAMETER_OUTLET_PRESSURE, in.pressurePa());
        if (!Double.isFinite(pressureOut) || pressureOut < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "heater outlet pressure must be finite and >= 0 Pa, got " + pressureOut);

        Map<SpeciesId, Double> flows = flowsOf(in);
        Phase phase = in.phase();
        if (flows.isEmpty() || !(in.totalMolarFlow() > 0.0))
        {
            if (out != null) writeStream(out, flows, in.temperatureK(), pressureOut, phase);
            return;
        }

        double inletEnthalpyW = enthalpyFlow(enthalpyService, in);
        double outletTemperature = EnthalpyTemperatureSolver.solveTemperature(
                enthalpyService, flows, phase, pressureOut, inletEnthalpyW + duty, in.temperatureK());

        if (out != null)
        {
            LinkedHashMap<SpeciesId, Double> ordered = new LinkedHashMap<>(flows);
            writeStream(out, ordered, outletTemperature, pressureOut, phase);
        }
    }
}
