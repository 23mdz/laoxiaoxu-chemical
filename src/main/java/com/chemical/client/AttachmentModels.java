package com.chemical.client;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.apparatus.AttachmentShape;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;


/**
 * Three-dimensional models for everything that can be mounted on a vessel
 * neck. The shape comes from the apparatus data ({@code "shape"}), so adding
 * a new attachment only needs a shape that appears here (with
 * {@link #CONNECTOR} as the generic fallback).
 *
 * <p>All methods draw in pixels relative to the block origin; the caller
 * places the attachment at the neck and stacks them vertically using the
 * returned height.</p>
 */
public final class AttachmentModels
{
    // glass, edge highlight, rubber, brass, column packing, thermometer red
    private static final int GLASS = 0xD6ECF7;
    private static final int EDGE = 0xF2FAFF;
    private static final int RUBBER = 0x353535;
    private static final int BRASS = 0xC08A3E;
    private static final int PACKING = 0xE8E0CC;
    private static final int RED = 0xC23B3B;

    private static final int A_GLASS = 110;
    private static final int A_EDGE = 190;
    private static final int A_SOLID = 255;

    /** True when the shape has a dedicated model (used by the self-test). */
    public static boolean hasModel(String shape)
    {
        return AttachmentShape.hasModel(shape);
    }

    public static int modelCount()
    {
        return AttachmentShape.modelCount();
    }

    /**
     * Draws the attachment standing on {@code y} at the block centre and
     * returns the vertical space it used, in pixels.
     */
    public static float render(String apparatusId, AttachmentShape.Kind kind, PoseStack pose, VertexConsumer vc,
                               int light, int overlay, float y)
    {
        float x = 8f;
        float z = 8f;
        switch (kind)
        {
            case THERMOMETER ->
            {
                GlassGeometry.sphere(pose, vc, x, y + 1.1f, z, 1.5f, 4, 8, RED, A_SOLID, light, overlay);
                GlassGeometry.frustum(pose, vc, x, y + 1.6f, z, x, y + 10.5f, z, 0.7f, 0.7f, 6,
                        EDGE, 200, light, overlay);
                GlassGeometry.ring(pose, vc, x, y + 4.2f, z, 1.0f, 0.35f, 8, GLASS, A_EDGE, light, overlay);
                return 11f;
            }
            case CONDENSER ->
            {
                boolean allihn = apparatusId.contains("allihn");
                boolean coil = apparatusId.contains("coil");
                boolean air = apparatusId.contains("air");
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 8.4f, z, 0.9f, 0.9f, 8,
                        GLASS, 150, light, overlay);
                if (!air)
                {
                    if (allihn)
                    {
                        for (float dy : new float[]{2.2f, 4.2f, 6.2f})
                            GlassGeometry.sphere(pose, vc, x, y + dy, z, 2.1f, 4, 10, GLASS, A_GLASS, light, overlay);
                    }
                    else if (coil)
                    {
                        for (float dy : new float[]{2.0f, 3.4f, 4.8f, 6.2f})
                            GlassGeometry.ring(pose, vc, x, y + dy, z, 1.7f, 0.6f, 10, EDGE, 150, light, overlay);
                    }
                    else
                    {
                        GlassGeometry.frustum(pose, vc, x, y + 1.2f, z, x, y + 7.0f, z, 2.4f, 2.4f, 10,
                                GLASS, 95, light, overlay);
                        // water inlet / outlet stubs
                        GlassGeometry.frustum(pose, vc, x - 2.2f, y + 2.2f, z, x - 4.6f, y + 2.6f, z, 0.45f, 0.45f, 6,
                                EDGE, A_EDGE, light, overlay);
                        GlassGeometry.frustum(pose, vc, x + 2.2f, y + 6.0f, z, x + 4.6f, y + 6.4f, z, 0.45f, 0.45f, 6,
                                EDGE, A_EDGE, light, overlay);
                    }
                }
                GlassGeometry.ring(pose, vc, x, y, z, 2.6f, 0.5f, 10, EDGE, A_EDGE, light, overlay);
                GlassGeometry.ring(pose, vc, x, y + 8.0f, z, 2.6f, 0.5f, 10, EDGE, A_EDGE, light, overlay);
                return 9f;
            }
            case COLUMN ->
            {
                boolean drying = apparatusId.contains("drying");
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 12f, z, 1.9f, 1.9f, 10,
                        GLASS, A_GLASS, light, overlay);
                if (drying)
                {
                    for (int i = 0; i < 6; i++)
                    {
                        float dy = 2f + i * 1.6f;
                        float ox = (i % 2 == 0) ? -0.6f : 0.6f;
                        GlassGeometry.sphere(pose, vc, x + ox, y + dy, z, 0.95f, 3, 6,
                                PACKING, 220, light, overlay);
                    }
                }
                else
                {
                    for (float dy : new float[]{2.2f, 4.6f, 7.0f, 9.4f})
                        GlassGeometry.ring(pose, vc, x, y + dy, z, 2.0f, 0.45f, 10, EDGE, 150, light, overlay);
                }
                GlassGeometry.ring(pose, vc, x, y, z, 2.3f, 0.45f, 10, EDGE, A_EDGE, light, overlay);
                GlassGeometry.ring(pose, vc, x, y + 11.8f, z, 2.3f, 0.45f, 10, EDGE, A_EDGE, light, overlay);
                return 12.6f;
            }
            case STIR_ROD ->
            {
                // the rod reaches down into the liquid, the paddle sits near the bottom
                GlassGeometry.frustum(pose, vc, x, y + 0.8f, z, x, y - 8.5f, z, 0.55f, 0.55f, 6,
                        EDGE, 170, light, overlay);
                GlassGeometry.box(pose, vc, x - 2.4f, y - 9.4f, z - 0.5f, x + 2.4f, y - 8.3f, z + 0.5f,
                        EDGE, 170, light, overlay);
                GlassGeometry.ring(pose, vc, x, y + 0.3f, z, 1.1f, 0.5f, 8, GLASS, A_EDGE, light, overlay);
                return 1.2f;
            }
            case STOPPER ->
            {
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 1.6f, z, 2.1f, 1.7f, 10,
                        RUBBER, A_SOLID, light, overlay);
                GlassGeometry.ring(pose, vc, x, y + 1.6f, z, 1.75f, 0.4f, 10, EDGE, A_EDGE, light, overlay);
                return 2.3f;
            }
            case VALVE ->
            {
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 2.2f, z, 1.4f, 1.4f, 8,
                        GLASS, 150, light, overlay);
                GlassGeometry.box(pose, vc, x - 4.2f, y + 0.7f, z - 0.6f, x + 4.2f, y + 1.5f, z + 0.6f,
                        BRASS, A_SOLID, light, overlay);
                GlassGeometry.sphere(pose, vc, x + 4.2f, y + 1.1f, z, 1.3f, 3, 6, BRASS, A_SOLID, light, overlay);
                return 2.6f;
            }
            case Y_TUBE ->
            {
                boolean head = apparatusId.contains("distilling");
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 7.2f, z, 1.7f, 1.7f, 8,
                        GLASS, 130, light, overlay);
                GlassGeometry.frustum(pose, vc, x, y + 4.8f, z, x + 3.6f, y + 1.8f, z, 1.2f, 0.9f, 8,
                        GLASS, 130, light, overlay);
                if (head)
                {
                    // distillation head: a thermometer port rises from the top
                    GlassGeometry.frustum(pose, vc, x, y + 7.2f, z, x, y + 8.8f, z, 1.1f, 1.1f, 8,
                            GLASS, 130, light, overlay);
                    GlassGeometry.sphere(pose, vc, x, y + 8.8f, z, 1.1f, 3, 6, GLASS, A_GLASS, light, overlay);
                    GlassGeometry.ring(pose, vc, x, y + 8.8f, z, 1.4f, 0.4f, 8, EDGE, A_EDGE, light, overlay);
                    GlassGeometry.ring(pose, vc, x, y, z, 2.0f, 0.4f, 8, EDGE, A_EDGE, light, overlay);
                    return 9.4f;
                }
                GlassGeometry.ring(pose, vc, x, y + 7.0f, z, 2.0f, 0.4f, 8, EDGE, A_EDGE, light, overlay);
                GlassGeometry.ring(pose, vc, x, y, z, 2.0f, 0.4f, 8, EDGE, A_EDGE, light, overlay);
                return 7.8f;
            }
            case T_TUBE ->
            {
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 6.0f, z, 1.6f, 1.6f, 8,
                        GLASS, 130, light, overlay);
                GlassGeometry.frustum(pose, vc, x, y + 4.2f, z, x + 4.2f, y + 4.2f, z, 1.3f, 1.0f, 8,
                        GLASS, 130, light, overlay);
                GlassGeometry.ring(pose, vc, x, y + 5.8f, z, 1.9f, 0.4f, 8, EDGE, A_EDGE, light, overlay);
                GlassGeometry.ring(pose, vc, x, y, z, 1.9f, 0.4f, 8, EDGE, A_EDGE, light, overlay);
                return 6.6f;
            }
            case SIPHON ->
            {
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 2.4f, z, 0.8f, 0.8f, 6, EDGE, 170, light, overlay);
                GlassGeometry.frustum(pose, vc, x, y + 2.4f, z, x + 4.4f, y + 2.4f, z, 0.8f, 0.8f, 6,
                        EDGE, 170, light, overlay);
                GlassGeometry.frustum(pose, vc, x + 4.4f, y + 2.4f, z, x + 4.4f, y + 6.4f, z, 0.8f, 0.8f, 6,
                        EDGE, 170, light, overlay);
                GlassGeometry.ring(pose, vc, x, y, z, 1.2f, 0.4f, 8, GLASS, A_EDGE, light, overlay);
                return 6.9f;
            }
            case FUNNEL ->
            {
                boolean wide = apparatusId.contains("buchner") || apparatusId.contains("fritted");
                float rimY = wide ? y + 3.0f : y + 4.2f;
                float rimR = wide ? 4.6f : 4.4f;
                GlassGeometry.frustum(pose, vc, x, rimY, z, x, y + 0.9f, z, rimR, 0.9f, 12,
                        GLASS, 95, light, overlay);
                GlassGeometry.frustum(pose, vc, x, y + 0.9f, z, x, y - 0.4f, z, 0.7f, 0.7f, 8,
                        GLASS, 160, light, overlay);
                GlassGeometry.ring(pose, vc, x, rimY, z, rimR, 0.4f, 12, EDGE, A_EDGE, light, overlay);
                if (wide)
                    GlassGeometry.ring(pose, vc, x, y + 1.8f, z, 3.4f, 0.35f, 12, EDGE, 150, light, overlay);
                return rimY - y + 0.6f;
            }
            case SEP_FUNNEL ->
            {
                boolean cylindrical = apparatusId.contains("cylindrical");
                boolean pear = apparatusId.contains("pear");
                // dropping / pressure-equalising funnels carry the side arm back to the top
                boolean equalising = apparatusId.contains("drop") || apparatusId.contains("pressure_equalizing");
                float topY;
                if (cylindrical)
                {
                    GlassGeometry.frustum(pose, vc, x, y + 1.0f, z, x, y + 4.6f, z, 2.6f, 2.6f, 10,
                            GLASS, A_GLASS, light, overlay);
                    topY = y + 4.6f;
                }
                else if (pear)
                {
                    GlassGeometry.sphere(pose, vc, x, y + 3.4f, z, 3.0f, 5, 10, GLASS, A_GLASS, light, overlay);
                    GlassGeometry.frustum(pose, vc, x, y + 5.0f, z, x, y + 6.4f, z, 1.7f, 0.9f, 8,
                            GLASS, 160, light, overlay);
                    topY = y + 6.4f;
                }
                else
                {
                    GlassGeometry.sphere(pose, vc, x, y + 3.2f, z, 3.1f, 5, 10, GLASS, A_GLASS, light, overlay);
                    topY = y + 5.8f;
                }
                GlassGeometry.frustum(pose, vc, x, y - 0.4f, z, x, y + 1.4f, z, 0.7f, 0.7f, 8,
                        GLASS, 160, light, overlay);
                GlassGeometry.frustum(pose, vc, x, topY, z, x, topY + 1.8f, z, 0.9f, 0.9f, 8,
                        EDGE, 170, light, overlay);
                if (equalising)
                {
                    // pressure-equalising side arm: from just above the stopcock up to the neck
                    GlassGeometry.frustum(pose, vc, x - 2.8f, y + 2.0f, z, x - 2.8f, topY + 0.4f, z, 0.4f, 0.4f, 6,
                            EDGE, 170, light, overlay);
                    GlassGeometry.frustum(pose, vc, x - 2.8f, topY + 0.4f, z, x, topY + 0.4f, z, 0.4f, 0.4f, 6,
                            EDGE, 170, light, overlay);
                }
                GlassGeometry.box(pose, vc, x - 3.0f, y + 1.6f, z - 0.5f, x + 3.0f, y + 2.3f, z + 0.5f,
                        BRASS, A_SOLID, light, overlay);
                GlassGeometry.sphere(pose, vc, x + 3.0f, y + 1.95f, z, 1.1f, 3, 6, BRASS, A_SOLID, light, overlay);
                return topY + 2.1f;
            }
            case CONNECTOR ->
            {
                GlassGeometry.frustum(pose, vc, x, y, z, x, y + 2.0f, z, 1.9f, 1.9f, 10,
                        GLASS, 130, light, overlay);
                GlassGeometry.ring(pose, vc, x, y, z, 2.2f, 0.35f, 10, EDGE, A_EDGE, light, overlay);
                GlassGeometry.ring(pose, vc, x, y + 1.9f, z, 2.2f, 0.35f, 10, EDGE, A_EDGE, light, overlay);
                return 2.4f;
            }
        }
        return 2.4f;
    }

    /** Convenience for the renderer: resolves the shape without throwing. */
    public static AttachmentShape.Kind kindOf(String apparatusId)
    {
        return kindOf(apparatusId, "");
    }

    /**
     * Variant-aware shape lookup (P1.4): an exact legacy {@code variant} wins
     * over the family / apparatus id, so a stack or block entity carrying
     * {@code apparatus_variant} renders with that variant's shape through the
     * same branches above. An empty variant keeps the legacy behaviour.
     */
    public static AttachmentShape.Kind kindOf(String apparatusId, String variant)
    {
        ApparatusType type = ApparatusRegistry.resolve(apparatusId, variant);
        return AttachmentShape.kindFor(type.shape());
    }

    /**
     * Variant-aware geometry: the variant id is also the most specific id for
     * the sub-shape branches above ({@code allihn}, {@code drop}, ...), so it
     * is used as the geometry key when present.
     */
    public static float render(String apparatusId, String variant, AttachmentShape.Kind kind,
                               PoseStack pose, VertexConsumer vc, int light, int overlay, float y)
    {
        String geometryId = variant == null || variant.isEmpty() ? apparatusId : variant;
        return render(geometryId, kind, pose, vc, light, overlay, y);
    }
}
