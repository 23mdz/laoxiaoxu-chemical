package com.chemical.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * V11-02: shared geometry for the 3x3 status lamp on top of a device.
 *
 * <p>A dark 4x4 bezel sits slightly above the block top and the 3x3 lamp is
 * drawn on top of it with a full-bright light value, so the lamp is readable
 * in the dark and from above. The footprint stays 3x3 (x 12..15, z 1..4); a
 * dark base is always drawn and the lit cells trace the state's
 * {@link LampShape}, so the state can be read without colour: square = run,
 * triangle = alarm, cross = fault. The host renderer picks the
 * {@link DeviceLamp} state and the game time; this helper only draws it.</p>
 *
 * <p>V21.1: ALARM blinks per the art guide's 0.5 s square wave. In its dark
 * half-cycle the lamp draws the same off cap as {@link DeviceLamp#OFF}; RUN
 * and FAULT stay steady and keep their square / cross silhouettes.</p>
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
    /** One lamp pixel on the 3x3 grid. */
    private static final float CELL = 1f;
    /** Base and lit cap split the original 16.06..16.20 lamp height. */
    private static final float BASE_Y0 = 16.06f;
    private static final float BASE_Y1 = 16.18f;
    private static final float CAP_Y1 = 16.20f;
    private static final float BEZEL_PAD = 0.5f;
    private static final int BEZEL_COLOUR = 0x1E2228;

    /** Cell indices ({@code row * 3 + column}) lit for the triangle. */
    private static final int[] TRIANGLE_CELLS = {1, 4, 6, 7, 8};
    /** Cell indices lit for the diagonal cross. */
    private static final int[] CROSS_CELLS = {0, 2, 4, 6, 8};

    private DeviceLampRender()
    {
    }

    /**
     * Draws the bezel and the state lamp. {@code vc} must be the vertex
     * consumer of a translucent fill render type; a {@code null} lamp draws
     * the dark off state. {@code gameTime} drives the ALARM blink and comes
     * from the client level, not from a wall clock, so server time freezes
     * the lamp with the rest of the world.
     */
    static void draw(PoseStack pose, VertexConsumer vc, DeviceLamp lamp, int overlay,
                     long gameTime)
    {
        DeviceLamp state = DeviceLamp.resolve(lamp);
        LampShape shape = state.shape();
        GlassGeometry.box(pose, vc,
                X0 - BEZEL_PAD, 16.01f, Z0 - BEZEL_PAD,
                X1 + BEZEL_PAD, 16.06f, Z1 + BEZEL_PAD,
                BEZEL_COLOUR, 255, FULL_BRIGHT, overlay);
        // Dark base: the off colour is also the unlit part of every shape, so
        // the silhouette stays readable in daylight and at full brightness.
        GlassGeometry.box(pose, vc,
                X0, BASE_Y0, Z0,
                X1, BASE_Y1, Z1,
                DeviceLamp.OFF.rgb(), 255, FULL_BRIGHT, overlay);
        if (shape == null || !state.litAt(gameTime))
        {
            // OFF / unknown, or the dark half-cycle of the ALARM blink: the
            // dark cap keeps the 3x3 lamp footprint readable either way.
            GlassGeometry.box(pose, vc,
                    X0, BASE_Y1, Z0,
                    X1, CAP_Y1, Z1,
                    DeviceLamp.OFF.rgb(), 255, FULL_BRIGHT, overlay);
            return;
        }
        if (shape == LampShape.SQUARE)
        {
            GlassGeometry.box(pose, vc,
                    X0, BASE_Y1, Z0,
                    X1, CAP_Y1, Z1,
                    state.rgb(), 255, FULL_BRIGHT, overlay);
            return;
        }
        int[] cells = shape == LampShape.TRIANGLE ? TRIANGLE_CELLS : CROSS_CELLS;
        for (int cell : cells)
        {
            int column = cell % 3;
            int row = cell / 3;
            float cx = X0 + column * CELL;
            float cz = Z0 + row * CELL;
            GlassGeometry.box(pose, vc,
                    cx, BASE_Y1, cz,
                    cx + CELL, CAP_Y1, cz + CELL,
                    state.rgb(), 255, FULL_BRIGHT, overlay);
        }
    }
}
