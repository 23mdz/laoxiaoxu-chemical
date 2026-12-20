package com.chemical.client;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.AttachmentShape;
import com.chemical.apparatus.ApparatusType;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.route.RouteConditions;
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
 * lines that the local verification harness picks up.</p>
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
        // P1.4: the variant layer must render through the same shape branches.
        // For every registered family variant the variant-aware lookup has to
        // find the variant itself (not the family's copied attributes) and,
        // when its shape is modelled, still emit geometry. A stack / block
        // entity only stores the legacy variant id in NBT, so this is the
        // render-side check of the apparatus_variant plumbing.
        int variantChecks = 0;
        for (ApparatusType family : ApparatusRegistry.families())
        {
            for (ApparatusType variant : ApparatusRegistry.variantsOf(family.id()))
            {
                if (!variant.hasFlag("ATTACH")) continue;
                boolean exact = variant.id().equals(
                        ApparatusRegistry.resolve(family.id(), variant.id()).id());
                AttachmentShape.Kind expected = AttachmentShape.kindFor(variant.shape());
                AttachmentShape.Kind actual = AttachmentModels.kindOf(family.id(), variant.id());
                boolean modelled = AttachmentShape.hasModel(variant.shape());
                CountingConsumer sink = new CountingConsumer();
                float height = 0f;
                if (modelled)
                {
                    try
                    {
                        height = AttachmentModels.render(family.id(), variant.id(), actual,
                                new PoseStack(), sink, 0xF000F0, 0, 9f);
                    }
                    catch (RuntimeException e)
                    {
                        failures++;
                        ChemicalMod.LOGGER.error("[CLIENT-FAIL] family variant {} / {} threw while building geometry",
                                family.id(), variant.id(), e);
                        continue;
                    }
                }
                vertices += sink.vertices;
                variantChecks++;
                boolean ok = exact && actual == expected
                        && (!modelled || (height > 0.5f && sink.vertices >= 8 && !sink.invalid));
                if (ok)
                    ChemicalMod.LOGGER.info("[CLIENT-PASS] family variant {} / {} - shape {} -> {}, {} vertices",
                            family.id(), variant.id(), variant.shape(), actual, sink.vertices);
                else
                {
                    failures++;
                    ChemicalMod.LOGGER.error("[CLIENT-FAIL] family variant {} / {} - shape {} resolved {}, "
                                    + "exact={}, {} vertices, height {}, valid={}",
                            family.id(), variant.id(), variant.shape(), actual, exact,
                            sink.vertices, height, !sink.invalid);
                }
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
            // P3.8-2: the third chapter (distillation / PID / diagnostics) adds
            // the chapter button and the advanced toggle; P1.10 adds the
            // apparatus family appendix; V1-V6 adds the reference chapter;
        // P7-ANIM adds the Ponder entry: 5 chapters, 18 pages, 12 controls.
        // V9-a.1 adds two multiblock pages (5.4/5.5): 5 chapters, 20 pages, 12 controls.
        boolean ok = guideControls == 12 && guidePages == 20 && guide.chapterCount() == 5;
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
        // P7-ANIM: the 2D Ponder animation screen must build its chapter tabs and
        // footer without a running level; the three chapters / 17 steps are pure
        // data in PonderScript.
        int ponderControls = 0;
        int ponderChapters = 0;
        int ponderSteps = 0;
        try
        {
            PonderScreen ponder = new PonderScreen();
            ponderControls = ponder.buildControlsForTest();
            ponderChapters = PonderScript.chapterCount();
            ponderSteps = ponder.totalStepsForTest();
            boolean ok = ponderControls == 8 && ponderChapters == 3 && ponderSteps == 17;
            if (ok)
                ChemicalMod.LOGGER.info("[CLIENT-PASS] ponder screen built - {} control(s), "
                                + "{} chapter(s), {} step(s)",
                        ponderControls, ponderChapters, ponderSteps);
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] ponder screen - {} control(s), "
                                + "{} chapter(s), {} step(s)",
                        ponderControls, ponderChapters, ponderSteps);
            }
        }
        catch (RuntimeException e)
        {
            failures++;
            ChemicalMod.LOGGER.error("[CLIENT-FAIL] ponder screen threw while building controls", e);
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
        // P3.6-7: an unbounded condition window (Double.MAX_VALUE sentinel) must
        // render with the localized "no limit" marker and never leak the
        // 1.79e308 sentinel into the GUI.
        int conditionPass = 0;
        try
        {
            RouteConditions unbounded = new RouteConditions(
                    20.0, Double.MAX_VALUE, 0.0, 14.0, 0.0, Double.MAX_VALUE,
                    java.util.List.of(), java.util.List.of(), 0.0,
                    java.util.List.of(), java.util.List.of(),
                    Reaction.ChannelConditions.Phase.ANY, java.util.List.of("REACTOR"));
            RouteConditions pressureOnly = new RouteConditions(
                    Reaction.ChannelConditions.MIN_TEMPERATURE_C,
                    Reaction.ChannelConditions.MAX_TEMPERATURE_C,
                    0.0, 14.0, 50.0, Double.MAX_VALUE,
                    java.util.List.of(), java.util.List.of(), 0.0,
                    java.util.List.of(), java.util.List.of(),
                    Reaction.ChannelConditions.Phase.ANY, java.util.List.of());
            String en = RouteScreen.conditionText(unbounded, "—");
            String zh = RouteScreen.conditionText(unbounded, "无上限");
            String pressure = RouteScreen.conditionText(pressureOnly, "—");
            boolean ok = en.contains("20..— C") && zh.contains("20..无上限 C")
                    && pressure.contains("50..— kPa")
                    && !en.contains("E308") && !zh.contains("E308")
                    && !en.contains("17976931348623157");
            if (ok)
            {
                conditionPass = 1;
                ChemicalMod.LOGGER.info("[CLIENT-PASS] route condition formatting - '{}' / '{}' / '{}'",
                        en, zh, pressure);
            }
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] route condition formatting - '{}' / '{}' / '{}'",
                        en, zh, pressure);
            }
        }
        catch (RuntimeException e)
        {
            failures++;
            ChemicalMod.LOGGER.error("[CLIENT-FAIL] route condition formatting threw", e);
        }
        // P3.8-2: the stream table screen, the snapshot cache and the world
        // overlay must build/render their row model from a server snapshot on a
        // client without a world. Budget checks: the overlay rows are capped and
        // the compact snapshot goes stale after 5 s.
        int streamControls = 0;
        int streamRows = 0;
        int overlayRows = 0;
        int cachePass = 0;
        try
        {
            com.chemical.network.BalanceSnapshot snapshot = syntheticSnapshot();
            StreamTableScreen table = new StreamTableScreen(net.minecraft.core.BlockPos.ZERO);
            streamControls = table.buildControlsForTest();
            int basicRows = 0;
            int advancedRows = 0;
            for (StreamTableScreen.Tab tab : StreamTableScreen.Tab.values())
            {
                table.setTabForTest(tab);
                table.setAdvancedForTest(false);
                basicRows += table.lineCountForTest(snapshot);
                table.setAdvancedForTest(true);
                advancedRows += table.lineCountForTest(snapshot);
            }
            streamRows = advancedRows;
            overlayRows = TopologyOverlay.rows(snapshot).size();
            StreamClientCache.accept(snapshot, false, 100L);
            StreamClientCache.accept(snapshot, true, 100L);
            boolean guiCached = StreamClientCache.gui() == snapshot && StreamClientCache.guiIsFor(snapshot.anchor());
            boolean overlayCached = StreamClientCache.overlay() == snapshot;
            boolean fresh = !StreamClientCache.stale(StreamClientCache.overlayReceivedTick(), 120L);
            boolean stale = StreamClientCache.stale(StreamClientCache.overlayReceivedTick(), 300L);
            cachePass = guiCached && overlayCached && fresh && stale ? 1 : 0;
            boolean ok = streamControls == StreamTableScreen.expectedControls()
                    && basicRows > 0 && advancedRows > basicRows
                    && overlayRows > 1 && overlayRows <= TopologyOverlay.MAX_RENDER_ROWS
                    && cachePass == 1;
            if (ok)
                ChemicalMod.LOGGER.info("[CLIENT-PASS] stream table / overlay - {} control(s), "
                                + "{} tab line(s) ({} advanced), {} overlay row(s), cache {}",
                        streamControls, basicRows, streamRows, overlayRows, cachePass);
            else
            {
                failures++;
                ChemicalMod.LOGGER.error("[CLIENT-FAIL] stream table / overlay - {} control(s), "
                                + "{} tab line(s) ({} advanced), {} overlay row(s), cache {}",
                        streamControls, basicRows, streamRows, overlayRows, cachePass);
            }
        }
        catch (RuntimeException e)
        {
            failures++;
            ChemicalMod.LOGGER.error("[CLIENT-FAIL] stream table / overlay threw while building", e);
        }
        ChemicalMod.LOGGER.info("[CLIENT-RENDER] {} attachable apparatus, {} model families, {} vertices, {} failure(s), {} variant check(s), {} redstone control(s), {} guide control(s), {} ponder control(s), {} ponder chapter(s), {} ponder step(s), {} route control(s), {} route target(s), {} condition check(s), {} stream control(s), {} stream line(s), {} overlay row(s), {} cache check(s)",
                attachable, representatives.size(), vertices, failures, variantChecks, redstoneControls, guideControls,
                ponderControls, ponderChapters, ponderSteps,
                routeControls, routeTargets, conditionPass, streamControls, streamRows, overlayRows,
                cachePass);
    }

    /**
     * Snapshot with two devices, one solved stream, one unsolved edge and one
     * diagnostic: enough to exercise every tab and the overlay row budget.
     */
    private static com.chemical.network.BalanceSnapshot syntheticSnapshot()
    {
        java.util.List<com.chemical.network.BalanceSnapshot.DeviceRow> devices = java.util.List.of(
                new com.chemical.network.BalanceSnapshot.DeviceRow(
                        "cstr:0", "cstr", 1, 64, 2, "running", 340.0, 101_325.0,
                        3.0, 120.0, "ethanol", 0,
                        0.1, 0.09, 500.0, 450.0, 1.0e-4, 0.5, 500.0,
                        java.util.List.of(
                                new com.chemical.network.BalanceSnapshot.MetricRow(
                                        "temperature_k", "340.00"),
                                new com.chemical.network.BalanceSnapshot.MetricRow(
                                        "duty_w", "500.00"))),
                new com.chemical.network.BalanceSnapshot.DeviceRow(
                        "heater:0", "heater", 2, 64, 2, "running", 380.0, 101_325.0,
                        1.0, 40.0, "water", 0,
                        0.09, 0.08, 450.0, 400.0, Double.NaN, Double.NaN, -200.0,
                        java.util.List.of()));
        java.util.List<com.chemical.network.BalanceSnapshot.StreamRow> streams = java.util.List.of(
                new com.chemical.network.BalanceSnapshot.StreamRow(
                        "e1", "cstr:0", "out", "heater:0", "in", true,
                        0.02, 0.9, 340.0, 101_325.0, "LIQUID",
                        java.util.List.of(new com.chemical.network.BalanceSnapshot.ComponentRow(
                                "ethanol", 0.01, 0.46)), 1),
                new com.chemical.network.BalanceSnapshot.StreamRow(
                        "e2", "heater:0", "out", "cstr:0", "in", false,
                        0.0, 0.0, Double.NaN, Double.NaN, "",
                        java.util.List.of(), 0));
        return com.chemical.network.BalanceSnapshot.of(net.minecraft.core.BlockPos.ZERO,
                "CONVERGED", "COMMIT", false, true, 12, 6.0, true, 100L, devices, streams,
                java.util.List.of(new com.chemical.network.BalanceSnapshot.DiagnosticRow(
                        "SIM_LAG_CLAMPED", "step clamped", "cstr:0")), 0, 0);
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
