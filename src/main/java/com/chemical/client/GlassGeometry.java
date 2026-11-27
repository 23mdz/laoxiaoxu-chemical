package com.chemical.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;

/**
 * Small immediate-mode geometry toolkit for glassware, in pixels (a block is
 * 16 x 16 x 16). Everything is emitted into the vertex consumer of a
 * translucent render type, so colours are per-vertex and no textures are
 * needed beyond the plain white fill texture.
 *
 * <p>Keeping the primitives here lets {@link AttachmentModels} and
 * {@link VesselBlockEntityRenderer} describe equipment in a few lines instead
 * of hand-writing quads.</p>
 */
public final class GlassGeometry
{
    private GlassGeometry()
    {
    }

    /** Axis aligned box from (x0,y0,z0) to (x1,y1,z1) in pixels. */
    public static void box(PoseStack pose, VertexConsumer vc,
                           float x0, float y0, float z0, float x1, float y1, float z1,
                           int rgb, int alpha, int light, int overlay)
    {
        quad(pose, vc, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, rgb, alpha, light, overlay);
        quad(pose, vc, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, rgb, alpha, light, overlay);
        quad(pose, vc, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, rgb, alpha, light, overlay);
        quad(pose, vc, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, rgb, alpha, light, overlay);
        quad(pose, vc, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, rgb, alpha, light, overlay);
        quad(pose, vc, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, rgb, alpha, light, overlay);
    }

    /**
     * Tapered tube (frustum) from point A to point B with radii r0 (at A) and
     * r1 (at B). Used for every piece of glassware: straight tubes, cones,
     * diagonal condenser arms, columns, ...
     */
    public static void frustum(PoseStack pose, VertexConsumer vc,
                               float x0, float y0, float z0, float x1, float y1, float z1,
                               float r0, float r1, int sides,
                               int rgb, int alpha, int light, int overlay)
    {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float dz = z1 - z0;
        float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 1e-4f) return;

        // build a perpendicular basis for the ring
        float ax;
        float ay;
        float az;
        if (Math.abs(dy) > 0.9f * length)
        {
            ax = 1;
            ay = 0;
            az = 0;
        }
        else
        {
            // cross(dir, up) normalised
            ax = dz;
            ay = 0;
            az = -dx;
            float len = (float) Math.sqrt(ax * ax + az * az);
            ax /= len;
            az /= len;
        }
        float bx = dy * az - dz * ay;
        float by = dz * ax - dx * az;
        float bz = dx * ay - dy * ax;
        float blen = (float) Math.sqrt(bx * bx + by * by + bz * bz);
        bx /= blen;
        by /= blen;
        bz /= blen;

        for (int i = 0; i < sides; i++)
        {
            float a0 = (float) (Math.PI * 2 * i / sides);
            float a1 = (float) (Math.PI * 2 * (i + 1) / sides);
            float c0 = (float) Math.cos(a0);
            float s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1);
            float s1 = (float) Math.sin(a1);

            ringQuad(pose, vc,
                    x0 + (ax * c0 + bx * s0) * r0, y0 + (ay * c0 + by * s0) * r0, z0 + (az * c0 + bz * s0) * r0,
                    x0 + (ax * c1 + bx * s1) * r0, y0 + (ay * c1 + by * s1) * r0, z0 + (az * c1 + bz * s1) * r0,
                    x1 + (ax * c1 + bx * s1) * r1, y1 + (ay * c1 + by * s1) * r1, z1 + (az * c1 + bz * s1) * r1,
                    x1 + (ax * c0 + bx * s0) * r1, y1 + (ay * c0 + by * s0) * r1, z1 + (az * c0 + bz * s0) * r1,
                    rgb, alpha, light, overlay);
        }
    }

    /** Sphere (bulbs, flask bodies, stopcock knobs). */
    public static void sphere(PoseStack pose, VertexConsumer vc,
                              float cx, float cy, float cz, float r, int rings, int sides,
                              int rgb, int alpha, int light, int overlay)
    {
        for (int i = 0; i < rings; i++)
        {
            float t0 = (float) (Math.PI * i / rings);
            float t1 = (float) (Math.PI * (i + 1) / rings);
            float y0 = (float) Math.cos(t0) * r;
            float y1 = (float) Math.cos(t1) * r;
            float r0 = (float) Math.sin(t0) * r;
            float r1 = (float) Math.sin(t1) * r;
            for (int j = 0; j < sides; j++)
            {
                float a0 = (float) (Math.PI * 2 * j / sides);
                float a1 = (float) (Math.PI * 2 * (j + 1) / sides);
                float c0 = (float) Math.cos(a0);
                float s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1);
                float s1 = (float) Math.sin(a1);
                ringQuad(pose, vc,
                        cx + c0 * r0, cy + y0, cz + s0 * r0,
                        cx + c1 * r0, cy + y0, cz + s1 * r0,
                        cx + c1 * r1, cy + y1, cz + s1 * r1,
                        cx + c0 * r1, cy + y1, cz + s0 * r1,
                        rgb, alpha, light, overlay);
            }
        }
    }

    /** Thin horizontal ring / torus band (joints, clamps, column packing). */
    public static void ring(PoseStack pose, VertexConsumer vc,
                            float cx, float cy, float cz, float radius, float thickness, int sides,
                            int rgb, int alpha, int light, int overlay)
    {
        frustum(pose, vc, cx, cy, cz, cx, cy + thickness, cz, radius, radius, sides,
                rgb, alpha, light, overlay);
    }

    /** Cog wheel in the XZ plane (used by the animated pump). */
    public static void gear(PoseStack pose, VertexConsumer vc,
                            float cx, float cy, float cz, float radius, float thickness, int teeth,
                            int rgb, int alpha, int light, int overlay)
    {
        frustum(pose, vc, cx, cy, cz, cx, cy + thickness, cz, radius * 0.62f, radius * 0.62f, 10,
                rgb, alpha, light, overlay);
        for (int i = 0; i < teeth; i++)
        {
            float angle = (float) (Math.PI * 2 * i / teeth);
            float tx = cx + (float) Math.cos(angle) * radius * 0.78f;
            float tz = cz + (float) Math.sin(angle) * radius * 0.78f;
            float half = radius * 0.22f;
            box(pose, vc, tx - half, cy, tz - half, tx + half, cy + thickness, tz + half,
                    rgb, alpha, light, overlay);
        }
    }

    private static void ringQuad(PoseStack pose, VertexConsumer vc,
                                 float ax, float ay, float az,
                                 float bx, float by, float bz,
                                 float cx, float cy, float cz,
                                 float dx, float dy, float dz,
                                 int rgb, int alpha, int light, int overlay)
    {
        Matrix4f m = pose.last().pose();
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        // two triangles, wound consistently; entity render types do not cull
        vertex(vc, m, ax, ay, az, r, g, b, alpha, light, overlay);
        vertex(vc, m, bx, by, bz, r, g, b, alpha, light, overlay);
        vertex(vc, m, cx, cy, cz, r, g, b, alpha, light, overlay);
        vertex(vc, m, dx, dy, dz, r, g, b, alpha, light, overlay);
    }

    private static void quad(PoseStack pose, VertexConsumer vc,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             int rgb, int alpha, int light, int overlay)
    {
        Matrix4f m = pose.last().pose();
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        vertex(vc, m, ax, ay, az, r, g, b, alpha, light, overlay);
        vertex(vc, m, bx, by, bz, r, g, b, alpha, light, overlay);
        vertex(vc, m, cx, cy, cz, r, g, b, alpha, light, overlay);
        vertex(vc, m, dx, dy, dz, r, g, b, alpha, light, overlay);
    }

    private static void vertex(VertexConsumer vc, Matrix4f m,
                               float x, float y, float z,
                               int r, int g, int b, int alpha, int light, int overlay)
    {
        vc.vertex(m, x / 16f, y / 16f, z / 16f)
                .color(r, g, b, alpha)
                .uv(0, 0)
                .overlayCoords(overlay)
                .uv2(light)
                .normal(0, 1, 0)
                .endVertex();
    }
}
