package com.chemical.apparatus.flowsheet;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ThermoRegistry;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.RaoultVleModel;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.core.thermo.impl.ThermoPropertyData;

import java.util.Collection;
import java.util.OptionalDouble;

/**
 * Minecraft-side thermodynamics for the continuous unit operations.
 *
 * <p>The P3.4 core devices need an {@link ThermoApi.EnthalpyService}, an
 * {@link ThermoApi.EnergyBalanceModel} and a {@link ThermoApi.VleModel}. The
 * tier-2 property dataset only ships five species (water, ethanol, ethyl
 * acetate, benzene, toluene), while the world reaction data covers 180+
 * substances. The world adapter therefore uses the game's own
 * {@link ThermoRegistry} heat capacities (J per gram per kelvin, with the
 * documented state-based fallbacks) and a sensible-heat-only enthalpy basis:</p>
 *
 * <pre>h_i(T) = cp_i * (T - 298.15 K)</pre>
 *
 * <p>Formation enthalpies are not part of the game substance data, so the
 * reaction enthalpy of a continuous device is not injected a second time here;
 * the reaction heat remains the ODE kernel's job for batch vessels and is a
 * documented tier-2 limitation for the continuous units. The VLE model uses the
 * shipped tier-1 property files directly.</p>
 */
public final class ThermoAdapters
{
    private static volatile SensibleEnthalpyService enthalpy;
    private static volatile SensibleEnergyBalance energyBalance;
    private static volatile RaoultVleModel vle;
    private static volatile java.util.Set<String> vleSpecies;
    private static volatile DryerEnthalpyService dryerEnthalpy;
    private static volatile WorldHeatCapacity heatCapacity;
    private static volatile ThermoProperties properties;
    /** Exact NRTL gamma-phi VLE of the P3.5 distillation column (tier-1.5 data). */
    private static volatile com.chemical.core.thermo.impl.GammaPhiVleModel distillationVle;
    /** Enthalpy service belonging to {@link #distillationVle()} (same property dataset). */
    private static volatile com.chemical.core.thermo.impl.IdealEnthalpyService distillationEnthalpy;

    private ThermoAdapters()
    {
    }

    public static ThermoApi.EnthalpyService enthalpy()
    {
        SensibleEnthalpyService local = enthalpy;
        if (local == null)
        {
            local = new SensibleEnthalpyService();
            enthalpy = local;
        }
        return local;
    }

    public static ThermoApi.EnergyBalanceModel energyBalance()
    {
        SensibleEnergyBalance local = energyBalance;
        if (local == null)
        {
            local = new SensibleEnergyBalance();
            energyBalance = local;
        }
        return local;
    }

    /** Tier-1 Raoult/Antoine VLE over the shipped property dataset. */
    public static ThermoApi.VleModel vle()
    {
        RaoultVleModel local = vle;
        if (local == null)
        {
            local = new RaoultVleModel(ThermoProperties.loadBundled());
            vle = local;
        }
        return local;
    }

    /**
     * Exact NRTL gamma-phi VLE of the P3.5 distillation column
     * ({@code GammaPhiVleModel.bundled()}, the same model as the frozen
     * standard-case JUnit evidence). Unlike the flash drum's Raoult fallback it
     * never silently uses gamma = 1: a missing pair or Antoine window fails
     * explicitly inside the core solver, which maps it to
     * {@code DIST_VLE_UNAVAILABLE} / {@code DIST_TEMPERATURE_OUT_OF_RANGE}.
     */
    public static com.chemical.core.thermo.impl.GammaPhiVleModel distillationVle()
    {
        com.chemical.core.thermo.impl.GammaPhiVleModel local = distillationVle;
        if (local == null)
        {
            local = com.chemical.core.thermo.impl.GammaPhiVleModel.bundled();
            distillationVle = local;
        }
        return local;
    }

    /**
     * Enthalpy service paired with {@link #distillationVle()}: the tier-1 ideal
     * (formation + sensible + latent) basis, exactly what the standard-case
     * evidence uses. The continuous P3.4 devices keep the cheaper sensible-only
     * service.
     */
    public static ThermoApi.EnthalpyService distillationEnthalpy()
    {
        com.chemical.core.thermo.impl.IdealEnthalpyService local = distillationEnthalpy;
        if (local == null)
        {
            local = new com.chemical.core.thermo.impl.IdealEnthalpyService(distillationVle().properties());
            distillationEnthalpy = local;
        }
        return local;
    }

    /** Invalidates the cached adapters (data reload). */
    public static void clearCache()
    {
        enthalpy = null;
        energyBalance = null;
        vle = null;
        vleSpecies = null;
        dryerEnthalpy = null;
        heatCapacity = null;
        properties = null;
        distillationVle = null;
        distillationEnthalpy = null;
    }

    /**
     * Enthalpy service of the continuous dryer: sensible enthalpy exactly like
     * {@link SensibleEnthalpyService}, plus a latent heat of vaporisation.
     *
     * <p>Two explicit sources, in this order:</p>
     * <ol>
     *   <li>the tier-2 property dataset ({@code data/chemical/properties/*.json})
     *       for the five species that ship vaporisation anchors (water, ethanol,
     *       ethyl acetate, benzene, toluene), interpolated within the declared
     *       validity range - the same data a flash drum uses;</li>
     *   <li>an explicit <b>Trouton estimate</b> {@code 88 J/(mol K) * Tb} for
     *       every other species, where {@code Tb} is the game substance boiling
     *       point. It is an estimate (typically within about 20% for associated
     *       liquids) and is reported as such; a substance without a usable
     *       boiling point returns NaN so the core dryer reports its explicit
     *       {@code SEP_DRYER_DATA_UNAVAILABLE} instead of inventing a value.</li>
     * </ol>
     */
    public static ThermoApi.EnthalpyService dryerEnthalpy()
    {
        DryerEnthalpyService local = dryerEnthalpy;
        if (local == null)
        {
            local = new DryerEnthalpyService();
            dryerEnthalpy = local;
        }
        return local;
    }

    /** Molar heat capacity (J/(mol K)) of the world substance data, any phase. */
    public static ThermoApi.HeatCapacityModel heatCapacity()
    {
        WorldHeatCapacity local = heatCapacity;
        if (local == null)
        {
            local = new WorldHeatCapacity();
            heatCapacity = local;
        }
        return local;
    }

    private static ThermoProperties properties()
    {
        ThermoProperties local = properties;
        if (local == null)
        {
            local = ThermoProperties.loadBundled();
            properties = local;
        }
        return local;
    }

    /**
     * True when the tier-1 property dataset ships Antoine vapour-pressure data
     * for {@code substanceId}. A flash drum can only split species the VLE model
     * knows; the world adapter treats every other species as non-volatile
     * (it leaves with the liquid) instead of fabricating coefficients.
     */
    public static boolean hasVleData(String substanceId)
    {
        if (substanceId == null) return false;
        java.util.Set<String> known = vleSpecies;
        if (known == null)
        {
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (SpeciesId id : ThermoProperties.loadBundled().ids()) ids.add(id.value());
            vleSpecies = ids;
            known = ids;
        }
        return known.contains(substanceId);
    }

    /** Molar heat capacity of one substance in the given phase, J/(mol K). */
    public static double molarHeatCapacity(String substanceId, Phase phase)
    {
        Substance substance = SubstanceManager.getOrFallback(substanceId);
        SubstanceState state = phase == Phase.GAS ? SubstanceState.GAS
                : phase == Phase.SOLID ? SubstanceState.SOLID : SubstanceState.LIQUID;
        double specific = ThermoRegistry.specificHeat(substanceId, state);
        double molarMass = substance.molarMass() > 1e-9 ? substance.molarMass() : 1.0;
        return Math.max(1e-6, specific * molarMass);
    }

    /** Sensible-heat-only enthalpy service for the continuous unit operations. */
    public static final class SensibleEnthalpyService implements ThermoApi.EnthalpyService
    {
        public static final double REFERENCE_K = 298.15;

        @Override
        public double referenceTemperatureK()
        {
            return REFERENCE_K;
        }

        @Override
        public double molarEnthalpyJPerMol(SpeciesId species, Phase phase, double temperatureK,
                                           double pressurePa)
        {
            if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
                throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
            return molarHeatCapacity(species.value(), phase) * (temperatureK - REFERENCE_K);
        }

        @Override
        public double latentHeatJPerMol(SpeciesId species, Phase from, Phase to, double temperatureK)
        {
            // continuous tier-2 devices do not change phase (a flash drum does
            // the separation), so the latent contribution is zero
            return 0.0;
        }

        @Override
        public double enthalpyJ(Inventory inventory)
        {
            double total = 0.0;
            for (SpeciesId species : inventory.components())
                total += inventory.amount(species)
                        * molarEnthalpyJPerMol(species, inventory.phase(), inventory.temperatureK(),
                        inventory.pressurePa());
            return total;
        }

        @Override
        public double enthalpyFlowW(MaterialStream stream)
        {
            double total = 0.0;
            for (SpeciesId species : stream.components())
                total += stream.molarFlow(species)
                        * molarEnthalpyJPerMol(species, stream.phase(), stream.temperatureK(),
                        stream.pressurePa());
            return total;
        }
    }

    /** Energy balance consistent with {@link SensibleEnthalpyService}. */
    public static final class SensibleEnergyBalance implements ThermoApi.EnergyBalanceModel
    {        private final SensibleEnthalpyService enthalpyService = new SensibleEnthalpyService();

        public SensibleEnthalpyService enthalpyService()
        {
            return enthalpyService;
        }

        @Override
        public double internalEnergyJ(Inventory inventory)
        {
            return enthalpyService.enthalpyJ(inventory);
        }

        @Override
        public double heatCapacityJPerK(Inventory inventory)
        {
            double total = 0.0;
            for (SpeciesId species : inventory.components())
                total += Math.max(0.0, inventory.amount(species))
                        * molarHeatCapacity(species.value(), inventory.phase());
            return total;
        }

        @Override
        public double dInternalEnergyDt(Collection<MaterialStream> inletStreams,
                                        Collection<MaterialStream> outletStreams,
                                        double externalHeatW,
                                        double shaftWorkW)
        {
            double net = 0.0;
            for (MaterialStream stream : inletStreams) net += enthalpyService.enthalpyFlowW(stream);
            for (MaterialStream stream : outletStreams) net -= enthalpyService.enthalpyFlowW(stream);
            return net + externalHeatW - shaftWorkW;
        }
    }

    /**
     * Trouton constant of the estimate route of {@link #dryerEnthalpy()},
     * J/(mol K). Explicit estimate, not a tabulated value.
     */
    public static final double TROUTON_J_PER_MOL_K = 88.0;

    /** Sensible enthalpy plus a latent heat (tier-2 data, else Trouton estimate). */
    public static final class DryerEnthalpyService implements ThermoApi.EnthalpyService
    {
        private final SensibleEnthalpyService sensible = new SensibleEnthalpyService();

        @Override
        public double referenceTemperatureK()
        {
            return sensible.referenceTemperatureK();
        }

        @Override
        public double molarEnthalpyJPerMol(SpeciesId species, Phase phase, double temperatureK,
                                           double pressurePa)
        {
            return sensible.molarEnthalpyJPerMol(species, phase, temperatureK, pressurePa);
        }

        @Override
        public double enthalpyJ(Inventory inventory)
        {
            return sensible.enthalpyJ(inventory);
        }

        @Override
        public double enthalpyFlowW(MaterialStream stream)
        {
            return sensible.enthalpyFlowW(stream);
        }

        @Override
        public double latentHeatJPerMol(SpeciesId species, Phase from, Phase to, double temperatureK)
        {
            if (species == null || from != Phase.LIQUID || to != Phase.GAS) return 0.0;
            if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0)) return Double.NaN;
            ThermoPropertyData data = properties().find(species).orElse(null);
            if (data != null && data.vaporization() != null
                    && data.vaporization().covers(temperatureK))
                return data.vaporization().latentHeatJPerMol(temperatureK);
            double boilingK = SubstanceManager.getOrFallback(species.value()).boilingC() + 273.15;
            if (!Double.isFinite(boilingK) || !(boilingK > 0.0)) return Double.NaN;
            return TROUTON_J_PER_MOL_K * boilingK;
        }
    }

    /** {@link ThermoApi.HeatCapacityModel} over the world substance data. */
    public static final class WorldHeatCapacity implements ThermoApi.HeatCapacityModel
    {
        @Override
        public OptionalDouble cpJPerMolK(SpeciesId species, Phase phase, double temperatureK)
        {
            if (species == null || phase == null) return OptionalDouble.empty();
            if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0)) return OptionalDouble.empty();
            double molar = molarHeatCapacity(species.value(), phase);
            if (!Double.isFinite(molar) || !(molar > 0.0)) return OptionalDouble.empty();
            return OptionalDouble.of(molar);
        }
    }
}
