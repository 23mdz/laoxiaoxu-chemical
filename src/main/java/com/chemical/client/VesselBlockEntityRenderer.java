package com.chemical.client;

import com.chemical.block.VesselBlock;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.PressureModel;
import com.chemical.chemistry.SafetyRegistry;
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

    /**
     * P2.9b pressure gauge plate on the front of the flask body, in pixels:
     * just above the base and below the contents cube (which starts at y 2.2),
     * and in front of the glass recess (z 11), so it never covers the fill.
     */
    private static final float GAUGE_X0 = 6.2f;
    private static final float GAUGE_X1 = 9.8f;
    private static final float GAUGE_Y0 = 1.15f;
    private static final float GAUGE_Y1 = 2.05f;
    private static final float GAUGE_Z = 11.05f;
    private static final int GAUGE_BEZEL_COLOUR = 0x30343A;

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
        renderPressureGauge(be, pose, vc, light, overlay);
    }

    /**
     * P2.9b: the in-world pressure gauge. Only a sealed vessel builds up
     * pressure, so an open vessel shows no gauge. The face colour comes from
     * {@link VesselRenderColors#pressureTint} against the configured safety
     * limit; the plate sits below the contents cube, so it never covers the
     * fill.
     */
    private void renderPressureGauge(VesselBlockEntity be, PoseStack pose, VertexConsumer vc,
                                     int light, int overlay)
    {
        var container = be.getContainer();
        if (container == null || !container.isSealed()) return;
        double kpa = PressureModel.pressureKpa(container);
        int face = VesselRenderColors.pressureTint(kpa, SafetyRegistry.pressureLimitKpa());
        // dark bezel, then the coloured face slightly in front of it
        GlassGeometry.box(pose, vc, GAUGE_X0 - 0.3f, GAUGE_Y0 - 0.2f, GAUGE_Z,
                GAUGE_X1 + 0.3f, GAUGE_Y1 + 0.2f, GAUGE_Z + 0.5f,
                GAUGE_BEZEL_COLOUR, 220, light, overlay);
        GlassGeometry.box(pose, vc, GAUGE_X0, GAUGE_Y0, GAUGE_Z + 0.5f,
                GAUGE_X1, GAUGE_Y1, GAUGE_Z + 0.9f, face, 240, light, overlay);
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
