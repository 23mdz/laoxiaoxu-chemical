package com.chemical.client;

import com.chemical.blockentity.CoolingJacketBlockEntity;
import com.chemical.container.IChemicalContainer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/**
 * V11-01/V11-02: the cooling jacket's coolant column and status lamp.
 *
 * <p>The glass body of the model is transparent; this renderer paints the
 * coolant holdup inside it and a brighter stripe that slides down with the
 * {@link DeviceAnimation#COOLING_JACKET} phase while flow is running. The
 * 3x3 lamp on the brass top turns green while coolant flows.</p>
 */
public class CoolingJacketBlockEntityRenderer
        implements BlockEntityRenderer<CoolingJacketBlockEntity>
{
    private static final ResourceLocation FILL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/block/fill.png");
    private static final int COOLANT = 0x4FA8D8;
    private static final int COOLANT_HIGHLIGHT = 0xD8F4FF;

    /** Prevents one broken frame from spamming the log every frame. */
    private boolean faultLogged;

    public CoolingJacketBlockEntityRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public void render(CoolingJacketBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int light, int overlay)
    {
        try
        {
            IChemicalContainer coolant = be.getCoolant();
            long gameTime = be.getLevel() == null ? 0L : be.getLevel().getGameTime();
            float fill = fillFraction(coolant);
            boolean flowing = be.getCoolantFlowLPerS() > 0.0 && fill > 0.01f;
            float phase = DeviceAnimation.COOLING_JACKET.phase(flowing, false,
                    gameTime, partialTick);
            VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));

            if (fill > 0.01f)
            {
                float top = 2f + 10f * fill;
                GlassGeometry.box(pose, vc, 2f, 2f, 2f, 14f, top, 14f,
                        COOLANT, 170, light, overlay);
                if (flowing)
                {
                    // a stripe travelling down the coolant column
                    float stripeY = 2f + 10f * fill * (1f - phase);
                    GlassGeometry.box(pose, vc, 2.05f, stripeY, 2.05f,
                            13.95f, stripeY + 0.5f, 13.95f,
                            COOLANT_HIGHLIGHT, 190, light, overlay);
                }
            }
            DeviceLampRender.draw(pose, vc,
                    DeviceLamp.forDevice(flowing, false, false), overlay, gameTime);
        }
        catch (RuntimeException e)
        {
            if (!faultLogged)
            {
                faultLogged = true;
                com.chemical.ChemicalMod.LOGGER.error(
                        "Cooling jacket renderer fault at {} - skipping this frame",
                        be.getBlockPos(), e);
            }
        }
    }

    private static float fillFraction(IChemicalContainer coolant)
    {
        if (coolant == null) return 0f;
        double capacity = coolant.getCapacity();
        double volume = coolant.getTotalVolume();
        if (!(capacity > 0.0) || !Double.isFinite(volume)) return 0f;
        return (float) Math.max(0.0, Math.min(1.0, volume / capacity));
    }
}
