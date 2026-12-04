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

import java.util.Collection;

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

    /** Invalidates the cached adapters (data reload). */
    public static void clearCache()
    {
        enthalpy = null;
        energyBalance = null;
        vle = null;
        vleSpecies = null;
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
    {
        private final SensibleEnthalpyService enthalpyService = new SensibleEnthalpyService();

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
}
