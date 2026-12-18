package com.chemical.block;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.minecraft.world.level.levelgen.placement.RepeatingPlacement;

/**
 * Repeat placement whose count is resolved at generation time from the mineral
 * catalogue ({@code data/chemical/minerals}, field {@code density}) with the
 * Forge common config ({@code chemical-common.toml}) as an override, instead of
 * being baked into the placed-feature JSON. One instance is read per
 * (resource, chunk) at generation time, so changing the mineral row or the
 * config and reloading changes the ore density without touching the data pack.
 *
 * <pre>
 * { "type": "chemical:resource_density", "resource": "salt_ore" }
 * </pre>
 *
 * <p>The modifier sits first in the placement list, exactly where vanilla uses
 * {@code minecraft:count}: it emits N positions, then {@code in_square} /
 * {@code height_range} randomise each one independently.</p>
 */
public final class ResourceDensityPlacement extends RepeatingPlacement
{
    public static final MapCodec<ResourceDensityPlacement> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                            Codec.STRING.fieldOf("resource").forGetter(p -> p.resource))
                    .apply(instance, ResourceDensityPlacement::new));

    private final String resource;

    public ResourceDensityPlacement(String resource)
    {
        this.resource = resource;
    }

    /** The configured resource key ("salt_ore", "limestone", ...). */
    public String resource()
    {
        return resource;
    }

    @Override
    protected int count(RandomSource random, BlockPos pos)
    {
        return WorldgenResourceConfig.veinCount(resource);
    }

    @Override
    public PlacementModifierType<?> type()
    {
        return com.chemical.ChemicalRegistries.RESOURCE_DENSITY.get();
    }
}
