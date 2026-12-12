package com.chemical.apparatus;

import net.minecraft.resources.ResourceLocation;

/**
 * Shared names of the client item-model predicates used by the apparatus items.
 * Kept in one place so the item models under {@code models/item/} can be
 * validated by a plain unit test.
 */
public final class ApparatusModelProperties
{
    /**
     * {@code chemical:variant}: index of the selected {@code apparatus_variant}
     * inside its family, or 0 for the family base. Registered on every family
     * item by {@code com.chemical.client.ApparatusVariantModels}; the family
     * item models under {@code models/item/} list the matching {@code overrides}.
     */
    public static final ResourceLocation VARIANT = new ResourceLocation("chemical", "variant");

    private ApparatusModelProperties()
    {
    }
}
