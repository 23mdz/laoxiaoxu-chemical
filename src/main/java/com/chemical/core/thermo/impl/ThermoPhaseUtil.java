package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.Phase;

/**
 * Tier-1 phase mapping. There is no separate aqueous-solution property set, so
 * pure-water-like AQUEOUS inventories reuse the liquid property data (documented
 * approximation). Solids are not part of the tier-1 dataset.
 */
final class ThermoPhaseUtil
{
    private ThermoPhaseUtil()
    {
    }

    static Phase normalize(Phase phase)
    {
        if (phase == null) throw new IllegalArgumentException("phase is required");
        return phase == Phase.AQUEOUS ? Phase.LIQUID : phase;
    }
}
