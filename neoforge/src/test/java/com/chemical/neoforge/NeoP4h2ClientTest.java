package com.chemical.neoforge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4h2 client tests: the unified read-only device screen (pump, heating
 * mantle, process heater), its data-slot contract, the localized GUI and
 * tooltip keys, the storage tank liquid-level BER registration and the
 * client sync path. No Minecraft classes are loaded in the test runtime, so
 * client wiring is checked as source text and pure-Java contracts.
 */
class NeoP4h2ClientTest
{
    private static final Path SOURCE = Path.of("src/main/java/com/chemical/neoforge");
    private static final Path ASSETS = Path.of("src/main/resources/assets/chemical");
    private static final Path DATA = Path.of("src/main/resources/data/chemical");

    private static String source(String name)
    {
        Path file = SOURCE.resolve(name);
        try
        {
            return Files.readString(file, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + file.toAbsolutePath(), e);
        }
    }

    private static JsonObject json(Path file)
    {
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + file.toAbsolutePath(), e);
        }
    }

    private static int placeholders(String text)
    {
        int count = 0;
        for (int i = 0; i + 1 < text.length(); i++)
        {
            if (text.charAt(i) == '%' && text.charAt(i + 1) == 's') count++;
        }
        return count;
    }

    private static int[] deviceSlots(boolean active, int ticks, double moved, double duty,
                                     double temperatureK, double targetK, int tanks,
                                     int reactors, int flowCode)
    {
        return new int[]{
                active ? 1 : 0,
                NeoClientGui.ticks(ticks),
                NeoClientGui.milli(moved),
                NeoClientGui.watts(duty),
                NeoClientGui.centi(temperatureK),
                NeoClientGui.centi(targetK),
                tanks,
                reactors,
                flowCode};
    }

    @Test
    void deviceDataSlotsRoundTripThroughTheUnifiedDecoder()
    {
        int[] pumpSlots = deviceSlots(true, 4321, 12.345, 2000.0, 0.0, 0.0, 2, 1,
                NeoClientGui.FLOW_RUNNING);
        NeoClientGui.DeviceValues pump = NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.PUMP, pumpSlots);
        assertTrue(pump.active());
        assertEquals(4321, pump.ticks());
        assertEquals(12.345, pump.movedMoles(), 1e-9);
        assertEquals(2000.0, pump.dutyW(), 1e-9);
        assertEquals(2, pump.adjacentTanks());
        assertEquals(1, pump.adjacentReactors());
        assertEquals(NeoClientGui.FLOW_RUNNING, pump.flowCode());

        int[] heaterSlots = deviceSlots(true, 77, 0.0, 5000.0, 401.25, 573.15, 0, 2,
                NeoClientGui.FLOW_UNKNOWN);
        NeoClientGui.DeviceValues heater = NeoClientGui.decodeDevice(
                NeoClientGui.DeviceKind.PROCESS_HEATER, heaterSlots);
        assertEquals(401.25, heater.temperatureK(), 1e-9);
        assertEquals(573.15, heater.targetK(), 1e-9);
        assertEquals(5000.0, heater.dutyW(), 1e-9);

        int[] mantleSlots = deviceSlots(true, 7, 0.0, 0.0, 0.0, 400.0, 0, 2,
                NeoClientGui.FLOW_UNKNOWN);
        NeoClientGui.DeviceValues mantle = NeoClientGui.decodeDevice(
                NeoClientGui.DeviceKind.HEATING_MANTLE, mantleSlots);
        assertEquals(400.0, mantle.targetK(), 1e-9);
        assertEquals(2, mantle.adjacentReactors());
        assertFalse(mantle.flowCode() == NeoClientGui.FLOW_RUNNING);
    }

    @Test
    void deviceDataSlotsRejectNullKindAndShortArrays()
    {
        int[] full = new int[NeoClientGui.DEVICE_DATA_COUNT];
        assertThrows(IllegalArgumentException.class,
                () -> NeoClientGui.decodeDevice(null, full));
        assertThrows(IllegalArgumentException.class,
                () -> NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.PUMP, null));
        assertThrows(IllegalArgumentException.class,
                () -> NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.PUMP, new int[8]));
        assertThrows(IllegalArgumentException.class,
                () -> NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.PROCESS_HEATER, new int[0]));
        NeoClientGui.DeviceValues zeros = NeoClientGui.decodeDevice(
                NeoClientGui.DeviceKind.HEATING_MANTLE, full);
        assertFalse(zeros.active());
        assertEquals(0, zeros.ticks());
        assertEquals(0.0, zeros.targetK(), 0.0);
    }

    @Test
    void deviceEncodingClampsInvalidWattsAndDerivesFlowCodes()
    {
        assertEquals(0, NeoClientGui.watts(Double.NaN));
        assertEquals(0, NeoClientGui.watts(-1.0));
        assertEquals(0, NeoClientGui.watts(Double.POSITIVE_INFINITY));
        assertEquals(Integer.MAX_VALUE, NeoClientGui.watts(1.0e12));
        assertEquals(2000, NeoClientGui.watts(2000.0));
        assertEquals(2000.0, NeoClientGui.watts(2000), 0.0);

        assertEquals(NeoClientGui.FLOW_IDLE, NeoClientGui.flowCode("flow=idle"));
        assertEquals(NeoClientGui.FLOW_RUNNING,
                NeoClientGui.flowCode("flow=converged movedTick=0.2500mol heater=2000.0W"));
        assertEquals(NeoClientGui.FLOW_ERROR, NeoClientGui.flowCode("flow=error(RuntimeException)"));
        assertEquals(NeoClientGui.FLOW_INIT_FAILED,
                NeoClientGui.flowCode("flow=init-failed(IllegalStateException)"));
        assertEquals(NeoClientGui.FLOW_UNKNOWN, NeoClientGui.flowCode("not a flow line"));
        assertEquals(NeoClientGui.FLOW_UNKNOWN, NeoClientGui.flowCode(null));
    }

    @Test
    void pumpLabelsExposeStatusFlowEnergyNetworkAndExplicitNvRows()
    {
        NeoClientGui.DeviceValues values = NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.PUMP,
                deviceSlots(true, 40, 1.25, 2000.0, 0.0, 0.0, 1, 2, NeoClientGui.FLOW_RUNNING));
        List<NeoClientGui.Label> labels = NeoClientGui.deviceLabels(NeoClientGui.DeviceKind.PUMP, values);
        assertEquals(8, labels.size());
        assertEquals(List.of(
                        "gui.chemical.device.status.on",
                        "gui.chemical.device.flow.running",
                        "gui.chemical.device.moved",
                        "gui.chemical.device.duty",
                        "gui.chemical.device.network",
                        "gui.chemical.device.ticks",
                        "gui.chemical.device.temperature.nv",
                        "gui.chemical.device.fluid.nv"),
                labels.stream().map(NeoClientGui.Label::key).toList());
        assertEquals(List.of("1.250"), labels.get(2).args());
        assertEquals(List.of("2000.0"), labels.get(3).args());
        assertEquals(List.of("1", "2"), labels.get(4).args());
        assertEquals(List.of("40"), labels.get(5).args());
        assertTrue(labels.get(6).args().isEmpty());
        assertTrue(labels.get(7).args().isEmpty());

        NeoClientGui.DeviceValues idle = NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.PUMP,
                deviceSlots(false, 0, 0.0, 0.0, 0.0, 0.0, 0, 0, NeoClientGui.FLOW_IDLE));
        List<NeoClientGui.Label> idleLabels = NeoClientGui.deviceLabels(NeoClientGui.DeviceKind.PUMP, idle);
        assertEquals("gui.chemical.device.status.off", idleLabels.get(0).key());
        assertEquals("gui.chemical.device.flow.idle", idleLabels.get(1).key());
    }

    @Test
    void mantleLabelsExposeTargetHeatedCountAndDeclareEnergyFluidNv()
    {
        NeoClientGui.DeviceValues values = NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.HEATING_MANTLE,
                deviceSlots(true, 7, 0.0, 0.0, 0.0, 400.0, 0, 2, NeoClientGui.FLOW_UNKNOWN));
        List<NeoClientGui.Label> labels = NeoClientGui.deviceLabels(
                NeoClientGui.DeviceKind.HEATING_MANTLE, values);
        assertEquals(6, labels.size());
        assertEquals(List.of(
                        "gui.chemical.device.status.on",
                        "gui.chemical.device.target",
                        "gui.chemical.device.heated",
                        "gui.chemical.device.ticks",
                        "gui.chemical.device.energy.nv",
                        "gui.chemical.device.fluid.nv"),
                labels.stream().map(NeoClientGui.Label::key).toList());
        assertEquals(List.of("400.0"), labels.get(1).args());
        assertEquals(List.of("2"), labels.get(2).args());
        assertEquals(List.of("7"), labels.get(3).args());
        assertTrue(labels.get(4).args().isEmpty());
        assertTrue(labels.get(5).args().isEmpty());
    }

    @Test
    void heaterLabelsExposeTemperatureDutyNetworkAndDeclareFluidNv()
    {
        NeoClientGui.DeviceValues values = NeoClientGui.decodeDevice(NeoClientGui.DeviceKind.PROCESS_HEATER,
                deviceSlots(true, 9, 0.0, 5000.0, 401.24, 573.15, 0, 2, NeoClientGui.FLOW_UNKNOWN));
        List<NeoClientGui.Label> labels = NeoClientGui.deviceLabels(
                NeoClientGui.DeviceKind.PROCESS_HEATER, values);
        assertEquals(7, labels.size());
        assertEquals(List.of(
                        "gui.chemical.device.status.on",
                        "gui.chemical.device.temperature",
                        "gui.chemical.device.target",
                        "gui.chemical.device.duty",
                        "gui.chemical.device.network",
                        "gui.chemical.device.ticks",
                        "gui.chemical.device.fluid.nv"),
                labels.stream().map(NeoClientGui.Label::key).toList());
        assertEquals(List.of("401.2"), labels.get(1).args());
        assertEquals(List.of("573.2"), labels.get(2).args());
        assertEquals(List.of("5000.0"), labels.get(3).args());
        assertEquals(List.of("0", "2"), labels.get(4).args());
        assertTrue(labels.get(6).args().isEmpty());

        NeoClientGui.DeviceValues cold = NeoClientGui.decodeDevice(
                NeoClientGui.DeviceKind.PROCESS_HEATER,
                deviceSlots(false, 0, 0.0, 0.0, 298.15, 573.15, 0, 0, NeoClientGui.FLOW_UNKNOWN));
        List<NeoClientGui.Label> coldLabels = NeoClientGui.deviceLabels(
                NeoClientGui.DeviceKind.PROCESS_HEATER, cold);
        assertEquals("gui.chemical.device.status.off", coldLabels.get(0).key());
        assertEquals(List.of("0.0"), coldLabels.get(3).args());
    }

    @Test
    void devicePanelLayoutFitsEveryLabelRow()
    {
        for (NeoClientGui.DeviceKind kind : NeoClientGui.DeviceKind.values())
        {
            int rows = NeoClientGui.deviceLabels(kind, NeoClientGui.decodeDevice(kind,
                    new int[NeoClientGui.DEVICE_DATA_COUNT])).size();
            assertTrue(rows <= NeoClientGui.DEVICE_MAX_LABELS, kind + " rows " + rows);
            assertTrue(NeoClientGui.labelsFit(rows, NeoClientGui.DEVICE_FIRST_LABEL_Y,
                    NeoClientGui.DEVICE_LABEL_SPACING, NeoClientGui.DEVICE_PANEL_HEIGHT),
                    kind + " labels overflow the device panel");
        }
        assertFalse(NeoClientGui.labelsFit(NeoClientGui.DEVICE_MAX_LABELS + 1,
                NeoClientGui.DEVICE_FIRST_LABEL_Y, NeoClientGui.DEVICE_LABEL_SPACING,
                NeoClientGui.DEVICE_PANEL_HEIGHT));
        assertEquals(26, NeoClientGui.deviceLabelY(0));
        assertEquals(110, NeoClientGui.deviceLabelY(7));
        assertThrows(IndexOutOfBoundsException.class, () -> NeoClientGui.deviceLabelY(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> NeoClientGui.deviceLabelY(8));
        assertEquals(124, NeoClientGui.DEVICE_PANEL_HEIGHT);
        assertEquals(8, NeoClientGui.DEVICE_MAX_LABELS);
    }

    @Test
    void screenTableCoversFiveDevicesAndRegistersTheUnifiedScreenClientOnly()
    {
        assertEquals(List.of("reactor", "storage_tank", "pump", "heating_mantle", "process_heater"),
                NeoClientGui.SCREENS.stream().map(NeoClientGui.ScreenBinding::menuPath).toList());
        assertEquals(5, NeoClientGui.SCREENS.size());
        assertEquals(3, NeoClientGui.SCREENS.stream()
                .filter(b -> b.screenClass().equals("NeoDeviceScreen")).count());
        for (NeoClientGui.ScreenBinding binding : NeoClientGui.SCREENS)
            assertTrue(Files.isRegularFile(SOURCE.resolve(binding.screenClass() + ".java")),
                    "missing screen class " + binding.screenClass());
        String screens = source("NeoClientScreens.java");
        assertTrue(screens.contains("value = Dist.CLIENT"), "screens must stay client-only");
        for (String holder : List.of("REACTOR_MENU", "STORAGE_TANK_MENU", "PUMP_MENU",
                "HEATING_MANTLE_MENU", "PROCESS_HEATER_MENU"))
        {
            assertTrue(screens.contains("event.register(NeoContent." + holder + ".get()"),
                    holder + " is not registered with a screen");
        }
        assertEquals(3, screens.split("NeoDeviceScreen::new", -1).length - 1,
                "the unified device screen must be registered for all three device menus");

        String screen = source("NeoDeviceScreen.java");
        assertTrue(screen.contains("AbstractContainerScreen<NeoDeviceMenu>"));
        assertTrue(screen.contains("NeoClientGui.PANEL_WIDTH"));
        assertTrue(screen.contains("NeoClientGui.DEVICE_PANEL_HEIGHT"));
        assertTrue(screen.contains("this.menu.labels()"));
        assertTrue(screen.contains("NeoClientGui.deviceLabelY(i)"));
        assertTrue(screen.contains("Component.translatable(label.key(), label.args().toArray())"));
        assertFalse(screen.contains("\"Status:"), "device screen must not hard-code English labels");
        String menu = source("NeoDeviceMenu.java");
        assertTrue(menu.contains("NeoClientGui.decodeDevice(kind, slots)"));
        assertTrue(menu.contains("NeoClientGui.deviceLabels(kind, values())"));
        assertTrue(menu.contains("this.addDataSlots(data)"));
        assertTrue(menu.contains("case PUMP -> NeoContent.PUMP_MENU.get()"));
        assertTrue(menu.contains("case HEATING_MANTLE -> NeoContent.HEATING_MANTLE_MENU.get()"));
        assertTrue(menu.contains("case PROCESS_HEATER -> NeoContent.PROCESS_HEATER_MENU.get()"));
    }

    @Test
    void deviceBlockEntitiesShareTheDataSlotContractAndOpenTheirScreen()
    {
        for (String name : List.of("NeoPumpBlockEntity", "NeoHeatingMantleBlockEntity",
                "NeoProcessHeaterBlockEntity"))
        {
            String be = source(name + ".java");
            assertTrue(be.contains("implements MenuProvider"), name + " must provide its menu");
            assertTrue(be.contains("ContainerData"), name + " must expose ContainerData");
            assertTrue(be.contains("NeoClientGui.DEVICE_ACTIVE"), name + " missing active slot");
            assertTrue(be.contains("NeoClientGui.DEVICE_TICKS"), name + " missing ticks slot");
            assertTrue(be.contains("NeoDeviceMenu.DATA_COUNT"), name + " must use the shared slot count");
            assertTrue(be.contains("NeoDeviceMenu("), name + " must create the unified menu");
            assertTrue(be.contains("NeoClientGui.KEY_DEVICE_TITLE_"), name + " title must be a language key");
        }
        assertTrue(source("NeoPumpBlockEntity.java").contains("NeoClientGui.DEVICE_FLOW_CODE"));
        assertTrue(source("NeoPumpBlockEntity.java").contains("NeoClientGui.DEVICE_MOVED_MOLES"));
        assertTrue(source("NeoHeatingMantleBlockEntity.java").contains("NeoClientGui.DEVICE_TARGET_TEMPERATURE"));
        assertTrue(source("NeoProcessHeaterBlockEntity.java").contains("NeoClientGui.DEVICE_DUTY_W"));
        assertTrue(source("NeoProcessHeaterBlockEntity.java").contains("NeoClientGui.DEVICE_TEMPERATURE"));

        assertTrue(source("NeoPumpBlock.java").contains("player.openMenu(pump, pos)"));
        assertTrue(source("NeoHeatingMantleBlock.java").contains("player.openMenu(mantle, pos)"));
        assertTrue(source("NeoProcessHeaterBlock.java").contains("player.openMenu(heater, pos)"));
        String content = source("NeoContent.java");
        for (String menu : List.of("PUMP_MENU", "HEATING_MANTLE_MENU", "PROCESS_HEATER_MENU"))
        {
            assertTrue(content.contains(menu + " ="), "missing menu holder " + menu);
            assertTrue(content.contains("NeoClientGui.DeviceKind." + menu.substring(0, menu.length() - 5)),
                    "menu " + menu + " must bind its device kind");
        }
    }

    @Test
    void processHeaterBecomesAMinimalDeviceWithoutChangingIdsOrLoot()
    {
        String content = source("NeoContent.java");
        assertTrue(content.contains("PROCESS_HEATER = BLOCKS.register(\"process_heater\""));
        assertTrue(content.contains("BLOCK_ENTITIES.register(\"process_heater\""));
        assertTrue(content.contains("MENUS.register(\"process_heater\""));
        assertTrue(content.contains("new NeoProcessHeaterBlock("));
        assertTrue(content.contains("new NeoDeviceItem(PROCESS_HEATER.get(), new Item.Properties(), \"process_heater\")"));
        assertTrue(content.contains("if (\"process_heater\".equals(id)) continue"),
                "the legacy loop must skip only the re-registered process_heater");
        assertTrue(content.contains("NeoContentPlan.legacyBlocks()"));
        assertTrue(content.contains("LEGACY_BLOCKS.put(\"process_heater\", PROCESS_HEATER)"));
        String block = source("NeoProcessHeaterBlock.java");
        assertTrue(block.contains("extends BaseEntityBlock"));
        assertTrue(block.contains("new NeoProcessHeaterBlockEntity(pos, state)"));
        String be = source("NeoProcessHeaterBlockEntity.java");
        assertTrue(be.contains("TARGET_K = 573.15"));
        assertTrue(be.contains("HEAT_DUTY_W = 5_000.0"));
        assertTrue(be.contains("WARM_K_PER_TICK"));
        assertTrue(be.contains("NeoClientGui.FLOW_UNKNOWN"));
        JsonObject loot = json(DATA.resolve("loot_table/blocks/process_heater.json"));
        assertEquals("chemical:process_heater",
                loot.getAsJsonArray("pools").get(0).getAsJsonObject()
                        .getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(23, NeoContentPlan.legacyBlocks().size(), "legacy block count must stay 23");
        assertTrue(NeoContentPlan.legacyBlocks().contains("process_heater"));
    }

    @Test
    void deviceLabelLanguageKeysExistInBothLanguagesWithMatchingPlaceholders()
    {
        JsonObject en = json(ASSETS.resolve("lang/en_us.json"));
        JsonObject zh = json(ASSETS.resolve("lang/zh_cn.json"));
        assertEquals(en.keySet(), zh.keySet(), "en_us and zh_cn key sets must match");
        for (String key : NeoClientGui.DEVICE_LANG_KEYS)
        {
            assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "en_us missing " + key);
            assertTrue(zh.has(key) && !zh.get(key).getAsString().isBlank(), "zh_cn missing " + key);
            assertEquals(placeholders(en.get(key).getAsString()), placeholders(zh.get(key).getAsString()),
                    "placeholder count differs for " + key);
        }
        int[] sample = deviceSlots(true, 1, 1.0, 100.0, 300.0, 400.0, 1, 1, NeoClientGui.FLOW_RUNNING);
        for (NeoClientGui.DeviceKind kind : NeoClientGui.DeviceKind.values())
        {
            assertTrue(en.has(kind.titleKey()) && zh.has(kind.titleKey()),
                    "missing title key " + kind.titleKey());
            for (NeoClientGui.Label label : NeoClientGui.deviceLabels(kind,
                    NeoClientGui.decodeDevice(kind, sample)))
            {
                assertTrue(en.has(label.key()) && zh.has(label.key()), "untranslated label " + label.key());
                assertTrue(placeholders(en.get(label.key()).getAsString()) >= label.args().size(),
                        "too few placeholders for " + label.key());
                assertTrue(placeholders(zh.get(label.key()).getAsString()) >= label.args().size(),
                        "too few zh placeholders for " + label.key());
            }
        }
        for (NeoClientGui.DeviceKind kind : NeoClientGui.DeviceKind.values())
        {
            assertTrue(NeoClientGui.DEVICE_LANG_KEYS.contains(kind.titleKey()));
            assertTrue(NeoClientGui.SCREENS.stream().anyMatch(b -> b.menuPath().equals(kind.menuPath())),
                    "screens table missing " + kind.menuPath());
        }
    }

    @Test
    void tooltipControlHintsAreLocalizedAndWiredThroughTheClientContract()
    {
        JsonObject en = json(ASSETS.resolve("lang/en_us.json"));
        JsonObject zh = json(ASSETS.resolve("lang/zh_cn.json"));
        assertEquals(List.of("tooltip.chemical.device.pump.toggle", "tooltip.chemical.device.screen"),
                NeoClientGui.controlTooltipKeys("pump"));
        assertEquals(List.of("tooltip.chemical.device.heating_mantle.toggle",
                        "tooltip.chemical.device.screen"),
                NeoClientGui.controlTooltipKeys("heating_mantle"));
        assertEquals(List.of("tooltip.chemical.device.process_heater.toggle",
                        "tooltip.chemical.device.screen"),
                NeoClientGui.controlTooltipKeys("process_heater"));
        assertTrue(NeoClientGui.controlTooltipKeys("beaker").isEmpty());
        assertTrue(NeoClientGui.controlTooltipKeys(null).isEmpty());
        for (String id : List.of("pump", "heating_mantle", "process_heater"))
        {
            for (String key : NeoClientGui.controlTooltipKeys(id))
            {
                assertTrue(NeoClientGui.TOOLTIP_LANG_KEYS.contains(key), "tooltip key not registered: " + key);
                assertTrue(NeoClientGui.ALL_LANG_KEYS.contains(key));
                assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "en_us missing " + key);
                assertTrue(zh.has(key) && !zh.get(key).getAsString().isBlank(), "zh_cn missing " + key);
                assertFalse(en.get(key).getAsString().equals(zh.get(key).getAsString()),
                        "zh_cn should be translated: " + key);
            }
        }
        String apparatus = source("NeoApparatusItem.java");
        assertTrue(apparatus.contains("NeoClientGui.controlTooltipKeys(apparatusId)"));
        assertTrue(apparatus.contains("Component.translatable(key)"), "control hints must use language keys");
        String item = source("NeoDeviceItem.java");
        assertTrue(item.contains("extends BlockItem"));
        assertTrue(item.contains("NeoClientGui.controlTooltipKeys(deviceId)"));
        assertTrue(item.contains("Component.translatable(key)"));
        assertFalse(item.contains("Right-click"), "tooltip hints must not be hard-coded English");
    }

    @Test
    void storageTankFillFractionClampsForTheBer()
    {
        assertEquals(0.0, NeoClientGui.tankFillFraction(0.0, 1000.0), 0.0);
        assertEquals(0.5, NeoClientGui.tankFillFraction(500.0, 1000.0), 1e-12);
        assertEquals(1.0, NeoClientGui.tankFillFraction(1500.0, 1000.0), 0.0);
        assertEquals(0.0, NeoClientGui.tankFillFraction(-1.0, 1000.0), 0.0);
        assertEquals(0.0, NeoClientGui.tankFillFraction(10.0, 0.0), 0.0);
        assertEquals(0.0, NeoClientGui.tankFillFraction(Double.NaN, 1000.0), 0.0);
        assertEquals(0.0, NeoClientGui.tankFillFraction(10.0, Double.POSITIVE_INFINITY), 0.0);
    }

    @Test
    void storageTankBerIsRegisteredClientOnlyAndReadsTheFillContract()
    {
        String renderers = source("NeoClientRenderers.java");
        assertTrue(renderers.contains("value = Dist.CLIENT"), "renderer registration must be client-only");
        assertTrue(renderers.contains("EntityRenderersEvent.RegisterRenderers"));
        assertTrue(renderers.contains(
                        "event.registerBlockEntityRenderer(NeoContent.STORAGE_TANK_BE.get(), NeoStorageTankRenderer::new)")
                || renderers.replaceAll("\\s+", " ").contains(
                        "event.registerBlockEntityRenderer(NeoContent.STORAGE_TANK_BE.get(), NeoStorageTankRenderer::new)"),
                "storage tank BER is not registered");
        String renderer = source("NeoStorageTankRenderer.java");
        assertTrue(renderer.contains("implements BlockEntityRenderer<NeoStorageTankBlockEntity>"));
        assertTrue(renderer.contains("NeoClientGui.tankFillFraction(be.getWaterMoles()"));
        assertTrue(renderer.contains("RenderType.debugQuads()"));
        assertTrue(renderer.contains("Axis.YP.rotationDegrees(face * 90f)"));
        assertTrue(renderer.contains("6.0f / 16.0f"), "gauge coordinates must be block units (1/16 per pixel)");
        assertTrue(renderer.contains("14.0f / 16.0f"), "gauge height must be block units");
        assertFalse(renderer.contains("GAUGE_X1 + 0.6f"), "gauge insets must be block units too");
        assertTrue(renderer.contains("setColor("));
        assertFalse(renderer.contains("import net.minecraft.client.gui"), "BER must not depend on GUI classes");
    }

    @Test
    void tankAndPumpSyncTheClientBlockEntityForTheBerAndTheScreen()
    {
        String tank = source("NeoStorageTankBlockEntity.java");
        assertTrue(tank.contains("syncToClient()"));
        assertTrue(tank.contains("level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3)"));
        assertEquals(2, tank.split("syncToClient\\(\\);", -1).length - 1,
                "both addWater and extractWater must sync the client tank");
        String pump = source("NeoPumpBlockEntity.java");
        assertTrue(pump.contains("level.sendBlockUpdated(tank.getBlockPos(), tank.getBlockState()"));
        assertTrue(pump.contains("(ticks % 5L) == 0L"), "pump BER sync must be throttled");
        assertTrue(pump.contains("getDutyW()"));
        assertTrue(pump.contains("getFlowCode()"));
    }
}
