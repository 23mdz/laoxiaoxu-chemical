package com.chemical.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * V20 P4h2 client-only block entity renderer registration. Only the storage
 * tank liquid-level gauge is ported in this phase; the 1.20.1 pump gear and
 * continuous-process animations stay unported (reported as a gap).
 */
@EventBusSubscriber(modid = ChemicalNeo.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class NeoClientRenderers
{
    private NeoClientRenderers()
    {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event)
    {
        event.registerBlockEntityRenderer(NeoContent.STORAGE_TANK_BE.get(),
                NeoStorageTankRenderer::new);
    }
}
