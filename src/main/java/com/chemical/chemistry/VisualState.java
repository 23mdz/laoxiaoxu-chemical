package com.chemical.chemistry;

import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;

import java.util.EnumSet;
import java.util.Set;

/**
 * Pure, server-safe classifier for the in-world visual feedback ("state must
 * be visible"): which effects a vessel should show right now. The block entity
 * turns these into particles; the logic stays here so it is unit-testable.
 */
public final class VisualState
{
    public enum Effect
    {
        /** A reaction is progressing - rising bubbles. */
        BUBBLING,
        /** A condenser/column sits above a boiling liquid - reflux drips. */
        REFLUX,
        /** A solid is suspended in a liquid - precipitate crystals. */
        PRECIPITATE
    }

    private VisualState()
    {
    }

    public static Set<Effect> effects(IChemicalContainer container, String activeReaction, boolean hasCondenser)
    {
        Set<Effect> result = EnumSet.noneOf(Effect.class);
        if (activeReaction != null && !activeReaction.isEmpty())
            result.add(Effect.BUBBLING);

        boolean hasLiquid = false;
        boolean hasSolid = false;
        boolean boilingLiquid = false;
        double temperature = container.getTemperature();
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            var substance = SubstanceManager.get(id);
            if (substance.isEmpty()) continue;
            if (substance.get().state() == SubstanceState.LIQUID)
            {
                hasLiquid = true;
                if (substance.get().boilingC() < temperature) boilingLiquid = true;
            }
            else if (substance.get().state() == SubstanceState.SOLID)
            {
                hasSolid = true;
            }
        }

        if (hasCondenser && boilingLiquid) result.add(Effect.REFLUX);
        if (hasSolid && hasLiquid) result.add(Effect.PRECIPITATE);
        return result;
    }
}
