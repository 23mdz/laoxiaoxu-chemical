package com.chemical.client;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.MultiblockControllerBlockEntity;
import com.chemical.apparatus.multiblock.MultiblockPatterns;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.menu.ProcessMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Screen of the continuous process devices: parameters on the left, live unit
 * metrics and the last SolveReport diagnostics on the right.
 *
 * <p>Two information tiers keep the panel readable and extensible:</p>
 * <ul>
 *   <li><b>basic</b> (default): status, the first few live metrics and the last
 *       diagnostics as a reason plus next step ({@link ProcessDiagnosticText});</li>
 *   <li><b>advanced</b> (toggle button): every metric row, the holdup level bar
 *       with its colour feedback, the temperature colour chip, the port
 *       convention of the device and the complete raw diagnostic lines.</li>
 * </ul>
 *
 * <p>The parameter buttons send vanilla menu-button clicks, so no custom packet
 * is involved; each label carries the current value and is refreshed every
 * screen tick from the block entity (the update tag syncs settings and the
 * transient metrics/diagnostics panel to the client).</p>
 */
public class ProcessScreen extends AbstractContainerScreen<ProcessMenu>
{
    /** Parameter id -> its label button, so the values can be refreshed. */
    private final Map<Integer, Button> parameterLabels = new LinkedHashMap<>();
    /**
     * Gas-separation parameter ids whose long label does not fit a vanilla
     * button label; {@link #renderFittedLabels} draws those itself, scaled to
     * the button width.
     */
    private final Set<Integer> fittedLabelParameters = new LinkedHashSet<>();
    /** Current full text of every fitted label, updated with the values. */
    private final Map<Integer, Component> fittedLabelText = new LinkedHashMap<>();
    /** Bottom of the parameter column relative to {@code topPos} (0 = no rows). */
    private int parameterColumnBottom;
    /** Top of the level label above the fixed left-column bar slot. */
    private static final int LEVEL_LABEL_TOP = 108;
    /** Top of the fixed left-column level bar slot. */
    private static final int LEVEL_BAR_TOP = 118;
    /** Advanced tier toggle (client-side only, no server state). */
    private Button advancedToggle;
    private boolean showAdvanced;
    /** V9-b: pattern name + maturity shown instead of the generic title for a multiblock controller. */
    private Component multiblockTitle;
    private String multiblockPatternName;

    public ProcessScreen(ProcessMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 300;
        imageHeight = 176;
        inventoryLabelY = 220;
    }

    @Override
    protected void init()
    {
        // the distillation column needs more room for the stage profile; the
        // generic P3.4/P3.5 panels keep their compact layout
        ContinuousProcessBlockEntity beforeInit = blockEntity();
        boolean distillation = beforeInit != null
                && beforeInit.deviceKind() == com.chemical.blockentity.ContinuousProcessBlockEntity.Kind.DISTILLATION;
        imageWidth = distillation ? 340 : 300;
        imageHeight = distillation ? 224 : 176;
        super.init();
        parameterLabels.clear();
        fittedLabelParameters.clear();
        fittedLabelText.clear();
        parameterColumnBottom = 0;
        ContinuousProcessBlockEntity be = blockEntity();
        applyMultiblockTitle(be);
        advancedToggle = Button.builder(toggleLabel(), b ->
        {
            showAdvanced = !showAdvanced;
            if (advancedToggle != null) advancedToggle.setMessage(toggleLabel());
        }).bounds(leftPos + imageWidth - 78, topPos + 6, 70, 16).build();
        addRenderableWidget(advancedToggle);
        // P3.8-2: stream table / balance of the network this device belongs to
        addRenderableWidget(Button.builder(Component.translatable("chemical.streams.open"),
                        b -> StreamTableScreen.open(menu.blockPos))
                .bounds(leftPos + imageWidth - 152, topPos + 6, 70, 16).build());
        if (be == null) return;
        int y = topPos + (distillation ? 24 : 26);
        switch (be.deviceKind())
        {
            case CSTR -> row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
            case FLASH ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
            }
            case HEATER -> row(y, ProcessMenu.PARAMETER_DUTY, "chemical.process.duty");
            case COMPRESSOR ->
            {
                y = row(y, ProcessMenu.PARAMETER_PRESSURE_RATIO,
                        "chemical.process.pressure_ratio");
                y = row(y, ProcessMenu.PARAMETER_ISENTROPIC_EFFICIENCY,
                        "chemical.process.isentropic_efficiency");
            }
            case ABSORBER ->
            {
                y = row(y, ProcessMenu.PARAMETER_HENRY, "chemical.process.henry_constant");
                y = row(y, ProcessMenu.PARAMETER_KLA, "chemical.process.kla");
                y = row(y, ProcessMenu.PARAMETER_LIQUID_GAS_RATIO,
                        "chemical.process.liquid_gas_ratio");
            }
            case GAS_SEPARATION ->
            {
                y = rowGas(y, ProcessMenu.PARAMETER_ADSORBENT_MASS,
                        "chemical.process.adsorbent_mass");
                y = rowGas(y, ProcessMenu.PARAMETER_QMAX, "chemical.process.qmax");
                y = rowGas(y, ProcessMenu.PARAMETER_AFFINITY_A,
                        "chemical.process.affinity_a");
                y = rowGas(y, ProcessMenu.PARAMETER_AFFINITY_B,
                        "chemical.process.affinity_b");
                y = rowGas(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
                y = rowGas(y, ProcessMenu.PARAMETER_REGEN_ENERGY,
                        "chemical.process.regen_energy");
            }
            case ELECTROLYZER ->
            {
                y = rowCompact(y, ProcessMenu.PARAMETER_CURRENT, "chemical.process.current_a");
                y = rowCompact(y, ProcessMenu.PARAMETER_VOLTAGE, "chemical.process.voltage_v");
                y = rowCompact(y, ProcessMenu.PARAMETER_FARADAIC_EFFICIENCY,
                        "chemical.process.faradaic_efficiency");
                y = rowCompact(y, ProcessMenu.PARAMETER_MEMBRANE_NA_FRACTION,
                        "chemical.process.membrane_na_fraction");
            }
            case ROASTER ->
            {
                y = rowCompact(y, ProcessMenu.PARAMETER_TEMPERATURE,
                        "chemical.process.temperature");
                y = rowCompact(y, ProcessMenu.PARAMETER_RESIDENCE, "chemical.process.residence");
                y = rowCompact(y, ProcessMenu.PARAMETER_SEGMENTS, "chemical.process.segments");
                y = rowCompact(y, ProcessMenu.PARAMETER_RATE_CONSTANT,
                        "chemical.process.rate_constant");
                y = rowCompact(y, ProcessMenu.PARAMETER_ACTIVATION_ENERGY,
                        "chemical.process.activation_energy");
            }
            case HEAT_EXCHANGER ->
            {
                y = row(y, ProcessMenu.PARAMETER_COOLANT, "chemical.process.coolant");
                y = row(y, ProcessMenu.PARAMETER_COOLANT_FLOW, "chemical.process.coolant_flow");
                y = row(y, ProcessMenu.PARAMETER_UA, "chemical.process.ua");
            }
            case TANK ->
            {
                // storage tank has no tunable parameter
            }
            case PFR ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_SEGMENTS, "chemical.process.segments");
                y = row(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
            }
            case EXTRACTOR ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_STAGES, "chemical.process.stages");
                y = row(y, ProcessMenu.PARAMETER_EXTRACT_K, "chemical.process.extract_k");
            }
            case CRYSTALLIZER ->
            {
                y = row(y, ProcessMenu.PARAMETER_TEMPERATURE, "chemical.process.temperature");
                y = row(y, ProcessMenu.PARAMETER_EVAPORATION, "chemical.process.evaporation");
            }
            case DRYER ->
            {
                y = row(y, ProcessMenu.PARAMETER_DRYER_DUTY, "chemical.process.duty");
                y = row(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
            }
            case DISTILLATION ->
            {
                // tower parameters: N, feed stage, R, D, P, total condenser
                y = rowCompact(y, ProcessMenu.PARAMETER_STAGES, "chemical.process.stages");
                y = rowCompact(y, ProcessMenu.PARAMETER_FEED_STAGE, "chemical.process.feed_stage");
                y = rowCompact(y, ProcessMenu.PARAMETER_REFLUX_RATIO, "chemical.process.reflux_ratio");
                y = rowCompact(y, ProcessMenu.PARAMETER_DISTILLATE_FLOW,
                        "chemical.process.distillate_flow");
                y = rowCompact(y, ProcessMenu.PARAMETER_PRESSURE, "chemical.process.pressure");
                y = rowCompact(y, ProcessMenu.PARAMETER_CONDENSER, "chemical.process.condenser");
            }
        }
        refreshParameterLabels();
    }

    private Component toggleLabel()
    {
        return Component.translatable(showAdvanced
                ? "chemical.process.basic" : "chemical.process.advanced");
    }

    /** One labelled parameter row (current value in the label) with a -/+ pair. */
    private int row(int y, int parameter, String labelKey)
    {
        ContinuousProcessBlockEntity be = blockEntity();
        double value = be == null ? 0.0 : ProcessMenu.parameterValue(be, parameter);
        Button label = Button.builder(ProcessMenu.parameterLabel(parameter, labelKey, value), b -> { })
                .bounds(leftPos + 8, y, 100, 18).build();
        fittedLabelParameters.add(parameter);
        parameterLabels.put(parameter, label);
        addRenderableWidget(label);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> click(parameter * 2))
                .bounds(leftPos + 112, y, 18, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> click(parameter * 2 + 1))
                .bounds(leftPos + 134, y, 18, 18).build());
        noteParameterRow(y, 18);
        return y + 22;
    }

    /** Compact row used by the distillation column (six parameters fit one column). */
    private int rowCompact(int y, int parameter, String labelKey)
    {
        ContinuousProcessBlockEntity be = blockEntity();
        double value = be == null ? 0.0 : ProcessMenu.parameterValue(be, parameter);
        Button label = Button.builder(ProcessMenu.parameterLabel(parameter, labelKey, value), b -> { })
                .bounds(leftPos + 8, y, 104, 16).build();
        fittedLabelParameters.add(parameter);
        parameterLabels.put(parameter, label);
        addRenderableWidget(label);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> click(parameter * 2))
                .bounds(leftPos + 116, y, 16, 16).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> click(parameter * 2 + 1))
                .bounds(leftPos + 136, y, 16, 16).build());
        noteParameterRow(y, 16);
        return y + 19;
    }

    /**
     * Row of the six-parameter gas-separation unit. The label gets the full
     * left column because its text ("吸附容量 qmax: 1.0000 mol/kg") is wider
     * than the compact label; {@link #renderFittedLabels} draws it scaled to the
     * button instead of letting the vanilla button clip both ends.
     */
    private int rowGas(int y, int parameter, String labelKey)
    {
        Button label = Button.builder(Component.empty(), b -> { })
                .bounds(leftPos + 8, y, 118, 16).build();
        fittedLabelParameters.add(parameter);
        parameterLabels.put(parameter, label);
        addRenderableWidget(label);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> click(parameter * 2))
                .bounds(leftPos + 128, y, 16, 16).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> click(parameter * 2 + 1))
                .bounds(leftPos + 146, y, 16, 16).build());
        noteParameterRow(y, 16);
        return y + 19;
    }

    /** Records how far down the screen the parameter column reaches. */
    private void noteParameterRow(int y, int height)
    {
        parameterColumnBottom = Math.max(parameterColumnBottom, y - topPos + height);
    }

    @Override
    protected void containerTick()
    {
        super.containerTick();
        refreshParameterLabels();
        if (advancedToggle != null) advancedToggle.setMessage(toggleLabel());
    }

    /** Re-reads every parameter from the block entity (synced via update tag). */
    private void refreshParameterLabels()
    {
        ContinuousProcessBlockEntity be = blockEntity();
        if (be == null) return;
        for (Map.Entry<Integer, Button> entry : parameterLabels.entrySet())
        {
            int parameter = entry.getKey();
            String labelKey = labelKeyFor(parameter);
            Component text = ProcessMenu.parameterLabel(parameter, labelKey,
                    ProcessMenu.parameterValue(be, parameter));
            Button label = entry.getValue();
            if (fittedLabelParameters.contains(parameter))
            {
                fittedLabelText.put(parameter, text);
                label.setMessage(Component.empty());
                label.setTooltip(net.minecraft.client.gui.components.Tooltip.create(text));
            }
            else
            {
                label.setMessage(text);
            }
        }
    }

    private static String labelKeyFor(int parameter)
    {
        return switch (parameter)
        {
            case ProcessMenu.PARAMETER_TEMPERATURE -> "chemical.process.temperature";
            case ProcessMenu.PARAMETER_PRESSURE -> "chemical.process.pressure";
            case ProcessMenu.PARAMETER_DUTY -> "chemical.process.duty";
            case ProcessMenu.PARAMETER_COOLANT -> "chemical.process.coolant";
            case ProcessMenu.PARAMETER_COOLANT_FLOW -> "chemical.process.coolant_flow";
            case ProcessMenu.PARAMETER_UA -> "chemical.process.ua";
            case ProcessMenu.PARAMETER_SEGMENTS -> "chemical.process.segments";
            case ProcessMenu.PARAMETER_STAGES -> "chemical.process.stages";
            case ProcessMenu.PARAMETER_EXTRACT_K -> "chemical.process.extract_k";
            case ProcessMenu.PARAMETER_EVAPORATION -> "chemical.process.evaporation";
            case ProcessMenu.PARAMETER_DRYER_DUTY -> "chemical.process.duty";
            case ProcessMenu.PARAMETER_FEED_STAGE -> "chemical.process.feed_stage";
            case ProcessMenu.PARAMETER_REFLUX_RATIO -> "chemical.process.reflux_ratio";
            case ProcessMenu.PARAMETER_DISTILLATE_FLOW -> "chemical.process.distillate_flow";
            case ProcessMenu.PARAMETER_CONDENSER -> "chemical.process.condenser";
            case ProcessMenu.PARAMETER_PRESSURE_RATIO -> "chemical.process.pressure_ratio";
            case ProcessMenu.PARAMETER_ISENTROPIC_EFFICIENCY ->
                    "chemical.process.isentropic_efficiency";
            case ProcessMenu.PARAMETER_HENRY -> "chemical.process.henry_constant";
            case ProcessMenu.PARAMETER_KLA -> "chemical.process.kla";
            case ProcessMenu.PARAMETER_LIQUID_GAS_RATIO -> "chemical.process.liquid_gas_ratio";
            case ProcessMenu.PARAMETER_ADSORBENT_MASS -> "chemical.process.adsorbent_mass";
            case ProcessMenu.PARAMETER_QMAX -> "chemical.process.qmax";
            case ProcessMenu.PARAMETER_AFFINITY_A -> "chemical.process.affinity_a";
            case ProcessMenu.PARAMETER_AFFINITY_B -> "chemical.process.affinity_b";
            case ProcessMenu.PARAMETER_REGEN_ENERGY -> "chemical.process.regen_energy";
            case ProcessMenu.PARAMETER_RESIDENCE -> "chemical.process.residence";
            case ProcessMenu.PARAMETER_RATE_CONSTANT -> "chemical.process.rate_constant";
            case ProcessMenu.PARAMETER_ACTIVATION_ENERGY ->
                    "chemical.process.activation_energy";
            case ProcessMenu.PARAMETER_CURRENT -> "chemical.process.current_a";
            case ProcessMenu.PARAMETER_VOLTAGE -> "chemical.process.voltage_v";
            case ProcessMenu.PARAMETER_FARADAIC_EFFICIENCY ->
                    "chemical.process.faradaic_efficiency";
            case ProcessMenu.PARAMETER_MEMBRANE_NA_FRACTION ->
                    "chemical.process.membrane_na_fraction";
            default -> "chemical.process.value";
        };
    }

    private void click(int buttonId)
    {
        if (minecraft != null && minecraft.gameMode != null)
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
    }

    private ContinuousProcessBlockEntity blockEntity()
    {
        if (minecraft == null || minecraft.level == null) return null;
        return minecraft.level.getBlockEntity(menu.blockPos) instanceof ContinuousProcessBlockEntity be
                ? be : null;
    }

    /**
     * V9-b: a formed multiblock controller's ProcessMenu title names the pattern
     * and its maturity (the full status/diagnostics live in the multiblock menu).
     */
    private void applyMultiblockTitle(ContinuousProcessBlockEntity be)
    {
        if (!(be instanceof MultiblockControllerBlockEntity controller)) return;
        MultiblockPattern pattern = controller.activePattern();
        // the client block entity has no activePattern after a sync; the
        // selected id plus the reload-listener snapshot are enough
        if (pattern == null && controller.selectedPatternId() != null)
            pattern = MultiblockPatterns.pattern(controller.selectedPatternId()).orElse(null);
        if (pattern == null) return;
        multiblockPatternName = Component.translatable("chemical.multiblock.pattern." + pattern.id()).getString();
        Component maturity = Component.translatable("chemical.multiblock.maturity."
                + pattern.maturity().name().toLowerCase(Locale.ROOT));
        multiblockTitle = pattern.scaling().hasStageCount()
                ? Component.translatable("chemical.multiblock.process_title_stages", multiblockPatternName, maturity,
                        controller.columnStageCount())
                : Component.translatable("chemical.multiblock.process_title", multiblockPatternName, maturity);
    }

    /**
     * Title text: a multiblock controller's pattern name and maturity, falling
     * back to the pattern name alone when the maturity suffix does not fit
     * before the top-right buttons.
     */
    private Component heading()
    {
        if (multiblockTitle == null) return title;
        int available = Math.max(10, imageWidth - 160);
        if (font.width(multiblockTitle) > available && multiblockPatternName != null)
            return Component.literal(multiblockPatternName);
        return multiblockTitle;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderFittedLabels(graphics);
        ContinuousProcessBlockEntity be = blockEntity();
        graphics.drawString(font, heading(), leftPos + 8, topPos + 8, 0xE8E8F8, false);
        if (be == null) return;
        if (be.deviceKind() == com.chemical.blockentity.ContinuousProcessBlockEntity.Kind.DISTILLATION)
        {
            renderDistillation(graphics, be);
            return;
        }
        int metricsX = leftPos + 166;
        int y = topPos + 26;
        int statusColor = "error".equals(be.status()) ? 0xE88080 : 0x9CE89C;
        graphics.drawString(font, Component.translatable("chemical.process.status", be.status()),
                metricsX, y, statusColor, false);
        drawTemperatureChip(graphics, be, metricsX + 118, y - 1);
        y += 12;
        int limit = showAdvanced ? 12 : 5;
        int shown = 0;
        for (Map.Entry<String, String> entry : be.metrics().entrySet())
        {
            // target rows are localized from the metric id values, everything
            // else is shown by its key/value pair
            Component row = Component.empty()
                    .append(ProcessMenu.metricTitle(entry.getKey()))
                    .append(Component.literal(": "))
                    .append(ProcessMenu.metricValue(entry.getKey(), entry.getValue()));
            graphics.drawString(font, row, metricsX, y, 0xC8C8D8, false);
            y += 10;
            if (++shown >= limit || y > topPos + imageHeight - 38) break;
        }
        drawLevelBar(graphics, be);
        if (showAdvanced) drawConventions(graphics, be);
        drawDiagnostics(graphics, be, leftPos + 8, topPos + imageHeight - 20,
                topPos + parameterColumnBottom, topPos + imageHeight - 30, 2);
    }

    /** Curated basic rows of the distillation column. */
    private static final String[] DISTILLATION_BASIC_METRICS = {
            "product_species", "xD", "xB", "distillate_mol_s", "bottoms_mol_s",
            "qc_kw", "qr_kw", "feed_mol_s", "reflux_mol_s"};

    /**
     * Distillation panel: tower parameters on the left, products/heat duties and
     * (advanced tier) the per-stage x/y/T profile on the right. The basic tier
     * keeps the operating numbers; the advanced tier adds the stage table, the
     * reboiler/condenser residuals and the documented port conventions.
     */
    private void renderDistillation(GuiGraphics graphics, ContinuousProcessBlockEntity be)
    {
        int infoX = leftPos + 160;
        int infoWidth = leftPos + imageWidth - 8 - infoX;
        int y = topPos + 22;
        int statusColor = "error".equals(be.status()) ? 0xE88080 : 0x9CE89C;
        drawClipped(graphics, Component.translatable("chemical.process.status", be.status()).getString(),
                infoX, y, statusColor, infoWidth);
        y += 12;
        if (showAdvanced)
        {
            drawClipped(graphics, Component.translatable("chemical.process.stage_profile").getString(),
                    infoX + 22, y, 0xA0A8B8, infoWidth);
            y += 11;
            y = drawStageTable(graphics, be, infoX, y);
            y += 2;
            String distillate = be.metrics().get("distillate_mol_s");
            String bottoms = be.metrics().get("bottoms_mol_s");
            if (distillate != null && bottoms != null)
            {
                drawClipped(graphics, "D=" + distillate + "  B=" + bottoms + " mol/s",
                        infoX, y, 0xC8C8D8, infoWidth);
                y += 10;
            }
            String qc = be.metrics().get("qc_kw");
            String qr = be.metrics().get("qr_kw");
            if (qc != null && qr != null)
            {
                drawClipped(graphics, "Qc=" + qc + "  Qr=" + qr + " kW", infoX, y, 0xC8C8D8, infoWidth);
                y += 10;
            }
            String iterations = be.metrics().get("iterations");
            String material = be.metrics().get("material_residual");
            String energy = be.metrics().get("relative_energy_residual");
            if (iterations != null)
            {
                drawClipped(graphics, "iter=" + iterations + "  rM=" + material + "  rE=" + energy,
                        infoX, y, 0x9CA8B8, infoWidth);
                y += 10;
            }
        }
        else
        {
            for (String key : DISTILLATION_BASIC_METRICS)
            {
                String value = be.metrics().get(key);
                if (value == null) continue;
                String line = ProcessMenu.metricTitle(key).getString() + ": "
                        + ProcessMenu.metricValue(key, value).getString();
                drawClipped(graphics, line, infoX, y, 0xC8C8D8, infoWidth);
                y += 11;
            }
            drawClipped(graphics, Component.translatable("chemical.process.stage_profile_hint").getString(),
                    infoX, y + 2, 0x808090, infoWidth);
        }
        drawLevelBar(graphics, be, leftPos + 8, topPos + 156);
        drawDiagnostics(graphics, be, leftPos + 8, topPos + imageHeight - 10,
                topPos + 164, topPos + 202, 3);
        if (showAdvanced)
        {
            drawClipped(graphics, Component.translatable("chemical.process.ports.distillation").getString(),
                    leftPos + 8, topPos + 168, 0x8898A8, 144);
            drawClipped(graphics, Component.translatable("chemical.process.info.reflux_internal").getString(),
                    leftPos + 8, topPos + 178, 0x788898, 144);
        }
    }

    /** Draws the parsed {@code stage:x/y/T} metric rows (max 12 + a truncation note). */
    private int drawStageTable(GuiGraphics graphics, ContinuousProcessBlockEntity be, int x, int y)
    {
        graphics.drawString(font, "#", x, y, 0x8898A8, false);
        graphics.drawString(font, "x", x + 26, y, 0x8898A8, false);
        graphics.drawString(font, "y", x + 74, y, 0x8898A8, false);
        graphics.drawString(font, "T C", x + 120, y, 0x8898A8, false);
        y += 10;
        String profile = be.metrics().get("stage_profile");
        if (profile == null || profile.isBlank())
        {
            drawClipped(graphics, "-", x, y, 0x808090, 160);
            return y + 10;
        }
        String[] stages = profile.split(";");
        int rows = Math.min(stages.length, 12);
        for (int index = 0; index < rows; index++)
        {
            String[] halves = stages[index].split(":");
            if (halves.length != 2) continue;
            String[] values = halves[1].split("/");
            graphics.drawString(font, halves[0], x, y, 0xC8C8D8, false);
            if (values.length >= 1) graphics.drawString(font, values[0], x + 22, y, 0xD8D8E8, false);
            if (values.length >= 2) graphics.drawString(font, values[1], x + 66, y, 0xD8D8E8, false);
            if (values.length >= 3) graphics.drawString(font, values[2], x + 112, y, 0xE8E0C8, false);
            y += 10;
        }
        String totalText = be.metrics().get("stages");
        if (totalText != null)
        {
            try
            {
                int total = Integer.parseInt(totalText.trim());
                if (total > rows)
                {
                    drawClipped(graphics, "+" + (total - rows) + " stages", x, y, 0x808090, 160);
                    y += 10;
                }
            }
            catch (NumberFormatException ignored)
            {
                // no truncation note for a malformed metric
            }
        }
        return y;
    }

    /**
     * Local diagnostics block of both process panels. The basic tier shows a
     * reason plus next step per diagnostic (reason lines warm, next-step lines
     * muted); the advanced tier shows the complete raw technical line. At most
     * {@code maxEntries} diagnostics are shown (2 generic / 3 distillation).
     * The basic block grows upward from {@code basicBottomY} (the start of its
     * last line) but never above {@code basicMinTop}, so it stays below the
     * parameter column and level bar; advanced and the empty state keep their
     * original anchor {@code advancedY}.
     */
    private void drawDiagnostics(GuiGraphics graphics, ContinuousProcessBlockEntity be,
                                 int x, int basicBottomY, int basicMinTop, int advancedY,
                                 int maxEntries)
    {
        List<String> diagnostics = be.diagnostics();
        if (diagnostics.isEmpty())
        {
            drawClipped(graphics, Component.translatable("chemical.process.no_diagnostics").getString(),
                    x, advancedY, 0x808090, imageWidth - 16);
            return;
        }
        if (showAdvanced)
        {
            List<Component> lines = ProcessDiagnosticText.advancedLines(diagnostics, maxEntries);
            for (int index = 0; index < lines.size(); index++)
                drawClipped(graphics, lines.get(index).getString(), x, advancedY + index * 10,
                        0xE89090, imageWidth - 16);
            return;
        }
        List<Component> lines = ProcessDiagnosticText.basicLines(diagnostics, maxEntries);
        if (lines.isEmpty()) return;
        // A next-step line can be wider than the panel. Wrap every basic row
        // with the same font so the complete advice remains readable; the
        // reason/next colour alternation follows the original diagnostic row,
        // not the wrapped fragment.
        List<FormattedCharSequence> fragments = new ArrayList<>();
        List<Integer> colours = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++)
        {
            int colour = (index & 1) == 0 ? 0xE89090 : 0xA8B8C0;
            for (FormattedCharSequence fragment : font.split(lines.get(index), imageWidth - 16))
            {
                fragments.add(fragment);
                colours.add(colour);
            }
        }
        if (fragments.isEmpty()) return;
        int start = Math.max(basicMinTop, basicBottomY - (fragments.size() - 1) * 10);
        for (int index = 0; index < fragments.size(); index++)
            graphics.drawString(font, fragments.get(index), x, start + index * 10,
                    colours.get(index), false);
    }

    /** Draws a font-clipped single line (metric values may exceed the panel). */
    private void drawClipped(GuiGraphics graphics, String text, int x, int y, int colour, int width)
    {
        if (text == null || text.isEmpty()) return;
        graphics.drawString(font, font.plainSubstrByWidth(text, Math.max(10, width)), x, y, colour, false);
    }

    /** Level bar with a colour that shifts from cool blue to warm amber. */
    private void drawLevelBar(GuiGraphics graphics, ContinuousProcessBlockEntity be)
    {
        // six compact rows (gas separation) or five (roaster) reach into the
        // fixed slot of the level label: hide the gauge rather than paint the
        // "持留液位" text over the last parameter row
        if (parameterColumnBottom > LEVEL_LABEL_TOP) return;
        drawLevelBar(graphics, be, leftPos + 8, topPos + LEVEL_BAR_TOP);
    }

    /** Level bar at an explicit position (the column has a taller parameter list). */
    private void drawLevelBar(GuiGraphics graphics, ContinuousProcessBlockEntity be, int x, int barY)
    {
        String percent = be.metrics().get("level_pct");
        double level = 0.0;
        if (percent != null)
        {
            try
            {
                level = Double.parseDouble(percent);
            }
            catch (NumberFormatException ignored)
            {
                level = 0.0;
            }
        }
        level = Math.max(0.0, Math.min(100.0, level));
        graphics.drawString(font, Component.translatable("chemical.process.level",
                String.format(java.util.Locale.ROOT, "%.0f", level)), x, barY - 10, 0xA0A8B8, false);
        graphics.fill(x, barY, x + 124, barY + 6, 0xFF1A1A20);
        int fill = (int) Math.round(124.0 * level / 100.0);
        if (fill > 0)
        {
            int colour = level > 66.0 ? 0xFFD08A40 : level > 33.0 ? 0xFF50A0C0 : 0xFF406080;
            graphics.fill(x, barY, x + fill, barY + 6, colour);
        }
    }

    /**
     * Draws the fitted gas-separation labels. A vanilla button centres its text
     * and clips both ends when it is too wide, which cut "A 组分亲和力: 1.00e-04"
     * down to an unreadable middle; here the full label is scaled down just
     * enough to fit the button (never below 75 %, where it is ellipsized
     * instead, the hover tooltip carries the full text).
     */
    private void renderFittedLabels(GuiGraphics graphics)
    {
        for (Map.Entry<Integer, Component> entry : fittedLabelText.entrySet())
        {
            Button label = parameterLabels.get(entry.getKey());
            if (label == null) continue;
            String text = entry.getValue().getString();
            int available = label.getWidth() - 6;
            int textWidth = font.width(text);
            float scale = textWidth <= available ? 1.0F : available / (float) textWidth;
            if (scale < 0.75F)
            {
                scale = 0.75F;
                text = font.plainSubstrByWidth(text,
                        Math.max(10, (int) (available / scale) - 8)) + "\u2026";
            }
            int shownWidth = Math.round(font.width(text) * scale);
            int textX = label.getX() + Math.max(3, (label.getWidth() - shownWidth) / 2);
            int textY = label.getY() + Math.round((label.getHeight() - 8.0F * scale) / 2.0F);
            graphics.pose().pushPose();
            graphics.pose().translate((float) textX, (float) textY, 0.0F);
            graphics.pose().scale(scale, scale, 1.0F);
            graphics.drawString(font, text, 0, 0, 0xE0E0E0, false);
            graphics.pose().popPose();
        }
    }

    /** Temperature colour chip: blue cold, red hot (0..250 C scale). */
    private void drawTemperatureChip(GuiGraphics graphics, ContinuousProcessBlockEntity be, int x, int y)
    {
        double celsius = be.getContainer().getTemperature();
        double ratio = Math.max(0.0, Math.min(1.0, celsius / 250.0));
        int red = (int) Math.round(80 + 175 * ratio);
        int blue = (int) Math.round(200 - 150 * ratio);
        int colour = 0xFF000000 | (red << 16) | (60 << 8) | blue;
        graphics.fill(x, y, x + 7, y + 7, colour);
    }

    /** Port conventions of the P3.5 devices (advanced tier only). */
    private void drawConventions(GuiGraphics graphics, ContinuousProcessBlockEntity be)
    {
        String key = switch (be.deviceKind())
        {
            case PFR -> "chemical.process.ports.pfr";
            case EXTRACTOR -> "chemical.process.ports.extractor";
            case CRYSTALLIZER -> "chemical.process.ports.crystallizer";
            case DRYER -> "chemical.process.ports.dryer";
            case DISTILLATION -> "chemical.process.ports.distillation";
            default -> null;
        };
        if (key == null) return;
        graphics.drawString(font, Component.translatable(key), leftPos + 8, topPos + 130,
                0x8898A8, false);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        if (minecraft == null) return;
        // a plain dark panel: the machine texture is only 176x120
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xC0101014);
        graphics.fill(leftPos + 1, topPos + 1, leftPos + imageWidth - 1, topPos + imageHeight - 1, 0xC0202028);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        // custom labels are drawn in render()
    }
}
