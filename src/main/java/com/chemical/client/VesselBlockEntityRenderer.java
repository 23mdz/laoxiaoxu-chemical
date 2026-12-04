package com.chemical.client;

import com.chemical.block.VesselBlock;
import com.chemical.blockentity.VesselBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Renders the contents fill and the mounted equipment of a vessel.
 *
 * <p>Contents: a translucent tinted cube, the colour of the dominant
 * substance by volume (gas fills the glass, liquids only up to the fill
 * level). Equipment: real geometry from {@link AttachmentModels}, stacked on
 * the neck in mount order.</p>
 */
public class VesselBlockEntityRenderer implements BlockEntityRenderer<VesselBlockEntity>
{
    private static final float GLASS_Y = 2f;
    /** Neck height above the block floor per size index (matches the models). */
    private static final int[] NECK_Y = {9, 10, 11, 12, 13};

    private static final ResourceLocation FILL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/block/fill.png");
    private static final int GLASS_COLOUR = 0xD6ECF7;

    /** Prevents one broken attachment from spamming the log every frame. */
    private boolean faultLogged;

    public VesselBlockEntityRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public void render(VesselBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int light, int overlay)
    {
        try
        {
            if (!be.getContainer().isEmpty())
                renderContents(be, pose, buffer, light, overlay);
            if (!be.getAttachments().isEmpty())
                renderAttachments(be, pose, buffer, light, overlay, partialTick);
        }
        catch (RuntimeException e)
        {
            if (!faultLogged)
            {
                faultLogged = true;
                com.chemical.ChemicalMod.LOGGER.error("Vessel renderer fault at {} - skipping this frame",
                        be.getBlockPos(), e);
            }
        }
    }

    private void renderContents(VesselBlockEntity be, PoseStack pose, MultiBufferSource buffer,
                                int light, int overlay)
    {
        // cached on the block entity: the old version walked the whole inventory
        // (with a registry lookup per entry) on every frame
        double fill = be.renderFillFraction();
        int color = be.renderColor();
        int substanceState = be.renderSubstanceState();
        BlockState state = be.getBlockState();
        int size = state.hasProperty(VesselBlock.SIZE) ? state.getValue(VesselBlock.SIZE) : 1;
        float f = 0.62f + 0.095f * (size - 1);
        float half = 5f * f;
        float height = 13f * f;

        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;

        VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));
        float x0 = 8f - half;
        float x1 = 8f + half;
        if (substanceState == 2)
        {
            GlassGeometry.box(pose, vc, x0, GLASS_Y + 0.5f, x0, x1, GLASS_Y + height, x1,
                    (r << 16) | (g << 8) | b, 28, light, overlay);
        }
        else
        {
            float top = GLASS_Y + 0.2f + (float) (fill * height);
            GlassGeometry.box(pose, vc, x0, GLASS_Y + 0.2f, x0, x1, top, x1,
                    (r << 16) | (g << 8) | b, substanceState == 1 ? 210 : 170,
                    light, overlay);
        }
    }

    private void renderAttachments(VesselBlockEntity be, PoseStack pose, MultiBufferSource buffer,
                                   int light, int overlay, float partialTick)
    {
        BlockState state = be.getBlockState();
        int size = state.hasProperty(VesselBlock.SIZE) ? state.getValue(VesselBlock.SIZE) : 1;
        float y = NECK_Y[Math.max(0, Math.min(NECK_Y.length - 1, size - 1))];

        VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));
        // socket ring on the neck
        GlassGeometry.ring(pose, vc, 8f, y - 0.6f, 8f, 2.6f, 0.5f, 10, GLASS_COLOUR, 170, light, overlay);

        float time = be.getLevel() == null ? 0f : be.getLevel().getGameTime() + partialTick;
        int stirRpm = be.getStirRpm();
        float spinSpeed = stirRpm > 0 ? 6f + stirRpm * 0.03f : 0f;
        for (String apparatusId : be.getAttachments())
        {
            com.chemical.apparatus.AttachmentShape.Kind kind = AttachmentModels.kindOf(apparatusId);
            boolean spinning = kind == com.chemical.apparatus.AttachmentShape.Kind.STIR_ROD
                    && spinSpeed > 0f;
            if (spinning)
            {
                // the stir rod and its paddle turn around the vessel axis
                pose.pushPose();
                pose.translate(0.5f, 0f, 0.5f);
                pose.mulPose(Axis.YP.rotationDegrees(time * spinSpeed));
                pose.translate(-0.5f, 0f, -0.5f);
            }
            float used = AttachmentModels.render(apparatusId, kind, pose, vc, light, overlay, y);
            if (spinning) pose.popPose();
            y += used + 0.6f;
        }
    }
}
