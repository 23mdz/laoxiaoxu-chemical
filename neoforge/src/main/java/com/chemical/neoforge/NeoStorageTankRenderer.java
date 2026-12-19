package com.chemical.neoforge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import org.joml.Matrix4f;

/**
 * V20 P4h2 storage tank liquid-level BER.
 *
 * <p>Follows the 1.20.1 continuous-process renderer idea (a coloured box
 * overlaid just outside each side face, because the base cube model is
 * opaque) but draws a vertical sight gauge instead of the full face: a dark
 * frame plus a water-coloured column whose height is the fill fraction from
 * {@link NeoClientGui#tankFillFraction} (waterMoles / capacity). The fill uses
 * the same water colour family as the 1.20.1 absorber. The renderer reads the
 * block entity data that the pump and right-click paths sync to the client.</p>
 *
 * <p>Coordinates are in block units (1.0 = one block, 1/16 = one model pixel),
 * so the 4x12 model-pixel gauge is {@code 4/16 x 12/16} rather than 4x12
 * blocks.</p>
 */
public class NeoStorageTankRenderer implements BlockEntityRenderer<NeoStorageTankBlockEntity>
{
    private static final int FRAME = 0x30343A;
    private static final int WATER = 0x4FA8D8;
    private static final int SURFACE = 0xD8F4FF;
    private static final float FACE_OUTER = -0.02f;
    private static final float FACE_INNER = -0.03f;
    private static final float FACE_SURFACE = -0.04f;
    private static final float GAUGE_X1 = 6.0f / 16.0f;
    private static final float GAUGE_X2 = 10.0f / 16.0f;
    private static final float GAUGE_Y1 = 2.0f / 16.0f;
    private static final float GAUGE_Y2 = 14.0f / 16.0f;
    private static final float INSET_X = 0.6f / 16.0f;
    private static final float INSET_BOTTOM = 0.5f / 16.0f;
    private static final float SURFACE_HEIGHT = 0.3f / 16.0f;

    public NeoStorageTankRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public void render(NeoStorageTankBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int light, int overlay)
    {
        double fill = NeoClientGui.tankFillFraction(be.getWaterMoles(),
                NeoStorageTankBlockEntity.CAPACITY_MOLES);
        float top = GAUGE_Y1 + (GAUGE_Y2 - GAUGE_Y1) * (float) fill;
        VertexConsumer vc = buffer.getBuffer(RenderType.debugQuads());
        for (int face = 0; face < 4; face++)
        {
            pose.pushPose();
            pose.translate(0.5f, 0f, 0.5f);
            pose.mulPose(Axis.YP.rotationDegrees(face * 90f));
            pose.translate(-0.5f, 0f, -0.5f);
            Matrix4f matrix = pose.last().pose();
            quad(vc, matrix, GAUGE_X1, GAUGE_Y1, GAUGE_X2, GAUGE_Y2, FACE_OUTER, FRAME, 190);
            if (fill > 0.001)
            {
                quad(vc, matrix, GAUGE_X1 + INSET_X, GAUGE_Y1 + INSET_BOTTOM,
                        GAUGE_X2 - INSET_X, top, FACE_INNER, WATER, 215);
                quad(vc, matrix, GAUGE_X1 + INSET_X, top, GAUGE_X2 - INSET_X,
                        Math.min(GAUGE_Y2, top + SURFACE_HEIGHT), FACE_SURFACE, SURFACE, 230);
            }
            pose.popPose();
        }
    }

    private static void quad(VertexConsumer vc, Matrix4f matrix, float x1, float y1,
                             float x2, float y2, float z, int rgb, int alpha)
    {
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        float a = alpha / 255.0f;
        vc.addVertex(matrix, x1, y1, z).setColor(r, g, b, a);
        vc.addVertex(matrix, x1, y2, z).setColor(r, g, b, a);
        vc.addVertex(matrix, x2, y2, z).setColor(r, g, b, a);
        vc.addVertex(matrix, x2, y1, z).setColor(r, g, b, a);
    }
}
