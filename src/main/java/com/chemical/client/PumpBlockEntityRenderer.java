package com.chemical.client;

import com.chemical.block.PumpBlock;
import com.chemical.blockentity.PumpBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Animated pump: two cog wheels and a shaft spin on the casing. The rotation
 * direction follows the pump mode (extract vs insert) so the block visibly
 * shows what it is doing, Create-style.
 */
public class PumpBlockEntityRenderer implements BlockEntityRenderer<PumpBlockEntity>
{
    private static final ResourceLocation FILL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/block/fill.png");
    private static final int BRASS = 0xC08A3E;
    private static final int DARK_BRASS = 0x8A5B22;

    public PumpBlockEntityRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public void render(PumpBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int light, int overlay)
    {
        BlockState state = be.getBlockState();
        boolean extract = state.hasProperty(PumpBlock.EXTRACT) && state.getValue(PumpBlock.EXTRACT);
        float time = be.getLevel() == null ? 0 : be.getLevel().getGameTime() + partialTick;
        // spin with the effective (redstone-modulated) RPM, stop when idle. The
        // control mode, live signal and P2.7 alarm flag arrive in the block
        // entity update tag, so the render thread can compute the effective
        // speed without a ticker. An alarm stops the gears so a failed network
        // is visible at a glance (the shaft keeps its pose while stopped).
        int rpm = be.effectiveSpeedRpm();
        boolean running = rpm > 0 && !be.getTank().isEmpty() && !be.isAlarmActive();
        float speed = rpm / 300.0f * 12.0f;
        float angle = running ? (extract ? -1 : 1) * (time * speed) : 0f;

        VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));
        // drive shaft
        GlassGeometry.frustum(pose, vc, 8f, 11.5f, 8f, 8f, 14.4f, 8f, 0.7f, 0.7f, 8,
                DARK_BRASS, 255, light, overlay);

        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(angle));
        pose.translate(-0.5, 0, -0.5);
        GlassGeometry.gear(pose, vc, 6.0f, 13.2f, 8.0f, 2.5f, 1.0f, 8, BRASS, 255, light, overlay);
        pose.popPose();

        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-angle * 1.6f));
        pose.translate(-0.5, 0, -0.5);
        GlassGeometry.gear(pose, vc, 10.6f, 13.2f, 8.0f, 1.9f, 1.0f, 7, DARK_BRASS, 255, light, overlay);
        pose.popPose();
    }
}
