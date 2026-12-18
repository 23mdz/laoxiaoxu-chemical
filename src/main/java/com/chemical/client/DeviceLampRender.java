package com.chemical.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * V11-02: shared geometry for the 3x3 status lamp on top of a device.
 *
 * <p>A dark 4x4 bezel sits slightly above the block top and the 3x3 lamp is
 * drawn on top of it with a full-bright light value, so the lamp is readable
 * in the dark and from above. The host renderer picks the {@link DeviceLamp}
 * state; this helper only draws it.</p>
 */
final class DeviceLampRender
{
    /** Light value used by the lamp: full sky and block light. */
    static final int FULL_BRIGHT = 0xF000F0;
    /** Lamp occupies x 12..15, z 1..4 on the block top. */
    private static final float X0 = 12f;
    private static final float X1 = 15f;
    private static final float Z0 = 1f;
    private static final float Z1 = 4f;
    private static final float BEZEL_PAD = 0.5f;
    private static final int BEZEL_COLOUR = 0x1E2228;

    private DeviceLampRender()
    {
    }

    /**
     * Draws the bezel and the coloured 3x3 lamp. {@code vc} must be the vertex
     * consumer of a translucent fill render type; a {@code null} lamp draws
     * the dark off state.
     */
    static void draw(PoseStack pose, VertexConsumer vc, DeviceLamp lamp, int overlay)
    {
        DeviceLamp state = lamp == null ? DeviceLamp.OFF : lamp;
        GlassGeometry.box(pose, vc,
                X0 - BEZEL_PAD, 16.01f, Z0 - BEZEL_PAD,
                X1 + BEZEL_PAD, 16.06f, Z1 + BEZEL_PAD,
                BEZEL_COLOUR, 255, FULL_BRIGHT, overlay);
        GlassGeometry.box(pose, vc,
                X0, 16.06f, Z0,
                X1, 16.20f, Z1,
                state.rgb(), 255, FULL_BRIGHT, overlay);
    }
}
