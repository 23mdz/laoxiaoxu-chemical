package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Rate-based gas absorber for one soluble solute species.
 *
 * <h2>Tier-1 model</h2>
 * <p>The absorber contacts a gas stream with a liquid solvent in a fixed
 * contact volume. For the declared solute the equilibrium liquid concentration
 * follows a solubility-form Henry law</p>
 * <pre>
 *   C* = H * p_solute            [mol/m3]
 *   J  = KLa * (C* - C)          [mol/(m3*s)]
 *   N  = J * V_contact           [mol/s]
 * </pre>
 * <p>{@code H} is the concentration/pressure solubility coefficient
 * (mol/(m3*Pa)), so <em>larger H absorbs more</em>. The once-through solvent is
 * treated as fresh ({@code C = 0}); loaded-solvent recycle is a later,
 * multi-stage model. The absorbed rate is then clamped by the physically
 * available amounts:</p>
 * <ul>
 *   <li>no more solute than the gas actually carries ({@code gas.molarFlow(solute)});</li>
 *   <li>no more solute than the design solvent circulation can carry; the
 *       circulation is the smaller of the connected solvent flow and
 *       {@code liquid_gas_ratio * total gas flow}, at one mol solute per mol
 *       solvent.</li>
 * </ul>
 *
 * <h2>Ports</h2>
 * <p>{@code gas_in} (GAS in), {@code solvent_in} (LIQUID in), {@code offgas}
 * (GAS out), {@code rich_liquid} (LIQUID out). Both outlets are written at the
 * parameter temperature; the offgas leaves at the operating pressure minus a
 * screening packing pressure drop, the rich liquid at the operating pressure.</p>
 *
 * <h2>Parameters</h2>
 * <ul>
 *   <li>{@code henry_constant} (c/p, mol/(m3*Pa), default 1e-4, &gt; 0);</li>
 *   <li>{@code kla_per_s} (default 0.01, &gt; 0);</li>
 *   <li>{@code contact_volume_m3} (default 1.0, &gt; 0);</li>
 *   <li>{@code liquid_gas_ratio} (design L/G, default 1.0, &gt; 0);</li>
 *   <li>{@code pressure_pa} (operating pressure, default gas inlet pressure, &gt; 0);</li>
 *   <li>{@code temperature_k} (default solvent inlet temperature, &gt; 0 K).</li>
 * </ul>
 * <p>Missing, non-finite or out-of-domain parameters fail with
 * {@link UnitOpDiagnostics#INVALID_PARAMETER}; the device never invents or
 * extrapolates a value silently.</p>
 */
public final class AbsorberDevice extends AbstractFlowDevice
{
    public static final String PORT_GAS_IN = "gas_in";
    public static final String PORT_SOLVENT_IN = "solvent_in";
    public static final String PORT_OFFGAS = "offgas";
    public static final String PORT_RICH_LIQUID = "rich_liquid";

    public static final String PARAMETER_HENRY_CONSTANT = "henry_constant";
    public static final String PARAMETER_KLA_PER_S = "kla_per_s";
    public static final String PARAMETER_CONTACT_VOLUME = "contact_volume_m3";
    public static final String PARAMETER_LIQUID_GAS_RATIO = "liquid_gas_ratio";
    public static final String PARAMETER_PRESSURE = "pressure_pa";
    public static final String PARAMETER_TEMPERATURE = "temperature_k";

    public static final double DEFAULT_HENRY_CONSTANT_MOL_PER_M3_PA = 1.0e-4;
    public static final double DEFAULT_KLA_PER_S = 1.0e-2;
    public static final double DEFAULT_CONTACT_VOLUME_M3 = 1.0;
    public static final double DEFAULT_LIQUID_GAS_RATIO = 1.0;

    /** Screening packing pressure drop per unit design L/G (Pa); tier-1 estimate. */
    public static final double PACKING_PRESSURE_DROP_PA_PER_LG_RATIO = 250.0;
    /** The offgas never drops below 10% of the operating pressure. */
    public static final double MAX_PRESSURE_DROP_FRACTION = 0.9;

    /** Stable diagnostic for an internal material-balance failure. */
    public static final String DIAGNOSTIC_MATERIAL_BALANCE = "ABSORBER_MATERIAL_BALANCE_FAILED";

    private static final double SOLVENT_MOL_SOLUTE_PER_MOL = 1.0;

    private final SpeciesId solute;
    private Result lastResult;

    public AbsorberDevice(String id, SpeciesId solute)
    {
        super(id, List.of(
                inlet(PORT_GAS_IN, PortType.GAS),
                inlet(PORT_SOLVENT_IN, PortType.LIQUID),
                outlet(PORT_OFFGAS, PortType.GAS),
                outlet(PORT_RICH_LIQUID, PortType.LIQUID)));
        this.solute = Objects.requireNonNull(solute, "solute species");
    }

    /** The single gas species whose absorption is modelled. */
    public SpeciesId solute()
    {
        return solute;
    }

    /** Immutable summary of the last solve step, or {@code null} before the first evaluation. */
    public Result lastResult()
    {
        return lastResult;
    }

    /**
     * Result of one absorber step.
     *
     * @param absorbedMolPerSecond              solute transferred from gas to liquid, mol/s
     * @param equilibriumConcentrationMolPerM3  C* = H * p_solute, mol/m3
     * @param pressureDropPa                    screening packing pressure drop, Pa
     * @param offgasPressurePa                  outlet gas pressure, Pa
     * @param temperatureK                      isothermal contact temperature, K
     */
    public record Result(double absorbedMolPerSecond, double equilibriumConcentrationMolPerM3,
                         double pressureDropPa, double offgasPressurePa, double temperatureK)
    {
        public Result
        {
            if (!Double.isFinite(absorbedMolPerSecond) || absorbedMolPerSecond < 0.0)
                throw new IllegalArgumentException("absorbed amount must be finite and >= 0");
            if (!Double.isFinite(equilibriumConcentrationMolPerM3) || equilibriumConcentrationMolPerM3 < 0.0)
                throw new IllegalArgumentException("equilibrium concentration must be finite and >= 0");
            if (!Double.isFinite(pressureDropPa) || pressureDropPa < 0.0)
                throw new IllegalArgumentException("pressure drop must be finite and >= 0");
            if (!Double.isFinite(offgasPressurePa) || offgasPressurePa < 0.0)
                throw new IllegalArgumentException("offgas pressure must be finite and >= 0");
            if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
                throw new IllegalArgumentException("temperature must be finite and > 0 K");
        }
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream gas = requireInput(context, PORT_GAS_IN);
        MaterialStream solvent = requireInput(context, PORT_SOLVENT_IN);
        verifyStream(gas, "absorber gas feed");
        verifyStream(solvent, "absorber solvent feed");

        double henryConstant = positiveParameter(context, PARAMETER_HENRY_CONSTANT,
                DEFAULT_HENRY_CONSTANT_MOL_PER_M3_PA);
        double klaPerSecond = positiveParameter(context, PARAMETER_KLA_PER_S, DEFAULT_KLA_PER_S);
        double contactVolumeM3 = positiveParameter(context, PARAMETER_CONTACT_VOLUME,
                DEFAULT_CONTACT_VOLUME_M3);
        double liquidGasRatio = positiveParameter(context, PARAMETER_LIQUID_GAS_RATIO,
                DEFAULT_LIQUID_GAS_RATIO);
        double pressurePa = positiveParameter(context, PARAMETER_PRESSURE, gas.pressurePa());
        double temperatureK = positiveParameter(context, PARAMETER_TEMPERATURE, solvent.temperatureK());

        double totalGasFlow = gas.totalMolarFlow();
        double soluteInGas = gas.molarFlow(solute);
        double soluteMoleFraction = totalGasFlow > 0.0 ? soluteInGas / totalGasFlow : 0.0;
        double solutePartialPressurePa = soluteMoleFraction * pressurePa;

        double equilibriumConcentration = henryConstant * solutePartialPressurePa;
        double fluxMolPerM3PerSecond = klaPerSecond * equilibriumConcentration;
        double absorbedMolPerSecond = fluxMolPerM3PerSecond * contactVolumeM3;

        double designSolventFlow = liquidGasRatio * totalGasFlow;
        double effectiveSolventFlow = Math.min(solvent.totalMolarFlow(), designSolventFlow);
        double solventCapacity = effectiveSolventFlow * SOLVENT_MOL_SOLUTE_PER_MOL;
        absorbedMolPerSecond = Math.min(absorbedMolPerSecond, Math.min(soluteInGas, solventCapacity));
        if (!Double.isFinite(absorbedMolPerSecond) || absorbedMolPerSecond < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "absorber computed an invalid absorbed amount " + absorbedMolPerSecond);

        double pressureDropPa = Math.min(pressurePa * MAX_PRESSURE_DROP_FRACTION,
                PACKING_PRESSURE_DROP_PA_PER_LG_RATIO * liquidGasRatio);
        if (!Double.isFinite(pressureDropPa) || pressureDropPa < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "absorber computed an invalid pressure drop " + pressureDropPa);
        double offgasPressurePa = pressurePa - pressureDropPa;

        Map<SpeciesId, Double> gasIn = flowsOf(gas);
        Map<SpeciesId, Double> solventIn = flowsOf(solvent);
        Map<SpeciesId, Double> offgas = new LinkedHashMap<>(gasIn);
        if (absorbedMolPerSecond > 0.0)
        {
            double remaining = offgas.getOrDefault(solute, 0.0) - absorbedMolPerSecond;
            if (remaining > 0.0) offgas.put(solute, remaining);
            else offgas.remove(solute);
        }
        Map<SpeciesId, Double> richLiquid = new LinkedHashMap<>(solventIn);
        if (absorbedMolPerSecond > 0.0)
            richLiquid.merge(solute, absorbedMolPerSecond, Double::sum);

        verifyMaterialBalance(gasIn, solventIn, offgas, richLiquid);

        MutableMaterialStream offgasOut = output(context, PORT_OFFGAS);
        MutableMaterialStream richLiquidOut = output(context, PORT_RICH_LIQUID);
        if (offgasOut != null)
            writeStream(offgasOut, offgas, temperatureK, offgasPressurePa, Phase.GAS);
        if (richLiquidOut != null)
            writeStream(richLiquidOut, richLiquid, temperatureK, pressurePa, Phase.LIQUID);

        lastResult = new Result(absorbedMolPerSecond, equilibriumConcentration, pressureDropPa,
                offgasPressurePa, temperatureK);
    }

    private void verifyMaterialBalance(Map<SpeciesId, Double> gasIn, Map<SpeciesId, Double> solventIn,
                                       Map<SpeciesId, Double> offgas,
                                       Map<SpeciesId, Double> richLiquid) throws DeviceException
    {
        Set<SpeciesId> species = new LinkedHashSet<>();
        species.addAll(gasIn.keySet());
        species.addAll(solventIn.keySet());
        species.addAll(offgas.keySet());
        species.addAll(richLiquid.keySet());
        for (SpeciesId component : species)
        {
            double input = gasIn.getOrDefault(component, 0.0) + solventIn.getOrDefault(component, 0.0);
            double output = offgas.getOrDefault(component, 0.0)
                    + richLiquid.getOrDefault(component, 0.0);
            double tolerance = 1.0e-12 + 1.0e-9 * Math.max(1.0, Math.abs(input));
            if (Math.abs(input - output) > tolerance)
                throw failure(DIAGNOSTIC_MATERIAL_BALANCE,
                        "absorber material balance is not closed for " + component + ": in " + input
                                + ", out " + output + " (tolerance " + tolerance + ")");
        }
    }
}
