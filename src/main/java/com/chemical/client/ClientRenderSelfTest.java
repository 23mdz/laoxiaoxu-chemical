package com.chemical.client;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.AttachmentShape;
import com.chemical.apparatus.ApparatusType;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-side render smoke test (only when {@code CHEMICAL_SELFTEST=1} is set).
 *
 * <p>The dedicated server cannot load {@link VertexConsumer}, so the geometry
 * emission check has to run in the client. It emits every attachment model
 * into a counting sink and reports {@code [CLIENT-PASS]} / {@code [CLIENT-FAIL]}
 * lines that {@code tools/verify.ps1} picks up.</p>
 */
public final class ClientRenderSelfTest
{
    private ClientRenderSelfTest()
    {
    }

    public static void run()
    {
        Map<String, String> representatives = new LinkedHashMap<>();
        int attachable = 0;
        for (ApparatusType type : ApparatusRegistry.all())
        {
            if (!type.hasFlag("ATTACH")) continue;
            attachable++;
            if (AttachmentShape.hasModel(type.shape()))
                representatives.putIfAbsent(type.shape(), type.id());
        }

        int failures = 0;
        int vertices = 0;
        for (Map.Entry<String, String> entry : representatives.entrySet())
        {
            String apparatusId = entry.getValue();
            AttachmentShape.Kind kind = AttachmentShape.kindFor(entry.getKey());
            CountingConsumer sink = new CountingConsumer();
            float height;
            try
            {
                height = AttachmentModels.render(apparatusId, kind, new PoseStack(), sink, 0xF000F0, 0, 9f);
            }
            catch (RuntimeException e)
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] {} ({}) threw while building geometry",
                        apparatusId, entry.getKey(), e);
                continue;
            }
            vertices += sink.vertices;
            boolean ok = height > 0.5f && sink.vertices >= 8 && !sink.invalid;
            if (ok)
                ChemicalMod.LOGGER.info("[CLIENT-PASS] attachment model {} ({}) - {} vertices, height {} px",
                        apparatusId, entry.getKey(), sink.vertices, String.format("%.1f", height));
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] attachment model {} ({}) - {} vertices, height {}, valid={}",
                        apparatusId, entry.getKey(), sink.vertices, height, !sink.invalid);
            }
        }
        // differentiate variant geometry: same shape, different apparatus id
        String[] variants = {"pressure_equalizing_funnel", "drop_funnel",
                "cylindrical_sep_funnel", "pear_sep_funnel", "distilling_head"};
        for (String variantId : variants)
        {
            AttachmentShape.Kind kind = AttachmentModels.kindOf(variantId);
            CountingConsumer sink = new CountingConsumer();
            float height;
            try
            {
                height = AttachmentModels.render(variantId, kind, new PoseStack(), sink, 0xF000F0, 0, 9f);
            }
            catch (RuntimeException e)
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] variant {} threw while building geometry", variantId, e);
                continue;
            }
            vertices += sink.vertices;
            boolean ok = height > 0.5f && sink.vertices >= 8 && !sink.invalid;
            if (ok)
                ChemicalMod.LOGGER.info("[CLIENT-PASS] attachment variant {} - {} vertices, height {} px",
                        variantId, sink.vertices, String.format("%.1f", height));
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] attachment variant {} - {} vertices, height {}, valid={}",
                        variantId, sink.vertices, height, !sink.invalid);
            }
        }
        // P2-E: the three redesigned dashboards must build their redstone
        // controls on a client without a running level. Constructing the
        // screens is enough: init() is not called, the test hooks install the
        // widgets from their default state exactly like init() would.
        int redstoneControls = 0;
        try
        {
            net.minecraft.world.entity.player.Inventory inventory =
                    new net.minecraft.world.entity.player.Inventory((net.minecraft.world.entity.player.Player) null);
            MachineSettingsScreen machine = new MachineSettingsScreen(
                    new com.chemical.menu.MachineSettingsMenu(0, inventory,
                            net.minecraft.core.BlockPos.ZERO),
                    inventory, net.minecraft.network.chat.Component.literal("machine"));
            int machineControls = machine.buildRedstoneControlsForTest();
            StatusScreen status = new StatusScreen(
                    new com.chemical.menu.StatusMenu(1, inventory, net.minecraft.core.BlockPos.ZERO),
                    inventory, net.minecraft.network.chat.Component.literal("status"));
            int statusControls = status.buildRedstoneControlsForTest();
            ReactorScreen reactor = new ReactorScreen(
                    new com.chemical.menu.ReactorMenu(2, inventory, net.minecraft.core.BlockPos.ZERO),
                    inventory, net.minecraft.network.chat.Component.literal("reactor"));
            int reactorControls = reactor.buildRedstoneControlsForTest();
            redstoneControls = machineControls + statusControls + reactorControls;
            boolean ok = machineControls == 1 && statusControls == 1 && reactorControls == 8;
            if (ok)
                ChemicalMod.LOGGER.info("[CLIENT-PASS] redstone screens built - {} machine / {} status / {} reactor control(s)",
                        machineControls, statusControls, reactorControls);
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] redstone controls - {} machine / {} status / {} reactor",
                        machineControls, statusControls, reactorControls);
            }
        }
        catch (RuntimeException e)
        {
            failures++;
            ChemicalMod.LOGGER.error("[CLIENT-FAIL] redstone screens threw while building", e);
        }
        // P2-F: the Ponder-style guide screen must build its controls on a
        // client without a running level (no init(), no font needed).
        int guideControls = 0;
        int guidePages = 0;
        try
        {
            GuideScreen guide = new GuideScreen();
            guideControls = guide.buildControlsForTest();
            guidePages = guide.totalPages();
            boolean ok = guideControls == 7 && guidePages == 7 && guide.chapterCount() == 2;
            if (ok)
                ChemicalMod.LOGGER.info("[CLIENT-PASS] guide screen built - {} control(s), {} chapter(s), {} page(s)",
                        guideControls, guide.chapterCount(), guidePages);
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] guide screen - {} control(s), {} chapter(s), {} page(s)",
                        guideControls, guide.chapterCount(), guidePages);
            }
        }
        catch (RuntimeException e)
        {
            failures++;
            ChemicalMod.LOGGER.error("[CLIENT-FAIL] guide screen threw while building controls", e);
        }
        // P3.6-4: the route browser must build its controls and compute real
        // routes from the loaded reaction network on a client.
        int routeControls = 0;
        int routeTargets = 0;
        int routeSteps = 0;
        try
        {
            RouteScreen routes = new RouteScreen();
            routeControls = routes.buildControlsForTest();
            routeTargets = routes.prepareForTest();
            routeSteps = routes.stepCountForTest();
            boolean ok = routeControls == 6 && routeTargets > 0 && routeSteps > 0;
            if (ok)
                ChemicalMod.LOGGER.info("[CLIENT-PASS] route screen built - {} control(s), {} target(s), "
                        + "{} step(s) in the first route", routeControls, routeTargets, routeSteps);
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] route screen - {} control(s), {} target(s), "
                                + "{} step(s) in the first route",
                        routeControls, routeTargets, routeSteps);
            }
        }
        catch (RuntimeException e)
        {
            failures++;
            ChemicalMod.LOGGER.error("[CLIENT-FAIL] route screen threw while building controls/routes", e);
        }
        ChemicalMod.LOGGER.info("[CLIENT-RENDER] {} attachable apparatus, {} model families, {} vertices, {} failure(s), {} redstone control(s), {} guide control(s), {} route control(s), {} route target(s)",
                attachable, representatives.size(), vertices, failures, redstoneControls, guideControls,
                routeControls, routeTargets);
    }

    /** Vertex sink that counts and validates emitted coordinates. */
    private static final class CountingConsumer implements VertexConsumer
    {
        int vertices;
        boolean invalid;

        private void point(float x, float y, float z)
        {
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) invalid = true;
            vertices++;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z)
        {
            point((float) x, (float) y, (float) z);
            return this;
        }

        @Override
        public VertexConsumer vertex(Matrix4f matrix, float x, float y, float z)
        {
            point(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a)
        {
            return this;
        }

        @Override
        public VertexConsumer color(float r, float g, float b, float a)
        {
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v)
        {
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v)
        {
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v)
        {
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z)
        {
            return this;
        }

        @Override
        public void endVertex()
        {
        }

        @Override
        public void defaultColor(int r, int g, int b, int a)
        {
        }

        @Override
        public void unsetDefaultColor()
        {
        }
    }
}
