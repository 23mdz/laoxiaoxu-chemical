package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;

import java.util.Collection;
import java.util.Map;

/**
 * P3 thermodynamics contract: one shared enthalpy basis for every device.
 * Reaction heat is already part of species enthalpies; devices must not add it
 * a second time.
 */
public final class ThermoApi
{
    private ThermoApi()
    {
    }

    /** J/(mol K) for a species in a phase at T; empty when unknown/out of range. */
    public interface HeatCapacityModel
    {
        java.util.OptionalDouble cpJPerMolK(SpeciesId species, Phase phase, double temperatureK);
    }

    /** Saturation pressure in Pa; empty when unknown/out of range. */
    public interface VaporPressureModel
    {
        java.util.OptionalDouble saturationPressurePa(SpeciesId species, double temperatureK);
    }

    /**
     * Unified reference-state service. Implementations may be instantiated per
     * dataset and injected; a global singleton is not required.
     */
    public interface EnthalpyService
    {
        /** Reference temperature used by all enthalpy integrations, K. */
        double referenceTemperatureK();

        /** Molar enthalpy of a species in a phase, J/mol (includes formation enthalpy). */
        double molarEnthalpyJPerMol(SpeciesId species, Phase phase, double temperatureK, double pressurePa);

        /** Latent heat for a phase transition, J/mol. */
        double latentHeatJPerMol(SpeciesId species, Phase from, Phase to, double temperatureK);

        /** Total enthalpy of an inventory, J. */
        double enthalpyJ(Inventory inventory);

        /** Total enthalpy flow of a stream, W (J/s). */
        double enthalpyFlowW(MaterialStream stream);
    }

    /**
     * Device-level energy balance: dU/dt = sum(in n_dot*h) - sum(out n_dot*h)
     * + Qdot - Wdot. Implementations own the device holdup and must be
     * consistent with {@link EnthalpyService}.
     */
    public interface EnergyBalanceModel
    {
        /** Internal energy of the current holdup, J. */
        double internalEnergyJ(Inventory inventory);

        /** Heat capacity of the holdup, J/K. */
        double heatCapacityJPerK(Inventory inventory);

        /**
         * Net internal-energy rate for this step, W.
         *
         * @param inletStreams     streams entering the device
         * @param outletStreams    streams leaving the device
         * @param externalHeatW    Qdot, positive into the device
         * @param shaftWorkW       Wdot, positive work done by the device
         */
        double dInternalEnergyDt(Collection<MaterialStream> inletStreams,
                                 Collection<MaterialStream> outletStreams,
                                 double externalHeatW,
                                 double shaftWorkW);
    }

    /** Activity coefficient / activity model, tier 1 = ideal. */
    public interface ActivityModel
    {
        /** Activity of one species in a mixture at T/P; 1.0 for pure ideal liquids. */
        double activity(SpeciesId species, Phase phase, double temperatureK, double pressurePa,
                        Map<SpeciesId, Double> moleFractions);
    }

    /** Bubble/dew/flash results in core units. */
    public record VleResult(double temperatureK, double pressurePa,
                            Map<SpeciesId, Double> vapourMoleFractions,
                            Map<SpeciesId, Double> liquidMoleFractions)
    {
        public VleResult
        {
            if (!Double.isFinite(temperatureK) || !Double.isFinite(pressurePa))
                throw new IllegalArgumentException("VLE result must be finite");
            vapourMoleFractions = Map.copyOf(vapourMoleFractions);
            liquidMoleFractions = Map.copyOf(liquidMoleFractions);
        }
    }

    /** Tier-1 VLE: ideal Raoult/Antoine bubble/dew; implementations may be extended later. */
    public interface VleModel
    {
        /**
         * @param liquidMoleFractions composition, normalised by the model
         * @param pressurePa         pressure for bubble temperature / flash
         */
        VleResult bubblePoint(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa);

        VleResult dewPoint(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa);

        /** Isothermal flash; returns the split composition at given T and P. */
        VleResult flash(Map<SpeciesId, Double> feedMoleFractions, double temperatureK, double pressurePa);
    }

    /**
     * Liquid-liquid equilibrium boundary. Implementations are explicit about
     * whether they are a simplified distribution-coefficient model or a full
     * activity-based LLE; callers must not treat a simplified model as rigorous.
     */
    public interface LleModel
    {
        /** Distribution coefficient K = c_extract / c_raffinate for one solute. */
        java.util.OptionalDouble distributionCoefficient(SpeciesId solute, double temperatureK);

        /** One equilibrium stage; components not handled by the model must fail explicitly. */
        LleSplit split(Map<SpeciesId, Double> feedMoleFractions,
                       Map<SpeciesId, Double> solventMoleFractions,
                       double temperatureK,
                       double pressurePa);

        record LleSplit(Map<SpeciesId, Double> extract, Map<SpeciesId, Double> raffinate)
        {
            public LleSplit
            {
                extract = Map.copyOf(extract);
                raffinate = Map.copyOf(raffinate);
            }
        }
    }

    /** Solid-liquid equilibrium / solubility model for crystallisation. */
    public interface SolubilityModel
    {
        /**
         * Solubility of a solute in a solvent mixture, expressed as mole fraction
         * of the solute in the saturated liquid. Empty when unknown/out of range.
         */
        java.util.OptionalDouble saturatedMoleFraction(SpeciesId solute,
                                                       double temperatureK,
                                                       Map<SpeciesId, Double> solventMoleFractions);
    }

    /** Crystalliser boundary: amount of solid formed from a liquid feed. */
    public interface CrystallizationModel
    {
        CrystallizationResult crystallize(Map<SpeciesId, Double> feedMoleFractions,
                                          double temperatureK,
                                          double pressurePa,
                                          double feedMoles);

        record CrystallizationResult(Map<SpeciesId, Double> solidMoles,
                                     Map<SpeciesId, Double> motherLiquorMoles)
        {
            public CrystallizationResult
            {
                solidMoles = Map.copyOf(solidMoles);
                motherLiquorMoles = Map.copyOf(motherLiquorMoles);
            }
        }
    }

    /** Dryer boundary: moisture removal and energy demand. */
    public interface DryerModel
    {
        DryerResult dry(Map<SpeciesId, Double> wetMoles,
                        double inletTemperatureK,
                        double pressurePa,
                        double heatDutyW,
                        double residenceSeconds);

        record DryerResult(Map<SpeciesId, Double> driedMoles,
                           double evaporatedWaterMoles,
                           double outletTemperatureK,
                           double energyUsedJ)
        {
            public DryerResult
            {
                if (!Double.isFinite(evaporatedWaterMoles) || !Double.isFinite(outletTemperatureK)
                        || !Double.isFinite(energyUsedJ))
                    throw new IllegalArgumentException("dryer result must be finite");
                driedMoles = Map.copyOf(driedMoles);
            }
        }
    }

    /** Explicit EOS boundary; P3.5 uses ideal gas unless a model is provided. */
    public interface EquationOfStateModel
    {
        double compressibilityFactor(double temperatureK, double pressurePa,
                                     Map<SpeciesId, Double> composition);

        default double fugacityCoefficient(double temperatureK, double pressurePa,
                                           Map<SpeciesId, Double> composition)
        {
            return compressibilityFactor(temperatureK, pressurePa, composition);
        }
    }
}
