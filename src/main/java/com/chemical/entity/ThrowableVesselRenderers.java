package com.chemical.entity;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.client.renderer.entity.ThrownItemRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client-only renderer wiring for the P3.4 thrown reagent bottle.
 *
 * <p>This lives in its own {@code @EventBusSubscriber(Dist.CLIENT)} class on
 * purpose: referencing {@code ThrownItemRenderer} (and therefore
 * {@code EntityRenderer}) from the common {@link ChemicalMod} class makes the
 * dedicated server load a client-only class during mod construction, which
 * Forge rejects with the dist-cleaner. Event subscribers annotated with a
 * client dist are only loaded on the physical client.</p>
 */
@Mod.EventBusSubscriber(modid = ChemicalMod.MODID,
        bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ThrowableVesselRenderers
{
    private ThrowableVesselRenderers()
    {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event)
    {
        event.registerEntityRenderer(ChemicalRegistries.THROWABLE_VESSEL.get(),
                context -> new ThrownItemRenderer<>(context, 1.0f, true));
    }
}
