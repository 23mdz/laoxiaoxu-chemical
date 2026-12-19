package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * Steady-flow gas compressor.
 *
 * <p>Single-stage isentropic model with an efficiency correction:</p>
 *
 * <pre>{@code
 * T_out = T_in * (r^((gamma-1)/gamma) - 1) / eta + T_in
 * P_out = P_in * r
 * W_shaft = n_dot * cp * (T_out - T_in)
 * }</pre>
 *
 * <p>The power is computed from the <em>actual</em> temperature rise, i.e. after
 * the single {@code 1/eta} already present in {@code T_out}. Dividing the power
 * by {@code eta} again would double-count the efficiency loss and is explicitly
 * wrong.</p>
 *
 * <p>Ports: {@code gas_in}/{@code gas_out} are GAS; {@code power} is an ENERGY
 * input. {@link DeviceContext} does not carry {@code EnergyFlow} yet, so the
 * fallback {@code power_w} parameter is accepted as the available shaft power:
 * when it is positive and smaller than the calculated demand the device fails
 * with {@link UnitOpDiagnostics#INVALID_PARAMETER} instead of pretending the
 * compressor can run. Without {@code power_w} the demand is only reported
 * through {@link #lastPowerW()}.</p>
 *
 * <p>Parameters: {@code pressure_ratio} (&gt;= 1), {@code isentropic_efficiency}
 * (0, 1], {@code inlet_temperature_k} (&gt; 0, defaults to the stream
 * temperature), {@code cp_j_per_mol_k} (&gt; 0) and {@code gamma} (&gt; 1). A
 * zero-flow stream passes through with zero power (an idle compressor is not a
 * failure).</p>
 */
public final class CompressorDevice extends AbstractFlowDevice
{
    public static final String PORT_GAS_IN = "gas_in";
    public static final String PORT_GAS_OUT = "gas_out";
    public static final String PORT_POWER = "power";

    public static final String PARAMETER_PRESSURE_RATIO = "pressure_ratio";
    public static final String PARAMETER_ISENTROPIC_EFFICIENCY = "isentropic_efficiency";
    public static final String PARAMETER_INLET_TEMPERATURE = "inlet_temperature_k";
    public static final String PARAMETER_CP = "cp_j_per_mol_k";
    public static final String PARAMETER_GAMMA = "gamma";
    public static final String PARAMETER_POWER = "power_w";

    public static final double DEFAULT_PRESSURE_RATIO = 2.0;
    public static final double DEFAULT_ISENTROPIC_EFFICIENCY = 0.8;
    public static final double DEFAULT_CP_J_PER_MOL_K = 29.1;
    public static final double DEFAULT_GAMMA = 1.4;

    private double lastPowerW = Double.NaN;
    private double lastOutletTemperatureK = Double.NaN;

    public CompressorDevice(String id)
    {
        super(id, List.of(
                inlet(PORT_GAS_IN, PortType.GAS),
                outlet(PORT_GAS_OUT, PortType.GAS),
                new PortSpec(PORT_POWER, PortType.ENERGY, PortDirection.IN,
                        ADVISORY_PORT_CAPACITY, false)));
    }

    /** Shaft power of the last successful evaluation, W (NaN before the first call). */
    public double lastPowerW()
    {
        return lastPowerW;
    }

    /** Outlet temperature of the last successful evaluation, K (NaN before the first call). */
    public double lastOutletTemperatureK()
    {
        return lastOutletTemperatureK;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream in = requireInput(context, PORT_GAS_IN);
        verifyStream(in, "compressor gas inlet");
        if (in.phase() != Phase.GAS)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "compressor gas_in must be a GAS stream, got " + in.phase());
        MutableMaterialStream out = output(context, PORT_GAS_OUT);

        double pressureRatio = parameter(context, PARAMETER_PRESSURE_RATIO, DEFAULT_PRESSURE_RATIO);
        if (pressureRatio < 1.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "pressure_ratio must be >= 1, got " + pressureRatio);
        double efficiency = parameter(context, PARAMETER_ISENTROPIC_EFFICIENCY,
                DEFAULT_ISENTROPIC_EFFICIENCY);
        if (!(efficiency > 0.0) || efficiency > 1.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "isentropic_efficiency must be within (0, 1], got " + efficiency);
        double cp = positiveParameter(context, PARAMETER_CP, DEFAULT_CP_J_PER_MOL_K);
        double gamma = parameter(context, PARAMETER_GAMMA, DEFAULT_GAMMA);
        if (!(gamma > 1.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "gamma must be > 1, got " + gamma);
        double inletTemperature = positiveParameter(context, PARAMETER_INLET_TEMPERATURE,
                in.temperatureK());

        double exponent = (gamma - 1.0) / gamma;
        double isentropicFactor = Math.pow(pressureRatio, exponent) - 1.0;
        if (!Double.isFinite(isentropicFactor) || isentropicFactor < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "non-finite isentropic temperature rise for pressure_ratio " + pressureRatio
                            + " and gamma " + gamma);
        // One efficiency division: the actual (not isentropic) temperature rise.
        double outletTemperature = inletTemperature
                + inletTemperature * isentropicFactor / efficiency;
        if (!Double.isFinite(outletTemperature) || outletTemperature <= 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    "compressor outlet temperature is not finite/positive: " + outletTemperature);
        double outletPressure = in.pressurePa() * pressureRatio;
        if (!Double.isFinite(outletPressure))
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    "compressor outlet pressure is not finite: " + outletPressure);

        double molarFlow = in.totalMolarFlow();
        double powerW = molarFlow * cp * (outletTemperature - inletTemperature);
        if (!Double.isFinite(powerW) || powerW < 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    "compressor power is not finite/positive: " + powerW);

        Double availablePower = context.parameters().get(PARAMETER_POWER);
        if (availablePower != null)
        {
            if (!Double.isFinite(availablePower) || availablePower < 0.0)
                throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                        "power_w must be finite and >= 0, got " + availablePower);
            if (availablePower > 0.0 && powerW > availablePower * (1.0 + 1.0e-9))
                throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                        "compressor requires " + powerW + " W but power_w provides only "
                                + availablePower + " W (EnergyFlow is unavailable)");
        }

        lastPowerW = powerW;
        lastOutletTemperatureK = outletTemperature;
        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>(flowsOf(in));
        if (out != null)
            writeStream(out, flows, outletTemperature, outletPressure, in.phase());
    }
}
