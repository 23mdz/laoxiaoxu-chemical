package com.chemical.client;

import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.ApparatusModelProperties;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.item.ApparatusVariants;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

/**
 * P1.4b: client-side item-model switch of the family apparatus items.
 *
 * <p>The family item is the item id of a families.json entry (e.g.
 * {@code chemical:test_tube}); its item model lists {@code overrides} keyed by
 * the {@code chemical:variant} predicate. This class registers that predicate
 * on every family item, so {@code models/item/<family>.json} can point at the
 * existing {@code models/item/<variant>.json} of the selected
 * {@code apparatus_variant}. The index is the variant's position in
 * families.json; 0 is the family base and matches an untagged stack.</p>
 */
public final class ApparatusVariantModels
{
    /** Item-model predicate name used by the family item models. */
    public static final ResourceLocation PROPERTY = ApparatusModelProperties.VARIANT;

    private ApparatusVariantModels()
    {
    }

    /** Registers {@link #PROPERTY} on every family item; called from client setup. */
    public static void register()
    {
        for (ApparatusType family : ApparatusRegistry.families())
        {
            Item item = ChemicalRegistries.apparatusItem(family.id());
            if (item == null) continue;
            ItemProperties.register(item, PROPERTY,
                    (stack, level, entity, seed) -> ApparatusVariants.variantIndex(stack));
        }
    }
}
