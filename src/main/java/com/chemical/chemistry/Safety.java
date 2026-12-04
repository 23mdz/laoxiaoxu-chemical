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
    private Safety()
    {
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
