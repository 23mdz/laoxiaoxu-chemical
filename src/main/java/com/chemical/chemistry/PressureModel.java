package com.chemical.chemistry;

import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;

/**
 * Ideal-gas pressure of a vessel's gas contents. Liquids and solids only
 * reduce the free volume; their vapour pressure is ignored for now (the
 * model stays simple and predictable).
 */
public final class PressureModel
{
    private static final double GAS_CONSTANT = com.chemical.ChemConstants.GAS_CONSTANT; // J / (mol K)

    private PressureModel()
    {
    }

    /** Free volume available to gases, in litres (capacity minus condensed). */
    public static double gasVolumeLitres(IChemicalContainer container)
    {
        double condensed = 0.0;
        for (String id : container.getContents().keySet())
        {
            var substance = SubstanceManager.get(id);
            if (substance.isEmpty() || substance.get().state() == SubstanceState.GAS) continue;
            condensed += container.getVolume(id); // mL
        }
        return Math.max(0.0, (container.getCapacity() - condensed) / 1000.0);
    }

    /** Total moles of gas in the container. */
    public static double gasMoles(IChemicalContainer container)
    {
        double moles = 0.0;
        for (var entry : container.getContents().entrySet())
        {
            var substance = SubstanceManager.get(entry.getKey());
            if (substance.isEmpty() || substance.get().state() != SubstanceState.GAS) continue;
            double molar = substance.get().molarMass();
            if (molar > 0) moles += entry.getValue() / molar;
        }
        return moles;
    }

    /** Pressure in kPa from the ideal gas law (0 when unsealed). */
    public static double pressureKpa(IChemicalContainer container)
    {
        if (!container.isSealed()) return 0.0;
        double volumeLitres = gasVolumeLitres(container);
        if (volumeLitres <= 1e-9) return 0.0;
        double kelvin = container.getTemperature() + 273.15;
        if (kelvin <= 0) kelvin = 1.0;
        double moles = gasMoles(container);
        // P(Pa) = n R T / V(m3); V(m3) = litres / 1000, plus any compressor boost
        return moles * GAS_CONSTANT * kelvin / (volumeLitres / 1000.0) / 1000.0
                + container.getPressureBoostKpa();
    }
}
