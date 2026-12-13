package com.chemical.chemistry;

import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;

/**
 * Safety reactions to the current state, in pure logic so they are easy to
 * test: overpressure venting of a sealed vessel and superheating ("bumping")
 * of an unsealed liquid. Callers add the particles / messages.
 */
public final class Safety
{
    /** Pressure multiple of the configured limit that turns venting into a blast. */
    public static final double OVERPRESSURE_EXPLOSION_FACTOR = 1.2;
    /** Smallest blast an over-pressure vessel with combustible gas can produce, kg TNT. */
    public static final double MIN_OVERPRESSURE_TNT_KG = 0.05;
    /** Smallest flammable-gas equivalent (kg TNT) an ignition source can set off. */
    public static final double MIN_IGNITION_TNT_KG = 0.01;
    /** Provenance of a mixture that used both table data and an estimate. */
    public static final String MIXED = "MIXED";

    private Safety()
    {
    }

    /**
     * Provenance-carrying TNT equivalent of the gases in one container.
     *
     * @param kg              equivalent mass, kg TNT
     * @param literatureGases gases whose factor came from the literature table
     * @param estimatedGases  gases whose factor came from
     *                        {@link CombustionHeatEstimator} (V7.1)
     */
    public record GasEquivalent(double kg, int literatureGases, int estimatedGases)
    {
        public static final GasEquivalent EMPTY = new GasEquivalent(0.0, 0, 0);

        public GasEquivalent
        {
            if (!Double.isFinite(kg) || kg < 0.0) kg = 0.0;
            literatureGases = Math.max(0, literatureGases);
            estimatedGases = Math.max(0, estimatedGases);
        }

        public boolean known()
        {
            return kg > 0.0;
        }

        /** {@code LITERATURE}, {@code ESTIMATED}, {@code MIXED} or {@code UNKNOWN}. */
        public String source()
        {
            if (estimatedGases > 0 && literatureGases > 0) return MIXED;
            if (estimatedGases > 0) return ExplosiveGroups.PROVENANCE_ESTIMATED;
            if (literatureGases > 0) return ExplosiveGroups.PROVENANCE_LITERATURE;
            return ExplosiveGroups.PROVENANCE_UNKNOWN;
        }
    }

    /**
     * TNT equivalent (kg) of the combustible gas in a sealed vessel whose
     * pressure is more than {@value #OVERPRESSURE_EXPLOSION_FACTOR} times the
     * configured limit (the vent path handles smaller over-pressures).
     *
     * <p>The equivalent is the mole-fraction weighted sum of every gas's
     * {@link ExplosiveGroups#tntKgPerMol(String)}, so an inert diluent lowers
     * the blast, and it is never below
     * {@value #MIN_OVERPRESSURE_TNT_KG} kg once any combustible gas is present.
     * Returns 0 when the vessel is not sealed, not far enough over the limit,
     * contains no gas, or no gas carries combustion data - the caller then
     * falls back to {@link #vent(IChemicalContainer)}.</p>
     */
    public static double overpressureExplosionKg(IChemicalContainer container)
    {
        return overpressureExplosionEquivalent(container).kg();
    }

    /**
     * V7.1 provenance-carrying form of {@link #overpressureExplosionKg}: the
     * same pressure gate and mole-fraction weighting, plus the number of gases
     * whose factor came from literature and from the estimator. The caller
     * writes {@link GasEquivalent#source()} into the incident report.
     */
    public static GasEquivalent overpressureExplosionEquivalent(IChemicalContainer container)
    {
        if (container == null) return GasEquivalent.EMPTY;
        if (!SafetyRegistry.enableOverpressure() || !container.isSealed()) return GasEquivalent.EMPTY;
        double pressure = PressureModel.pressureKpa(container);
        if (pressure <= SafetyRegistry.pressureLimitKpa() * OVERPRESSURE_EXPLOSION_FACTOR)
            return GasEquivalent.EMPTY;

        double totalGasMoles = 0.0;
        for (var entry : container.getContents().entrySet())
        {
            var substance = SubstanceManager.get(entry.getKey());
            if (substance.isPresent() && substance.get().state() == SubstanceState.GAS
                    && substance.get().molarMass() > 0)
                totalGasMoles += entry.getValue() / substance.get().molarMass();
        }
        if (!(totalGasMoles > 0.0) || !Double.isFinite(totalGasMoles)) return GasEquivalent.EMPTY;

        double equivalentKg = 0.0;
        int literature = 0;
        int estimated = 0;
        for (var entry : container.getContents().entrySet())
        {
            var substance = SubstanceManager.get(entry.getKey());
            if (substance.isEmpty() || substance.get().state() != SubstanceState.GAS) continue;
            double molarMass = substance.get().molarMass();
            if (molarMass <= 0) continue;
            ExplosiveGroups.Resolved resolved = ExplosiveGroups.resolve(entry.getKey());
            if (!resolved.known()) continue;
            double moleFraction = (entry.getValue() / molarMass) / totalGasMoles;
            equivalentKg += resolved.tntKgPerMol() * moleFraction;
            if (resolved.estimated()) estimated++;
            else if (resolved.literature()) literature++;
        }
        if (!(equivalentKg > 0.0) || !Double.isFinite(equivalentKg)) return GasEquivalent.EMPTY;
        return new GasEquivalent(Math.max(MIN_OVERPRESSURE_TNT_KG, equivalentKg),
                literature, estimated);
    }

    /**
     * TNT equivalent (kg) of every known flammable gas held in the container,
     * independent of pressure or sealing: an open vessel leaking hydrogen next
     * to a flame has to detonate exactly like a sealed one. Each gas adds
     * {@code (mass / molarMass) * ExplosiveGroups.tntKgPerMol(id)}; gases with
     * no combustion data (oxygen, nitrogen, unknown ids) contribute nothing,
     * and condensed substances never count even when their flags say flammable.
     *
     * <p>Returns 0 for an empty container and for non-finite sums. The
     * {@link com.chemical.reaction.ReactionEngine} ignition step compares the
     * result with {@value #MIN_IGNITION_TNT_KG} before asking
     * {@link ExplosionSafety#hasIgnitionSource}.</p>
     */
    public static double flammableGasKg(IChemicalContainer container)
    {
        return flammableGasEquivalent(container).kg();
    }

    /**
     * V7.1 provenance-carrying form of {@link #flammableGasKg}. Each gas adds
     * {@code (mass / molarMass) * ExplosiveGroups.resolve(id).tntKgPerMol()};
     * {@link ExplosiveGroups.Resolved} keeps the literature tier ahead of the
     * estimator. The report writes {@link GasEquivalent#source()} so a blast
     * armed by an estimate is never mistaken for one armed by literature.
     */
    public static GasEquivalent flammableGasEquivalent(IChemicalContainer container)
    {
        if (container == null) return GasEquivalent.EMPTY;
        double equivalentKg = 0.0;
        int literature = 0;
        int estimated = 0;
        for (var entry : container.getContents().entrySet())
        {
            if (!(entry.getValue() > 0.0)) continue;
            var substance = SubstanceManager.get(entry.getKey());
            if (substance.isEmpty() || substance.get().state() != SubstanceState.GAS) continue;
            double molarMass = substance.get().molarMass();
            if (!(molarMass > 0.0)) continue;
            ExplosiveGroups.Resolved resolved = ExplosiveGroups.resolve(entry.getKey());
            if (!resolved.known()) continue;
            equivalentKg += (entry.getValue() / molarMass) * resolved.tntKgPerMol();
            if (resolved.estimated()) estimated++;
            else if (resolved.literature()) literature++;
        }
        if (!(equivalentKg > 0.0) || !Double.isFinite(equivalentKg)) return GasEquivalent.EMPTY;
        return new GasEquivalent(equivalentKg, literature, estimated);
    }

    /**
     * Vents just enough gas to bring a sealed, over-pressure vessel back below
     * the configured limit. Returns the grams released (0 when nothing to do).
     */
    public static double vent(IChemicalContainer container)
    {
        if (!SafetyRegistry.enableOverpressure() || !container.isSealed()) return 0.0;
        double pressure = PressureModel.pressureKpa(container);
        double limit = SafetyRegistry.pressureLimitKpa();
        if (pressure <= limit) return 0.0;

        double volumeLitres = PressureModel.gasVolumeLitres(container);
        double kelvin = container.getTemperature() + 273.15;
        if (volumeLitres <= 1e-9 || kelvin <= 0) return 0.0;

        // moles of gas that keep the total pressure exactly at the limit,
        // after subtracting the compressor boost (which venting cannot remove)
        double boost = container.getPressureBoostKpa();
        double targetGasKpa = Math.max(0.0, limit - boost);
        double targetMoles = targetGasKpa * 1000.0 * (volumeLitres / 1000.0) / (com.chemical.ChemConstants.GAS_CONSTANT * kelvin);
        double excessMoles = PressureModel.gasMoles(container) - targetMoles;
        if (excessMoles <= 0) return 0.0;

        double totalGasMoles = 0.0;
        for (var entry : container.getContents().entrySet())
        {
            var substance = SubstanceManager.get(entry.getKey());
            if (substance.isPresent() && substance.get().state() == SubstanceState.GAS
                    && substance.get().molarMass() > 0)
                totalGasMoles += entry.getValue() / substance.get().molarMass();
        }
        if (totalGasMoles <= 0) return 0.0;

        double vented = 0.0;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            var substance = SubstanceManager.get(id);
            if (substance.isEmpty() || substance.get().state() != SubstanceState.GAS) continue;
            double molarMass = substance.get().molarMass();
            if (molarMass <= 0) continue;
            // the vent composition follows the mole fraction, not the mass fraction
            double fraction = (container.getMass(id) / molarMass) / totalGasMoles;
            double grams = excessMoles * molarMass * fraction;
            if (grams <= 0) continue;
            vented += container.extract(id, Math.min(grams, container.getMass(id)));
        }
        return vented;
    }

    /** True when an unsealed liquid is heated past its boiling point without stirring. */
    public static boolean isBumping(IChemicalContainer container, boolean stirring)
    {
        if (!SafetyRegistry.enableBumping() || stirring || container.isSealed()) return false;
        double temperature = container.getTemperature();
        for (String id : container.getContents().keySet())
        {
            var substance = SubstanceManager.get(id);
            if (substance.isEmpty() || substance.get().state() != SubstanceState.LIQUID) continue;
            if (container.getMass(id) > 0 && substance.get().boilingC() < temperature) return true;
        }
        return false;
    }
}
