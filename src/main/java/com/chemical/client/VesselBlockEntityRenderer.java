package com.chemical.client;

import com.chemical.block.VesselBlock;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.ChemConstants;
import com.chemical.chemistry.PressureModel;
import com.chemical.chemistry.SafetyRegistry;
import com.chemical.chemistry.diagnostics.DeviceDiagnostics;
import com.chemical.chemistry.diagnostics.DeviceStatus;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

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
            renderFeedback(be, pose, buffer, light, overlay, partialTick);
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

        long gameTime = be.getLevel() == null ? 0L : be.getLevel().getGameTime();
        int stirRpm = be.getStirRpm();
        double temperature = be.getContainer().getTemperature();
        boolean temperatureOk = Double.isFinite(temperature)
                && temperature >= 0.0 && temperature <= ChemConstants.MAX_TEMPERATURE_C;
        boolean stirFault = !temperatureOk || be.isAlarmActive();
        boolean stirRunning = stirRpm > 0 && !be.getContainer().isEmpty() && !stirFault;
        // V11-01: the stir rod advances on the shared DeviceAnimation phase; it
        // parks when the magnetic stirrer is off, the vessel is empty, the
        // network alarms or the temperature is out of range.
        float stirPhase = DeviceAnimation.STIRRER.phase(stirRunning, stirFault, gameTime,
                partialTick, stirRpm);
        for (String apparatusId : be.getAttachments())
        {
            com.chemical.apparatus.AttachmentShape.Kind kind = AttachmentModels.kindOf(apparatusId);
            boolean spinning = kind == com.chemical.apparatus.AttachmentShape.Kind.STIR_ROD
                    && stirRunning;
            if (spinning)
            {
                // the stir rod and its paddle turn around the vessel axis
                pose.pushPose();
                pose.translate(0.5f, 0f, 0.5f);
                pose.mulPose(Axis.YP.rotationDegrees(
                        stirPhase * 360f * DeviceAnimation.STIRRER.direction()));
                pose.translate(-0.5f, 0f, -0.5f);
            }
            float used = AttachmentModels.render(apparatusId, kind, pose, vc, light, overlay, y);
            if (spinning) pose.popPose();
            y += used + 0.6f;
        }
    }

    /**
     * V11-01/V11-02: working feedback on top of the traditional contents and
     * attachment pass.
     *
     * <ul>
     *   <li>heating mantle below: a red glow at the vessel base, pulsing with
     *       {@link DeviceAnimation#HEATING_MANTLE};</li>
     *   <li>distillation glassware: three bubbles drifting up with
     *       {@link DeviceAnimation#DISTILLATION};</li>
     *   <li>the 3x3 status lamp on the top face, derived from the V10
     *       {@link DeviceStatus} rows and the vessel's running/alarm flags.</li>
     * </ul>
     *
     * <p>The heating glow and bubbles require a filled, working vessel (a
     * reaction, heating or stirring); every animation stops when the network
     * alarms or the temperature leaves the simulated range
     * ({@code 0..1500 C}) - a stopped or abnormal device is visually parked.</p>
     */
    private void renderFeedback(VesselBlockEntity be, PoseStack pose, MultiBufferSource buffer,
                                int light, int overlay, float partialTick)
    {
        var container = be.getContainer();
        if (container == null) return;
        long gameTime = be.getLevel() == null ? 0L : be.getLevel().getGameTime();
        double temperature = container.getTemperature();
        boolean temperatureOk = Double.isFinite(temperature)
                && temperature >= 0.0 && temperature <= ChemConstants.MAX_TEMPERATURE_C;
        boolean alarm = be.isAlarmActive();
        boolean fault = !temperatureOk || alarm;
        boolean filled = !container.isEmpty();
        boolean heated = be.isHeatedByMachine();
        boolean reacting = !be.getActiveReaction().isEmpty();
        int stirRpm = be.getStirRpm();
        boolean stirring = stirRpm > 0 && filled && !fault;

        VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(FILL_TEXTURE));
        if (heated && filled && !fault)
        {
            float pulse = 0.5f + 0.5f * (float) Math.sin(
                    DeviceAnimation.HEATING_MANTLE.phase(true, false, gameTime, partialTick)
                            * Math.PI * 2.0);
            int alpha = 45 + Math.round(pulse * 95f);
            GlassGeometry.box(pose, vc, 2.5f, 0.15f, 2.5f, 13.5f, 1.05f, 13.5f,
                    0xE0452F, alpha, DeviceLampRender.FULL_BRIGHT, overlay);
        }
        if (filled && !fault && (reacting || heated || stirring) && isDistillationVessel(be))
            renderBubbles(be, pose, vc, light, overlay, gameTime, partialTick);

        List<DeviceStatus> statuses = DeviceDiagnostics.inspect(
                GaugeOverlay.observation(container));
        boolean working = reacting || heated || stirRpm > 0;
        DeviceLamp lamp = DeviceLamp.forDevice(working, alarm, !temperatureOk, statuses);
        DeviceLampRender.draw(pose, vc, lamp, overlay, gameTime);
    }

    /** V11-01: rising bubbles while a distillation vessel is working. */
    private void renderBubbles(VesselBlockEntity be, PoseStack pose, VertexConsumer vc,
                               int light, int overlay, long gameTime, float partialTick)
    {
        double fill = be.renderFillFraction();
        if (fill <= 0.02) return;
        BlockState state = be.getBlockState();
        int size = state.hasProperty(VesselBlock.SIZE) ? state.getValue(VesselBlock.SIZE) : 1;
        float f = 0.62f + 0.095f * (size - 1);
        float height = 13f * f;
        float phase = DeviceAnimation.DISTILLATION.phase(true, false, gameTime, partialTick);
        float[] xs = {-1.6f, 1.3f, 0.2f};
        float[] zs = {0.9f, -1.1f, 1.5f};
        for (int i = 0; i < xs.length; i++)
        {
            float local = (phase + i / (float) xs.length) % 1f;
            float y = GLASS_Y + 0.6f + (float) (fill * height) * local;
            float x = 8f + xs[i];
            float z = 8f + zs[i];
            GlassGeometry.box(pose, vc, x - 0.25f, y, z - 0.25f,
                    x + 0.25f, y + 0.5f, z + 0.25f,
                    0xEAF6FA, 150, light, overlay);
        }
    }

    /** V11-01: a vessel belongs to the distillation family by type, shape or attachment. */
    private static boolean isDistillationVessel(VesselBlockEntity be)
    {
        var type = be.getTypeOrPlaceholder();
        if (type != null)
        {
            if (DeviceAnimation.forApparatus(type.id()) == DeviceAnimation.DISTILLATION) return true;
            if (DeviceAnimation.forApparatus(type.shape()) == DeviceAnimation.DISTILLATION) return true;
        }
        if (DeviceAnimation.forApparatus(be.getApparatusId()) == DeviceAnimation.DISTILLATION)
            return true;
        for (String attachment : be.getAttachments())
            if (DeviceAnimation.forApparatus(attachment) == DeviceAnimation.DISTILLATION)
                return true;
        return false;
    }
}
