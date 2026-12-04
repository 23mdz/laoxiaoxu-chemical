package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.thermo.ThermoApi;

import java.util.List;
import java.util.Map;

/**
 * Counter-flow heat exchanger between a hot and a cold stream.
 *
 * <p>Heat duty is either given directly ({@code duty_w}, positive means heat is
 * removed from the hot side and delivered to the cold side) or computed from
 * {@code ua_w_per_k} with the counter-flow log-mean temperature difference. The
 * duty is iterated because both outlet temperatures depend on it; the iteration
 * is damped and bounded, and failure to converge is reported, never silently
 * replaced by a default.</p>
 *
 * <p>Both outlet temperatures are solved from the shared tier-1 enthalpy service,
 * so the energy balance closes exactly:</p>
 *
 * <pre>H_hot,out = H_hot,in - Q,  H_cold,out = H_cold,in + Q</pre>
 *
 * <p>Ports: {@code hot_in}, {@code cold_in}, {@code hot_out}, {@code cold_out}.
 * Temperatures are required to satisfy {@code T_hot,in > T_cold,in}; a stream
 * with zero flow is reported instead of dividing by zero.</p>
 */
public final class HeatExchangerDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_UA = "ua_w_per_k";
    public static final String PARAMETER_DUTY = "duty_w";
    public static final String PARAMETER_HOT_OUTLET_PRESSURE = "hot_outlet_pressure_pa";
    public static final String PARAMETER_COLD_OUTLET_PRESSURE = "cold_outlet_pressure_pa";

    private static final int MAX_DUTY_ITERATIONS = 200;
    private static final double RELATIVE_DUTY_TOLERANCE = 1.0e-10;

    private final ThermoApi.EnthalpyService enthalpyService;
    private final double defaultUaWPerK;

    public HeatExchangerDevice(String id, ThermoApi.EnthalpyService enthalpyService, double uaWPerK)
    {
        super(id, List.<PortSpec>of(
                inlet("hot_in"), inlet("cold_in"),
                outlet("hot_out", com.chemical.core.flowsheet.FlowsheetApi.PortType.LIQUID),
                outlet("cold_out", com.chemical.core.flowsheet.FlowsheetApi.PortType.LIQUID)));
        if (enthalpyService == null) throw new IllegalArgumentException("enthalpy service is required");
        if (!Double.isFinite(uaWPerK) || uaWPerK < 0.0)
            throw new IllegalArgumentException("heat-exchanger UA must be finite and >= 0 W/K, got " + uaWPerK);
        this.enthalpyService = enthalpyService;
        this.defaultUaWPerK = uaWPerK;
    }

    public ThermoApi.EnthalpyService enthalpyService()
    {
        return enthalpyService;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream hotIn = requireInput(context, "hot_in");
        MaterialStream coldIn = requireInput(context, "cold_in");
        verifyStream(hotIn, "heat-exchanger hot inlet");
        verifyStream(coldIn, "heat-exchanger cold inlet");

        double hotFlow = hotIn.totalMolarFlow();
        double coldFlow = coldIn.totalMolarFlow();
        if (!(hotFlow > 0.0) || !(coldFlow > 0.0))
        {
            throw failure(UnitOpDiagnostics.HX_NO_FLOW,
                    "heat exchanger '" + id() + "' needs positive flow on both sides, got hot="
                            + hotFlow + " mol/s, cold=" + coldFlow + " mol/s");
        }
        if (!(hotIn.temperatureK() > coldIn.temperatureK()))
        {
            throw failure(UnitOpDiagnostics.HX_TEMPERATURE_CROSS,
                    "heat exchanger '" + id() + "' hot inlet " + hotIn.temperatureK()
                            + " K is not hotter than the cold inlet " + coldIn.temperatureK() + " K");
        }

        Map<SpeciesId, Double> hotFlows = flowsOf(hotIn);
        Map<SpeciesId, Double> coldFlows = flowsOf(coldIn);
        Phase hotPhase = hotIn.phase();
        Phase coldPhase = coldIn.phase();
        double hotPressureOut = parameter(context, PARAMETER_HOT_OUTLET_PRESSURE, hotIn.pressurePa());
        double coldPressureOut = parameter(context, PARAMETER_COLD_OUTLET_PRESSURE, coldIn.pressurePa());
        requirePressure(hotPressureOut, PARAMETER_HOT_OUTLET_PRESSURE);
        requirePressure(coldPressureOut, PARAMETER_COLD_OUTLET_PRESSURE);

        double hotEnthalpyIn = enthalpyFlow(enthalpyService, hotIn);
        double coldEnthalpyIn = enthalpyFlow(enthalpyService, coldIn);

        double duty;
        if (context.parameters().containsKey(PARAMETER_DUTY))
        {
            duty = parameter(context, PARAMETER_DUTY, 0.0);
        }
        else
        {
            double ua = nonNegativeParameter(context, PARAMETER_UA, defaultUaWPerK);
            if (ua == 0.0)
            {
                duty = 0.0;
            }
            else
            {
                duty = solveDuty(ua, hotFlows, coldFlows, hotPhase, coldPhase,
                        hotIn.temperatureK(), coldIn.temperatureK(),
                        hotEnthalpyIn, coldEnthalpyIn, hotPressureOut, coldPressureOut);
            }
        }

        double hotTemperatureOut = EnthalpyTemperatureSolver.solveTemperature(
                enthalpyService, hotFlows, hotPhase, hotPressureOut, hotEnthalpyIn - duty,
                hotIn.temperatureK());
        double coldTemperatureOut = EnthalpyTemperatureSolver.solveTemperature(
                enthalpyService, coldFlows, coldPhase, coldPressureOut, coldEnthalpyIn + duty,
                coldIn.temperatureK());

        MutableMaterialStream hotOut = output(context, "hot_out");
        MutableMaterialStream coldOut = output(context, "cold_out");
        if (hotOut != null) writeStream(hotOut, hotFlows, hotTemperatureOut, hotPressureOut, hotPhase);
        if (coldOut != null) writeStream(coldOut, coldFlows, coldTemperatureOut, coldPressureOut, coldPhase);
    }

    /**
     * Solves {@code Q = UA * LMTD(Q)} by bisection. LMTD is monotone decreasing in
     * Q (both terminal differences shrink as duty rises), the residual
     * {@code UA*LMTD - Q} is therefore monotone decreasing, and the bracket
     * starts at {@code Q = 0} (positive residual) and expands until the residual
     * becomes non-positive or the state stops being evaluable.
     */
    private double solveDuty(double ua,
                             Map<SpeciesId, Double> hotFlows,
                             Map<SpeciesId, Double> coldFlows,
                             Phase hotPhase,
                             Phase coldPhase,
                             double hotTemperatureIn,
                             double coldTemperatureIn,
                             double hotEnthalpyIn,
                             double coldEnthalpyIn,
                             double hotPressure,
                             double coldPressure)
    {
        double deltaTIn = hotTemperatureIn - coldTemperatureIn;
        double low = 0.0;
        double high = Math.max(ua * deltaTIn, 1.0e-12);
        Double highResidual = dutyResidual(high, ua, hotFlows, coldFlows, hotPhase, coldPhase,
                hotTemperatureIn, coldTemperatureIn, hotEnthalpyIn, coldEnthalpyIn,
                hotPressure, coldPressure);
        int expansions = 0;
        while (highResidual != null && highResidual > 0.0 && expansions < 64)
        {
            high *= 2.0;
            highResidual = dutyResidual(high, ua, hotFlows, coldFlows, hotPhase, coldPhase,
                    hotTemperatureIn, coldTemperatureIn, hotEnthalpyIn, coldEnthalpyIn,
                    hotPressure, coldPressure);
            expansions++;
        }
        if (highResidual != null && highResidual > 0.0)
        {
            throw new UnitOpException(UnitOpDiagnostics.HX_NOT_CONVERGED,
                    "could not bracket a heat-exchanger duty up to " + high + " W");
        }

        for (int iteration = 0; iteration < MAX_DUTY_ITERATIONS; iteration++)
        {
            if (high - low <= RELATIVE_DUTY_TOLERANCE * Math.max(1.0, Math.abs(high))) break;
            double middle = 0.5 * (low + high);
            Double residual = dutyResidual(middle, ua, hotFlows, coldFlows, hotPhase, coldPhase,
                    hotTemperatureIn, coldTemperatureIn, hotEnthalpyIn, coldEnthalpyIn,
                    hotPressure, coldPressure);
            if (residual == null || residual <= 0.0) high = middle;
            else low = middle;
        }
        double duty = 0.5 * (low + high);
        Double residual = dutyResidual(duty, ua, hotFlows, coldFlows, hotPhase, coldPhase,
                hotTemperatureIn, coldTemperatureIn, hotEnthalpyIn, coldEnthalpyIn,
                hotPressure, coldPressure);
        if (residual == null
                || Math.abs(residual) > 1.0e-6 * Math.max(1.0, Math.abs(duty)))
        {
            throw new UnitOpException(UnitOpDiagnostics.HX_NOT_CONVERGED,
                    "heat-exchanger duty did not converge: residual " + residual
                            + " W at duty " + duty + " W");
        }
        return duty;
    }

    /**
     * @return {@code UA*LMTD - Q}, or {@code null} when Q drives an outlet
     *         temperature outside the evaluable range (treated as "too much duty")
     */
    private Double dutyResidual(double duty,
                                double ua,
                                Map<SpeciesId, Double> hotFlows,
                                Map<SpeciesId, Double> coldFlows,
                                Phase hotPhase,
                                Phase coldPhase,
                                double hotTemperatureIn,
                                double coldTemperatureIn,
                                double hotEnthalpyIn,
                                double coldEnthalpyIn,
                                double hotPressure,
                                double coldPressure)
    {
        double hotTemperatureOut;
        double coldTemperatureOut;
        try
        {
            hotTemperatureOut = EnthalpyTemperatureSolver.solveTemperature(
                    enthalpyService, hotFlows, hotPhase, hotPressure, hotEnthalpyIn - duty,
                    hotTemperatureIn);
            coldTemperatureOut = EnthalpyTemperatureSolver.solveTemperature(
                    enthalpyService, coldFlows, coldPhase, coldPressure, coldEnthalpyIn + duty,
                    coldTemperatureIn);
        }
        catch (UnitOpException exception)
        {
            if (UnitOpDiagnostics.THERMO_UNAVAILABLE.equals(exception.diagnosticCode()))
                throw exception;
            return null;
        }
        double hotEndDifference = hotTemperatureIn - coldTemperatureOut;
        double coldEndDifference = hotTemperatureOut - coldTemperatureIn;
        if (!(hotEndDifference > 0.0) || !(coldEndDifference > 0.0)) return null;
        double logMean;
        // Near-equal end differences: the log-mean formula loses all precision
        // (log of a ratio very close to 1). The arithmetic mean is accurate to
        // O(relative difference^2), far below the resolver tolerance.
        if (Math.abs(hotEndDifference - coldEndDifference)
                <= 1.0e-6 * Math.max(hotEndDifference, coldEndDifference))
        {
            logMean = 0.5 * (hotEndDifference + coldEndDifference);
        }
        else
        {
            logMean = (hotEndDifference - coldEndDifference)
                    / Math.log(hotEndDifference / coldEndDifference);
        }
        if (!Double.isFinite(logMean) || !(logMean > 0.0)) return null;
        return ua * logMean - duty;
    }

    private void requirePressure(double pressurePa, String what) throws DeviceException
    {
        if (!Double.isFinite(pressurePa) || pressurePa < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + what + "' must be finite and >= 0 Pa, got " + pressurePa);
    }
}

