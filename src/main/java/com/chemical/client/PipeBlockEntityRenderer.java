package com.chemical.client;

import com.chemical.api.Substance;
import com.chemical.blockentity.PipeBlockEntity;
import com.chemical.chemistry.FluidColorEstimator;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;

/**
 * V11.1: draws the fluid inside a transparent pipe.
 *
 * <p>The pipe wall is the cut-out {@code pipe_glass} texture (transparent
 * centre); this renderer fills the bore behind it: a translucent liquid column
 * whose height follows the buffer's fill level, plus one or two white bubble
 * dots that drift up and down. Colour comes from
 * {@link FluidColorEstimator} (data colour first, element estimate otherwise);
 * an empty or transparent substance draws nothing at all.</p>
 *
 * <p>Everything is per-frame client state: the block entity buffer is only read,
 * never written, and the bubble phase uses game time + partial tick so it is
 * smooth without any cached field. A rendering fault is caught and logged once
 * so one bad frame cannot spam the log.</p>
 */
public class PipeBlockEntityRenderer implements BlockEntityRenderer<PipeBlockEntity>
{
    private static final ResourceLocation FILL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/block/fill.png");
    /** Translucency of the liquid column (the vessel fill uses a similar value). */
    private static final int LIQUID_ALPHA = 200;
    private static final int BUBBLE_COLOUR = 0xFFFFFF;
    private static final int BUBBLE_ALPHA = 170;
    /** Centre of the 16 px block (the pipe bore is centred). */
    private static final float CENTRE = 8f;

    /** Prevents one broken frame from spamming the log every frame. */
    private boolean faultLogged;

    public PipeBlockEntityRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public void render(PipeBlockEntity pipe, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int light, int overlay)
    {
        try
        {
            IChemicalContainer container = pipe.getBuffer();
            if (container == null || container.isEmpty()) return;

            double totalVolume = container.getTotalVolume();
            int estimated = colourOf(container);
            int argb = PipeGlassFill.liquidArgb(totalVolume, container.getCapacity(), estimated);
            float fill = PipeGlassFill.fillFraction(totalVolume, container.getCapacity());
            // empty, over-full with no colour, or unestimable -> nothing to draw
            if (!PipeGlassFill.visible(argb) || fill <= 0f) return;

            VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));
            renderColumn(pose, vc, fill, argb, light, overlay);
            if (PipeGlassFill.bubbleCount(fill) > 0)
                renderBubbles(pipe, pose, vc, fill, partialTick, light, overlay);
        }
        catch (RuntimeException e)
        {
            if (!faultLogged)
            {
                faultLogged = true;
                com.chemical.ChemicalMod.LOGGER.error(
                        "Pipe renderer fault at {} - skipping this frame", pipe.getBlockPos(), e);
            }
        }
    }

    private static void renderColumn(PoseStack pose, VertexConsumer vc, float fill, int argb,
                                     int light, int overlay)
    {
        float top = PipeGlassFill.columnTopY(fill);
        float x0 = CENTRE - PipeGlassFill.RADIUS;
        float x1 = CENTRE + PipeGlassFill.RADIUS;
        GlassGeometry.box(pose, vc, x0, PipeGlassFill.BOTTOM_Y, x0, x1, top, x1,
                argb & 0xFFFFFF, LIQUID_ALPHA, light, overlay);
    }

    /**
     * One or two white dots inside the column. Their height is a pure function
     * of the client clock ({@code gameTime + partialTick}), so nothing has to be
     * stored or synced for the animation.
     */
    private static void renderBubbles(PipeBlockEntity pipe, PoseStack pose, VertexConsumer vc,
                                      float fill, float partialTick, int light, int overlay)
    {
        double ticks = (pipe.getLevel() == null ? 0L : pipe.getLevel().getGameTime()) + partialTick;
        float half = PipeGlassFill.BUBBLE_SIZE / 2f;
        int count = PipeGlassFill.bubbleCount(fill);
        for (int i = 0; i < count; i++)
        {
            float y = PipeGlassFill.bubbleCenterY(fill, ticks, i);
            // small fixed offsets so two bubbles never sit exactly on top of each other
            float x = CENTRE + (i == 0 ? -0.55f : 0.55f);
            float z = CENTRE + (i == 0 ? 0.45f : -0.40f);
            GlassGeometry.box(pose, vc, x - half, y - half, z - half,
                    x + half, y + half, z + half, BUBBLE_COLOUR, BUBBLE_ALPHA, light, overlay);
        }
    }

    /**
     * ARGB of the dominant buffer component, or 0 when nothing can be
     * estimated. Substance ids are always looked up (never constructed here),
     * so a data pack that removed an old id simply paints nothing.
     */
    private static int colourOf(IChemicalContainer container)
    {
        String dominant = null;
        double best = 0.0;
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            double volume = container.getVolume(entry.getKey());
            if (volume > best)
            {
                best = volume;
                dominant = entry.getKey();
            }
        }
        if (dominant == null) return 0;
        Substance substance = SubstanceManager.get(dominant).orElse(null);
        return FluidColorEstimator.estimate(substance).argb();
    }
}
