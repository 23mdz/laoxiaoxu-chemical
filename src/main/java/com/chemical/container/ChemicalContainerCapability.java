package com.chemical.container;

import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;

/**
 * Capability exposed by every chemical container (items and later block
 * entities). Other mods use this to read or feed contents.
 */
public final class ChemicalContainerCapability
{
    public static final Capability<IChemicalContainer> CAPABILITY =
            CapabilityManager.get(new CapabilityToken<>() {});

    private ChemicalContainerCapability()
    {
    }
}
