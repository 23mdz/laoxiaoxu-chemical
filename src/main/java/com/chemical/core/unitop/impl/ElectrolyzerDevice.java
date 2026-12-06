package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Core chlor-alkali electrolyser: brine in, chlorine at the anode, hydrogen
 * and sodium hydroxide at the cathode.
 *
 * <p>Electron accounting for one solve step:</p>
 *
 * <pre>{@code
 * Q   = I * dt                    (C)
 * n_e = Q / F                     (mol electrons, F = 96485.33212 C/mol)
 * Cl2 = eta * n_e / 2             (2 Cl- -> Cl2 + 2 e-)
 * H2  = eta * n_e / 2             (2 H2O + 2 e- -> H2 + 2 OH-)
 * NaOH= eta * n_e * f_Na          (Na+ migration carries f_Na of the charge)
 * }</pre>
 *
 * <p>The anode and cathode products are balanced independently: chlorine only
 * ever leaves through {@code anode_gas_out}, hydrogen only through
 * {@code cathode_gas_out}. Sodium hydroxide leaves dissolved in
 * {@code cathode_liquid_out}; the spent brine leaves through
 * {@code depleted_brine_out} (falling back to {@code anode_liquid_out} when the
 * depleted outlet is not connected). Products are limited by the chloride,
 * sodium and water actually available in the step, so the device never creates
 * material that is not in the feed.</p>
 *
 * <p>Parameters: {@code current_a} (&gt;= 0), {@code voltage_v} (&gt; 0),
 * {@code faradaic_efficiency} in (0, 1] and {@code membrane_na_fraction} in
 * [0, 1]. The last four fields of {@link ElectronLedger} are the step product
 * amounts, not rates; the output streams carry the corresponding mol/s.</p>
 *
 * <p>Limitation: the liquid model keeps the remaining brine inventory after
 * removing consumed chloride/water and the sodium that leaves as NaOH. It does
 * not model anolyte/catholyte recycle or membrane water drag; those would need
 * a dedicated multi-compartment model.</p>
 */
public final class ElectrolyzerDevice extends AbstractFlowDevice
{
    public static final String PORT_BRINE_IN = "brine_in";
    public static final String PORT_ANODE_LIQUID_OUT = "anode_liquid_out";
    public static final String PORT_ANODE_GAS_OUT = "anode_gas_out";
    public static final String PORT_CATHODE_LIQUID_OUT = "cathode_liquid_out";
    public static final String PORT_CATHODE_GAS_OUT = "cathode_gas_out";
    public static final String PORT_DEPLETED_BRINE_OUT = "depleted_brine_out";

    public static final String PARAMETER_CURRENT = "current_a";
    public static final String PARAMETER_VOLTAGE = "voltage_v";
    public static final String PARAMETER_FARADAIC_EFFICIENCY = "faradaic_efficiency";
    public static final String PARAMETER_MEMBRANE_NA_FRACTION = "membrane_na_fraction";

    /** Faraday constant, C/mol. */
    public static final double FARADAY_C_PER_MOL = 96_485.33212;
    /** Electrons per chlorine molecule (2 Cl- -> Cl2 + 2 e-). */
    public static final int ELECTRONS_PER_CHLORINE = 2;
    /** Electrons per hydrogen molecule (2 H2O + 2 e- -> H2 + 2 OH-). */
    public static final int ELECTRONS_PER_HYDROGEN = 2;

    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId SODIUM_CHLORIDE = new SpeciesId("sodium_chloride");
    private static final SpeciesId CHLORIDE = new SpeciesId("chloride");
    private static final SpeciesId SODIUM_ION = new SpeciesId("sodium_ion");
    private static final SpeciesId CHLORINE = new SpeciesId("chlorine");
    private static final SpeciesId HYDROGEN = new SpeciesId("hydrogen");
    private static final SpeciesId SODIUM_HYDROXIDE = new SpeciesId("sodium_hydroxide");

    private ElectronLedger lastLedger = ElectronLedger.ZERO;

    public ElectrolyzerDevice(String id)
    {
        super(id, List.of(
                inlet(PORT_BRINE_IN, PortType.LIQUID),
                outlet(PORT_ANODE_LIQUID_OUT, PortType.LIQUID),
                outlet(PORT_ANODE_GAS_OUT, PortType.GAS),
                outlet(PORT_CATHODE_LIQUID_OUT, PortType.LIQUID),
                outlet(PORT_CATHODE_GAS_OUT, PortType.GAS),
                outlet(PORT_DEPLETED_BRINE_OUT, PortType.LIQUID)));
    }

    /** Electron/faradaic ledger of the last successful evaluation (never null). */
    public ElectronLedger lastLedger()
    {
        return lastLedger;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream brine = requireInput(context, PORT_BRINE_IN);
        verifyStream(brine, "electrolyser brine inlet");

        double currentA = nonNegativeParameter(context, PARAMETER_CURRENT, 0.0);
        double voltageV = positiveParameter(context, PARAMETER_VOLTAGE, 3.0);
        double efficiency = parameter(context, PARAMETER_FARADAIC_EFFICIENCY, 1.0);
        if (!(efficiency > 0.0) || efficiency > 1.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "faradaic_efficiency must be within (0, 1], got " + efficiency);
        double membraneNaFraction = parameter(context, PARAMETER_MEMBRANE_NA_FRACTION, 1.0);
        if (membraneNaFraction < 0.0 || membraneNaFraction > 1.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "membrane_na_fraction must be within [0, 1], got " + membraneNaFraction);

        double dt = context.dtSeconds();
        double chargeCoulombs = currentA * dt;
        double electronsMol = chargeCoulombs / FARADAY_C_PER_MOL;
        double faradaicCharge = efficiency * chargeCoulombs;

        Map<SpeciesId, Double> flows = new LinkedHashMap<>(flowsOf(brine));
        double chlorideAvailable = stepAmount(flows, CHLORIDE, dt) + stepAmount(flows, SODIUM_CHLORIDE, dt);
        double sodiumAvailable = stepAmount(flows, SODIUM_ION, dt) + stepAmount(flows, SODIUM_CHLORIDE, dt);
        double waterAvailable = stepAmount(flows, WATER, dt);

        double chlorineStep = Math.min(efficiency * electronsMol / ELECTRONS_PER_CHLORINE,
                chlorideAvailable / 2.0);
        double hydrogenStep = Math.min(efficiency * electronsMol / ELECTRONS_PER_HYDROGEN,
                waterAvailable / 2.0);
        double sodiumHydroxideStep = Math.min(efficiency * electronsMol * membraneNaFraction,
                sodiumAvailable);

        // Consume what the faradaic products took out of the brine.
        consume(flows, CHLORIDE, SODIUM_CHLORIDE, 2.0 * chlorineStep);
        consume(flows, SODIUM_ION, SODIUM_CHLORIDE, sodiumHydroxideStep);
        consume(flows, WATER, null, 2.0 * hydrogenStep);

        double rateScale = 1.0 / dt;
        lastLedger = new ElectronLedger(chargeCoulombs, electronsMol, faradaicCharge,
                chlorineStep, hydrogenStep, sodiumHydroxideStep, chargeCoulombs * voltageV);

        clear(output(context, PORT_ANODE_GAS_OUT));
        clear(output(context, PORT_CATHODE_GAS_OUT));
        clear(output(context, PORT_ANODE_LIQUID_OUT));
        clear(output(context, PORT_CATHODE_LIQUID_OUT));
        clear(output(context, PORT_DEPLETED_BRINE_OUT));

        writeIfConnected(output(context, PORT_ANODE_GAS_OUT),
                Map.of(CHLORINE, chlorineStep * rateScale), brine.temperatureK(),
                brine.pressurePa(), brine.phase());
        writeIfConnected(output(context, PORT_CATHODE_GAS_OUT),
                Map.of(HYDROGEN, hydrogenStep * rateScale), brine.temperatureK(),
                brine.pressurePa(), brine.phase());
        writeIfConnected(output(context, PORT_CATHODE_LIQUID_OUT),
                Map.of(SODIUM_HYDROXIDE, sodiumHydroxideStep * rateScale),
                brine.temperatureK(), brine.pressurePa(), brine.phase());

        Map<SpeciesId, Double> spentBrine = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : flows.entrySet())
            if (entry.getValue() > 0.0) spentBrine.put(entry.getKey(), entry.getValue());
        MutableMaterialStream depleted = output(context, PORT_DEPLETED_BRINE_OUT);
        MutableMaterialStream anodeLiquid = output(context, PORT_ANODE_LIQUID_OUT);
        if (depleted != null)
            writeStream(depleted, spentBrine, brine.temperatureK(), brine.pressurePa(), brine.phase());
        else if (anodeLiquid != null)
            writeStream(anodeLiquid, spentBrine, brine.temperatureK(), brine.pressurePa(), brine.phase());
    }

    private static double stepAmount(Map<SpeciesId, Double> flows, SpeciesId species, double dt)
    {
        return flows.getOrDefault(species, 0.0) * dt;
    }

    /** Removes {@code amount} mol from the first available source, then the second. */
    private static void consume(Map<SpeciesId, Double> flows, SpeciesId primary, SpeciesId secondary,
                                double amount)
    {
        double remaining = amount;
        if (remaining > 0.0 && primary != null)
            remaining -= take(flows, primary, remaining);
        if (remaining > 0.0 && secondary != null)
            take(flows, secondary, remaining);
    }

    private static double take(Map<SpeciesId, Double> flows, SpeciesId species, double amount)
    {
        double available = flows.getOrDefault(species, 0.0);
        double taken = Math.min(available, amount);
        if (taken <= 0.0) return 0.0;
        double left = available - taken;
        if (left > 0.0) flows.put(species, left);
        else flows.remove(species);
        return taken;
    }

    private static void clear(MutableMaterialStream stream)
    {
        if (stream != null) stream.clear();
    }

    private static void writeIfConnected(MutableMaterialStream stream, Map<SpeciesId, Double> flows,
                                         double temperatureK, double pressurePa,
                                         com.chemical.core.species.SpeciesApi.Phase phase)
    {
        if (stream != null) writeStream(stream, flows, temperatureK, pressurePa, phase);
    }

    /**
     * Electron/faradaic ledger of one step.
     *
     * @param chargeCoulombs          total charge passed, C
     * @param electronsMol            total electrons passed, mol
     * @param faradaicChargeCoulombs  charge used by faradaic products (eta * Q), C
     * @param chlorineMol             chlorine produced in this step, mol
     * @param hydrogenMol             hydrogen produced in this step, mol
     * @param sodiumHydroxideMol      sodium hydroxide produced in this step, mol
     * @param electricEnergyJ         charge * voltage, J
     */
    public record ElectronLedger(
            double chargeCoulombs,
            double electronsMol,
            double faradaicChargeCoulombs,
            double chlorineMol,
            double hydrogenMol,
            double sodiumHydroxideMol,
            double electricEnergyJ)
    {
        public static final ElectronLedger ZERO =
                new ElectronLedger(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

        public ElectronLedger
        {
            if (!Double.isFinite(chargeCoulombs) || chargeCoulombs < 0.0)
                throw new IllegalArgumentException("chargeCoulombs must be finite and >= 0");
            if (!Double.isFinite(electronsMol) || electronsMol < 0.0)
                throw new IllegalArgumentException("electronsMol must be finite and >= 0");
            if (!Double.isFinite(faradaicChargeCoulombs) || faradaicChargeCoulombs < 0.0)
                throw new IllegalArgumentException("faradaicChargeCoulombs must be finite and >= 0");
            if (!Double.isFinite(chlorineMol) || chlorineMol < 0.0)
                throw new IllegalArgumentException("chlorineMol must be finite and >= 0");
            if (!Double.isFinite(hydrogenMol) || hydrogenMol < 0.0)
                throw new IllegalArgumentException("hydrogenMol must be finite and >= 0");
            if (!Double.isFinite(sodiumHydroxideMol) || sodiumHydroxideMol < 0.0)
                throw new IllegalArgumentException("sodiumHydroxideMol must be finite and >= 0");
            if (!Double.isFinite(electricEnergyJ) || electricEnergyJ < 0.0)
                throw new IllegalArgumentException("electricEnergyJ must be finite and >= 0");
        }
    }
}
