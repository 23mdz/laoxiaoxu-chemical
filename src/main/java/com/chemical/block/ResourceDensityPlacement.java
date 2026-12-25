package com.chemical.block;

import com.chemical.content.OfficialEntryGate;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.minecraft.world.level.levelgen.placement.RepeatingPlacement;

import java.util.Optional;
import java.util.stream.Stream;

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

    /**
     * P3b-5b: every bundled official placed feature uses this modifier, and
     * all of them live in the {@code chemical} namespace. While the official
     * pack is disabled, skip placement only when the placed feature currently
     * being evaluated is official; a third-party placed feature that also uses
     * {@code chemical:resource_density} keeps its normal density.
     *
     * <p>The check reads the live control plane, so disabling/re-enabling the
     * official pack applies to newly generated chunks without a world restart
     * (existing chunks keep their blocks).</p>
     */
    @Override
    public Stream<BlockPos> getPositions(PlacementContext context, RandomSource random, BlockPos pos)
    {
        if (context != null && OfficialEntryGate.officialContentDisabled())
        {
            Optional<PlacedFeature> top = context.topFeature();
            if (top.isPresent())
            {
                MinecraftServer server = context.getLevel() == null ? null
                        : context.getLevel().getServer();
                if (server != null)
                {
                    ResourceLocation id = server.registryAccess()
                            .registryOrThrow(Registries.PLACED_FEATURE)
                            .getKey(top.get());
                    if (OfficialEntryGate.blocksWorldgenFeature(id)) return Stream.empty();
                }
            }
        }
        return super.getPositions(context, random, pos);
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
