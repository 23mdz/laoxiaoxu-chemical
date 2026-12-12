package com.chemical.chemistry;

import com.chemical.container.IChemicalContainer;

import java.util.OptionalDouble;

/**
 * Simplified numeric pH of a container.
 *
 * <p>Only aqueous systems get a pH (water present). Strong acids/bases are
 * treated as fully dissociated (one proton / one hydroxide per molecule);
 * weak acids/bases use the Henderson-Hasselbalch approximation. When both a
 * strong acid and a strong base are present the <em>net</em> strong
 * concentration {@code d = strongAcid - strongBase} decides the pH: an acid
 * excess (d &gt; 0) gives {@code -log10(d)}, a base excess (d &lt; 0) gives
 * {@code 14 + log10(-d)} and an exact stoichiometric match is neutral. This
 * makes a burette titration produce a real pH curve instead of a jump from a
 * strong acid to a strong base. Weak acids/bases only decide the pH when no
 * strong acid/base is present. This is a gameplay model, not a thermodynamic
 * one, but it keeps the familiar order of magnitude: 0.1 M HCl ~ pH 1,
 * 0.1 M NaOH ~ pH 13, 0.1 M acetic ~ 2.9.</p>
 */
public final class PhCalculator
{
    private PhCalculator()
    {
    }

    /** pH of the container, or empty when it is not an aqueous system. */
    public static OptionalDouble estimate(IChemicalContainer container)
    {
        if (container.getMass("water") <= 1e-6) return OptionalDouble.empty();
        double litres = container.getTotalVolume() / 1000.0;
        if (litres <= 1e-9) return OptionalDouble.of(7.0);

        double strongAcid = 0.0;
        double strongBase = 0.0;
        double weakAcidPka = Double.MAX_VALUE;
        double weakAcidConc = 0.0;
        double weakBasePka = -Double.MAX_VALUE;
        double weakBaseConc = 0.0;

        for (String id : container.getContents().keySet())
        {
            var entry = AcidityRegistry.get(id);
            if (entry.isEmpty()) continue;
            var substance = SubstanceManager.get(id);
            if (substance.isEmpty() || substance.get().molarMass() <= 0) continue;
            double concentration = (container.getMass(id) / substance.get().molarMass()) / litres;
            if (concentration <= 0) continue;

            var e = entry.get();
            if (e.strong())
            {
                if (e.base()) strongBase += concentration;
                else strongAcid += concentration;
            }
            else if (e.base())
            {
                if (e.pKa() > weakBasePka)
                {
                    weakBasePka = e.pKa();
                    weakBaseConc = concentration;
                }
            }
            else if (e.pKa() < weakAcidPka)
            {
                weakAcidPka = e.pKa();
                weakAcidConc = concentration;
            }
        }

        double pH;
        if (strongAcid > 0 || strongBase > 0)
        {
            double net = strongAcid - strongBase;
            if (net > 0)
            {
                pH = -Math.log10(Math.max(net, 1e-12));
            }
            else if (net < 0)
            {
                pH = 14.0 + Math.log10(Math.max(-net, 1e-12));
            }
            else
            {
                // exactly stoichiometric: the neutralisation consumes both sides
                return OptionalDouble.of(7.0);
            }
        }
        else if (weakAcidConc > 0)
        {
            pH = 0.5 * (weakAcidPka - Math.log10(Math.max(weakAcidConc, 1e-12)));
        }
        else if (weakBaseConc > 0)
        {
            double pKb = 14.0 - weakBasePka;
            pH = 14.0 - 0.5 * (pKb - Math.log10(Math.max(weakBaseConc, 1e-12)));
        }
        else
        {
            return OptionalDouble.of(7.0);
        }
        return OptionalDouble.of(Math.max(0.0, Math.min(14.0, pH)));
    }
}
