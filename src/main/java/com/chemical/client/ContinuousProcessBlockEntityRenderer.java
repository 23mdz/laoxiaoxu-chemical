package com.chemical.client;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.container.IChemicalContainer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/**
 * V11-01/V11-02: working animations and the status lamp of the continuous
 * process line.
 *
 * <p>The P3.4/P4.2 blocks are plain cubes without a facing property, so the
 * animated parts are drawn on all four side faces (a piston sliding, the
 * absorber holdup, the separator's two phases, electrolyser sparks and the
 * roaster flame). The distillation column and CSTR reuse the droplet and
 * stirrer states. The base cube model stays untouched; this renderer only
 * overlays geometry and the 3x3 lamp on top.</p>
 */
public class ContinuousProcessBlockEntityRenderer
        implements BlockEntityRenderer<ContinuousProcessBlockEntity>
{
    private static final ResourceLocation FILL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/block/fill.png");
    private static final int STEEL = 0xC8D0D8;
    private static final int DARK = 0x30343A;
    private static final int BRASS = 0xC08A3E;
    private static final int LIQUID = 0x4FA8D8;
    private static final int GAS = 0xA8D8FF;
    private static final int SPARK = 0x9BE7FF;
    private static final int FLAME_OUTER = 0xF5BE5F;
    private static final int FLAME_INNER = 0xE0452F;
    /** Front-face overlay: just outside the 0..16 cube, so the model never hides it. */
    private static final float FACE_BACK = -0.02f;
    private static final float FACE_FRONT = -0.10f;

    /** Prevents one broken frame from spamming the log every frame. */
    private boolean faultLogged;

    public ContinuousProcessBlockEntityRenderer(BlockEntityRendererProvider.Context context)
    {
    }

    @Override
    public void render(ContinuousProcessBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int light, int overlay)
    {
        try
        {
            long gameTime = be.getLevel() == null ? 0L : be.getLevel().getGameTime();
            boolean running = be.isWorking();
            boolean fault = "error".equals(be.status());
            boolean alarm = !be.diagnostics().isEmpty();
            VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));
            IChemicalContainer container = be.getContainer();

            switch (be.deviceKind())
            {
                case COMPRESSOR -> renderCompressor(pose, vc, running, fault,
                        gameTime, partialTick, light, overlay);
                case ABSORBER -> renderAbsorber(pose, vc, container, running, fault,
                        gameTime, partialTick, light, overlay);
                case GAS_SEPARATION -> renderGasSeparator(pose, vc, container, running, fault,
                        gameTime, partialTick, light, overlay);
                case ELECTROLYZER -> renderElectrolyzer(pose, vc, running, fault,
                        gameTime, partialTick, light, overlay);
                case ROASTER -> renderRoaster(pose, vc, running, fault,
                        gameTime, partialTick, light, overlay);
                case DISTILLATION -> renderDistillation(pose, vc, running, fault,
                        gameTime, partialTick, light, overlay);
                case CSTR -> renderStirrer(pose, vc, running, fault,
                        gameTime, partialTick, light, overlay);
                default -> { }
            }
            // V11-02: one lamp for every process block, even the kinds without
            // a dedicated animation, so a fault is visible from the top.
            DeviceLampRender.draw(pose, vc,
                    DeviceLamp.forDevice(running, alarm, fault), overlay, gameTime);
        }
        catch (RuntimeException e)
        {
            if (!faultLogged)
            {
                faultLogged = true;
                com.chemical.ChemicalMod.LOGGER.error(
                        "Continuous process renderer fault at {} - skipping this frame",
                        be.getBlockPos(), e);
            }
        }
    }

    /** Runs the face drawing four times around the block's vertical axis. */
    private static void beginFace(PoseStack pose, int face)
    {
        pose.pushPose();
        pose.translate(0.5f, 0f, 0.5f);
        pose.mulPose(Axis.YP.rotationDegrees(face * 90f));
        pose.translate(-0.5f, 0f, -0.5f);
    }

    private static void endFace(PoseStack pose)
    {
        pose.popPose();
    }

    /** V11-01: reciprocating compressor piston, +/-1.5 px, parked in the middle. */
    private static void renderCompressor(PoseStack pose, VertexConsumer vc,
                                         boolean running, boolean fault, long gameTime,
                                         float partialTick, int light, int overlay)
    {
        float phase = DeviceAnimation.COMPRESSOR.phase(running, fault, gameTime, partialTick);
        float offset = (float) Math.sin(phase * Math.PI * 2.0) * 1.5f;
        for (int face = 0; face < 4; face++)
        {
            beginFace(pose, face);
            GlassGeometry.box(pose, vc, 4.5f, 3.5f, FACE_FRONT, 11.5f, 12.5f, FACE_BACK,
                    DARK, 170, light, overlay);
            GlassGeometry.box(pose, vc, 6.5f, 5.5f + offset, FACE_FRONT - 0.02f,
                    9.5f, 10.5f + offset, FACE_BACK - 0.01f,
                    STEEL, 240, light, overlay);
            endFace(pose);
        }
    }

    /** V11-01: absorber holdup column plus falling droplets. */
    private static void renderAbsorber(PoseStack pose, VertexConsumer vc,
                                       IChemicalContainer container, boolean running,
                                       boolean fault, long gameTime, float partialTick,
                                       int light, int overlay)
    {
        float phase = DeviceAnimation.ABSORBER.phase(running, fault, gameTime, partialTick);
        float fill = fillFraction(container);
        float surface = 2f + 9f * fill;
        float wave = fill > 0.01f ? (float) Math.sin(phase * Math.PI * 2.0) * 0.25f : 0f;
        for (int face = 0; face < 4; face++)
        {
            beginFace(pose, face);
            if (fill > 0.01f)
            {
                GlassGeometry.box(pose, vc, 4f, 2f, FACE_FRONT,
                        12f, surface, FACE_BACK, LIQUID, 180, light, overlay);
                GlassGeometry.box(pose, vc, 4f, surface + wave, FACE_FRONT - 0.01f,
                        12f, surface + wave + 0.4f, FACE_BACK - 0.01f,
                        0xD8F4FF, 200, light, overlay);
            }
            if (running && !fault)
            {
                for (int i = 0; i < 3; i++)
                {
                    float local = (phase + i / 3f) % 1f;
                    float y = 14f - local * 10f;
                    float x = 5f + i * 2.5f;
                    GlassGeometry.box(pose, vc, x, y, FACE_FRONT - 0.02f,
                            x + 0.6f, y + 0.6f, FACE_BACK - 0.02f,
                            LIQUID, 220, light, overlay);
                }
            }
            endFace(pose);
        }
    }

    /** V11-01: separator: liquid bottom, gas top and a droplet crossing the split. */
    private static void renderGasSeparator(PoseStack pose, VertexConsumer vc,
                                           IChemicalContainer container, boolean running,
                                           boolean fault, long gameTime, float partialTick,
                                           int light, int overlay)
    {
        float phase = DeviceAnimation.GAS_SEPARATOR.phase(running, fault, gameTime, partialTick);
        float fill = fillFraction(container);
        float liquidTop = 2f + 5f * fill;
        float dropY = 7f + phase * 2.5f;
        for (int face = 0; face < 4; face++)
        {
            beginFace(pose, face);
            if (fill > 0.01f)
                GlassGeometry.box(pose, vc, 3f, 2f, FACE_FRONT,
                        13f, liquidTop, FACE_BACK, LIQUID, 170, light, overlay);
            if (running && !fault)
            {
                GlassGeometry.box(pose, vc, 3f, 11f, FACE_FRONT,
                        13f, 14f, FACE_BACK, GAS, 110, light, overlay);
                GlassGeometry.box(pose, vc, 7.5f, dropY, FACE_FRONT - 0.02f,
                        8.5f, dropY + 0.7f, FACE_BACK - 0.02f,
                        0xD8F4FF, 210, light, overlay);
            }
            endFace(pose);
        }
    }

    /** V11-01: electrolyser electrodes with flickering sparks. */
    private static void renderElectrolyzer(PoseStack pose, VertexConsumer vc,
                                           boolean running, boolean fault, long gameTime,
                                           float partialTick, int light, int overlay)
    {
        float phase = DeviceAnimation.ELECTROLYZER.phase(running, fault, gameTime, partialTick);
        float intensity = running && !fault
                ? (float) Math.abs(Math.sin(phase * Math.PI * 6.0)) : 0f;
        int sparkAlpha = 90 + Math.round(intensity * 140f);
        for (int face = 0; face < 4; face++)
        {
            beginFace(pose, face);
            GlassGeometry.box(pose, vc, 5f, 4f, FACE_FRONT,
                    6f, 12f, FACE_BACK, STEEL, 235, light, overlay);
            GlassGeometry.box(pose, vc, 9f, 4f, FACE_FRONT,
                    10f, 12f, FACE_BACK, STEEL, 235, light, overlay);
            if (intensity > 0.05f)
            {
                GlassGeometry.box(pose, vc, 6.2f, 7f, FACE_FRONT - 0.02f,
                        7.2f, 8f, FACE_BACK - 0.02f, SPARK, sparkAlpha, light, overlay);
                GlassGeometry.box(pose, vc, 8.8f, 9.5f, FACE_FRONT - 0.02f,
                        9.8f, 10.5f, FACE_BACK - 0.02f, SPARK, sparkAlpha, light, overlay);
            }
            endFace(pose);
        }
    }

    /** V11-01: roaster flames flicker at the bottom of the kiln face. */
    private static void renderRoaster(PoseStack pose, VertexConsumer vc,
                                      boolean running, boolean fault, long gameTime,
                                      float partialTick, int light, int overlay)
    {
        float phase = DeviceAnimation.ROASTER.phase(running, fault, gameTime, partialTick);
        if (!running || fault) return;
        for (int i = 0; i < 3; i++)
        {
            // per-tongue phase offset, so the three flames never move in lockstep
            float local = (phase + i * 0.31f) % 1f;
            float height = 2f + 3f * (float) Math.abs(Math.sin(local * Math.PI * 2.0));
            float x = 5.5f + i * 2f;
            for (int face = 0; face < 4; face++)
            {
                beginFace(pose, face);
                GlassGeometry.box(pose, vc, x, 2f, FACE_FRONT,
                        x + 1.2f, 2f + height, FACE_BACK, FLAME_OUTER, 190, light, overlay);
                GlassGeometry.box(pose, vc, x + 0.25f, 2f, FACE_FRONT - 0.02f,
                        x + 0.95f, 2f + height * 0.6f, FACE_BACK - 0.02f,
                        FLAME_INNER, 220, light, overlay);
                endFace(pose);
            }
        }
    }

    /** V11-01: distillation column reflux droplets. */
    private static void renderDistillation(PoseStack pose, VertexConsumer vc,
                                           boolean running, boolean fault, long gameTime,
                                           float partialTick, int light, int overlay)
    {
        float phase = DeviceAnimation.DISTILLATION.phase(running, fault, gameTime, partialTick);
        for (int face = 0; face < 4; face++)
        {
            beginFace(pose, face);
            GlassGeometry.box(pose, vc, 5f, 2f, FACE_FRONT,
                    11f, 3f, FACE_BACK, LIQUID, 150, light, overlay);
            if (running && !fault)
            {
                float y = 14f - phase * 10f;
                GlassGeometry.box(pose, vc, 7.6f, y, FACE_FRONT - 0.02f,
                        8.4f, y + 0.8f, FACE_BACK - 0.02f,
                        0xD8F4FF, 210, light, overlay);
            }
            endFace(pose);
        }
    }

    /** V11-01: CSTR stirrer paddle swinging across the face. */
    private static void renderStirrer(PoseStack pose, VertexConsumer vc,
                                      boolean running, boolean fault, long gameTime,
                                      float partialTick, int light, int overlay)
    {
        float phase = DeviceAnimation.STIRRER.phase(running, fault, gameTime, partialTick);
        float offset = (float) Math.sin(phase * Math.PI * 2.0) * 2f;
        for (int face = 0; face < 4; face++)
        {
            beginFace(pose, face);
            GlassGeometry.box(pose, vc, 7.5f, 5f, FACE_FRONT,
                    8.5f, 12f, FACE_BACK, DARK, 200, light, overlay);
            GlassGeometry.box(pose, vc, 5f + offset, 5f, FACE_FRONT - 0.02f,
                    11f + offset, 6f, FACE_BACK - 0.02f,
                    BRASS, 235, light, overlay);
            endFace(pose);
        }
    }

    /** Holdup fraction 0..1 (0 when the container is empty or invalid). */
    private static float fillFraction(IChemicalContainer container)
    {
        if (container == null) return 0f;
        double capacity = container.getCapacity();
        double volume = container.getTotalVolume();
        if (!(capacity > 0.0) || !Double.isFinite(volume)) return 0f;
        return (float) Math.max(0.0, Math.min(1.0, volume / capacity));
    }
}
