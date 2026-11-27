package com.chemical.client;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.block.VesselBlock;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import java.util.Map;

/**
 * Renders the contents (tinted translucent fill, gas fog) and the mounted
 * attachments of a vessel.
 */
public class VesselBlockEntityRenderer implements BlockEntityRenderer<VesselBlockEntity>
{
    // glass cuboid per SIZE (matches art/gen_block_models.py sizes)
    private static final int[] GLASS_W = {6, 8, 10, 12, 14};
    private static final int[] GLASS_H = {5, 7, 9, 11, 13};
    /** Vertical offset of the glass body (above the stand plate). */
    private static final float GLASS_Y = 2f;
    /** Plain white texture used for the tinted translucent fill. */
    private static final net.minecraft.resources.ResourceLocation FILL_TEXTURE =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("chemical", "textures/block/fill.png");

    public VesselBlockEntityRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public void render(VesselBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffer, int light, int overlay)
    {
        if (!be.getContainer().isEmpty())
            renderContents(be, pose, buffer, light, overlay);
        if (!be.getAttachments().isEmpty())
            renderAttachments(be, pose, buffer, light, overlay);
    }

    private void renderContents(VesselBlockEntity be, PoseStack pose, MultiBufferSource buffer, int light, int overlay)
    {
        var container = be.getContainer();
        double fill = Math.min(1.0, container.getTotalVolume() / Math.max(1, container.getCapacity()));
        int size = be.getBlockState().getValue(VesselBlock.SIZE);
        float f = 0.62f + 0.095f * (size - 1);
        float half = 5f * f;
        float height = 13f * f;

        // dominant substance (by volume)
        String dominant = null;
        double bestVol = -1;
        for (Map.Entry<String, Double> e : container.getContents().entrySet())
        {
            double vol = container.getVolume(e.getKey());
            if (vol > bestVol)
            {
                bestVol = vol;
                dominant = e.getKey();
            }
        }
        Substance s = SubstanceManager.getOrFallback(dominant);
        int r = (s.color() >> 16) & 0xFF;
        int g = (s.color() >> 8) & 0xFF;
        int b = s.color() & 0xFF;

        pose.pushPose();
        // coordinates are already block-local (renderer pose is translated to the block)
        float top = GLASS_Y + 0.2f + (float) (fill * height);
        VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));
        float x0 = 8f - half, x1 = 8f + half;
        if (s.state() == SubstanceState.GAS)
        {
            // gas fills the whole glass with a faint fog
            drawCube(pose, vc, x0, GLASS_Y + 0.5f, x0, x1, GLASS_Y + height, x1,
                    r, g, b, 28, light, overlay);
        }
        else
        {
            drawCube(pose, vc, x0, GLASS_Y + 0.2f, x0, x1, top, x1,
                    r, g, b, s.state() == SubstanceState.SOLID ? 210 : 170, light, overlay);
        }
        pose.popPose();
    }

    private void renderAttachments(VesselBlockEntity be, PoseStack pose, MultiBufferSource buffer, int light, int overlay)
    {
        var renderer = Minecraft.getInstance().getItemRenderer();
        int size = be.getBlockState().getValue(VesselBlock.SIZE);
        float f = 0.62f + 0.095f * (size - 1);
        float y = GLASS_Y + 14f * f;
        int count = be.getAttachments().size();
        int i = 0;
        for (String attachment : be.getAttachments())
        {
            var item = com.chemical.ChemicalRegistries.apparatusItem(attachment);
            if (item == null) continue;
            pose.pushPose();
            pose.translate(0.5, y / 16.0, 0.5);
            pose.mulPose(Axis.YP.rotationDegrees((360f / Math.max(1, count)) * i));
            pose.translate(0, 0, 0.18);
            pose.scale(0.55f, 0.55f, 0.55f);
            renderer.renderStatic(new ItemStack(item), ItemDisplayContext.FIXED, light, overlay, pose, buffer, be.getLevel(), 0);
            pose.popPose();
            i++;
        }
    }

    private void drawCube(PoseStack pose, VertexConsumer vc, float x0, float y0, float z0,
                          float x1, float y1, float z1, int r, int g, int b, int alpha,
                          int light, int overlay)
    {
        x0 /= 16f; y0 /= 16f; z0 /= 16f;
        x1 /= 16f; y1 /= 16f; z1 /= 16f;
        Matrix4f m = pose.last().pose();
        quad(vc, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, alpha, light, overlay);
        quad(vc, m, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, r, g, b, alpha, light, overlay);
        quad(vc, m, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, alpha, light, overlay);
        quad(vc, m, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, r, g, b, alpha, light, overlay);
        quad(vc, m, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, r, g, b, alpha, light, overlay);
        quad(vc, m, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, alpha, light, overlay);
    }

    private void quad(VertexConsumer vc, Matrix4f m,
                      float ax, float ay, float az, float bx, float by, float bz,
                      float cx, float cy, float cz, float dx, float dy, float dz,
                      int r, int g, int b, int alpha, int light, int overlay)
    {
        vc.vertex(m, ax, ay, az).color(r, g, b, alpha).uv(0, 0).overlayCoords(overlay).uv2(light).normal(0, 1, 0).endVertex();
        vc.vertex(m, bx, by, bz).color(r, g, b, alpha).uv(0, 1).overlayCoords(overlay).uv2(light).normal(0, 1, 0).endVertex();
        vc.vertex(m, cx, cy, cz).color(r, g, b, alpha).uv(1, 1).overlayCoords(overlay).uv2(light).normal(0, 1, 0).endVertex();
        vc.vertex(m, dx, dy, dz).color(r, g, b, alpha).uv(1, 0).overlayCoords(overlay).uv2(light).normal(0, 1, 0).endVertex();
    }
}
