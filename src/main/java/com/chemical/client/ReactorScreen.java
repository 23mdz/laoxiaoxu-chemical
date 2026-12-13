package com.chemical.client;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.PhCalculator;
import com.chemical.chemistry.PressureModel;
import com.chemical.chemistry.Safety;
import com.chemical.chemistry.SafetyRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.menu.ReactorMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

/**
 * Read-only reactor status: substances, temperature, pressure, pH, reaction
 * progress and safety warnings. Values come from the client block entity, so
 * the screen is always server-authoritative and never drives the simulation.
 */
public class ReactorScreen extends AbstractContainerScreen<ReactorMenu>
{
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/gui/reactor.png");

    public ReactorScreen(ReactorMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 176;
        // P2-E adds two compact control rows (thermometer, dosing) above the read-out
        imageHeight = 240;
        inventoryLabelY = 1000; // hidden
    }

    private com.chemical.client.ReactorScreen.DoseSlider doseSlider;
    private net.minecraft.client.gui.components.Button valveButton;
    private boolean clientValveOpen = true;
    /** P3.6-5: advanced channel tier (client-side only; the vessel stays authoritative). */
    private net.minecraft.client.gui.components.Button channelTierButton;
    private boolean showChannelAdvanced;

    // ------------------------------------------------- P2-E control state ----
    private VesselBlockEntity.ThermoMode thermoMode = VesselBlockEntity.ThermoMode.LINEAR;
    private double thermoSetpoint = VesselBlockEntity.DEFAULT_THERMO_SETPOINT_C;
    private double thermoHysteresis = VesselBlockEntity.DEFAULT_THERMO_HYSTERESIS_C;
    private VesselBlockEntity.DoseControlMode doseMode = VesselBlockEntity.DoseControlMode.MANUAL;
    private double manualDose = 5.0;
    private double maxDose = 10.0;
    private boolean thermoControlsInstalled;
    private boolean doseControlsInstalled;

    @Override
    protected void init()
    {
        super.init();
        VesselBlockEntity vessel = vessel();
        if (vessel != null)
        {
            thermoMode = vessel.getThermoMode();
            thermoSetpoint = vessel.getThermoSetpointC();
            thermoHysteresis = vessel.getThermoHysteresisC();
            doseMode = vessel.getDoseControlMode();
            manualDose = vessel.getManualDoseMlPerTick();
            maxDose = vessel.getMaxDoseMlPerTick();
            if (vessel.hasAttachment("thermometer")) installThermometerControls();
            if (vessel.hasDosingFunnel()) installDoseControls();
        }
        if (vessel != null && vessel.hasValve())
        {
            clientValveOpen = vessel.isValveOpen();
            valveButton = net.minecraft.client.gui.components.Button.builder(
                            valveLabel(clientValveOpen), b ->
                            {
                                clientValveOpen = !clientValveOpen;
                                b.setMessage(valveLabel(clientValveOpen));
                                com.chemical.network.ChemicalNetwork.sendValve(menu.blockPos,
                                        clientValveOpen);
                            })
                    .bounds(leftPos + imageWidth - 72, topPos + 2, 64, 16)
                    .build();
            addRenderableWidget(valveButton);
        }
        // P3.8-2: compact entry point to the stream table / balance GUI of the
        // network this vessel belongs to (tooltip names it; Ponder lesson 3.3).
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
                        net.minecraft.network.chat.Component.literal("S"),
                        b -> StreamTableScreen.open(menu.blockPos))
                .bounds(leftPos + imageWidth - 24, topPos + 18, 16, 16)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(
                        net.minecraft.network.chat.Component.translatable("chemical.streams.open")))
                .build());
        // P3.6-5: multi-channel reactions get a basic/advanced tier toggle; a
        // legacy single-channel vessel keeps the old interface untouched.
        if (vessel != null && vessel.hasSimChannelMetrics()) installChannelTierControl();
    }

    /** Basic/advanced tier of the channel table (bottom-left, above the warnings). */
    private void installChannelTierControl()
    {
        channelTierButton = net.minecraft.client.gui.components.Button.builder(
                        channelTierLabel(), b ->
                        {
                            showChannelAdvanced = !showChannelAdvanced;
                            b.setMessage(channelTierLabel());
                        })
                .bounds(leftPos + 8, topPos + imageHeight - 20, 64, 16)
                .build();
        addRenderableWidget(channelTierButton);
    }

    private Component channelTierLabel()
    {
        return Component.translatable(showChannelAdvanced
                ? "chemical.reactor.channel_basic"
                : "chemical.reactor.channel_advanced");
    }

    /** Thermometer mode + setpoint / hysteresis buttons (row 1). */
    private void installThermometerControls()
    {
        thermoControlsInstalled = true;
        int y = topPos + 18;
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
                        Component.translatable("chemical.reactor.thermo_mode", thermoModeLabel()),
                        b ->
                        {
                            thermoMode = thermoMode == VesselBlockEntity.ThermoMode.LINEAR
                                    ? VesselBlockEntity.ThermoMode.SWITCH
                                    : VesselBlockEntity.ThermoMode.LINEAR;
                            b.setMessage(Component.translatable("chemical.reactor.thermo_mode",
                                    thermoModeLabel()));
                            sendThermometer();
                        })
                .bounds(leftPos + 8, y, 58, 16).build());
        addRenderableWidget(smallButton("SP-", leftPos + 70, y, () ->
        {
            thermoSetpoint = Math.max(0.0, thermoSetpoint - 1.0);
            sendThermometer();
        }));
        addRenderableWidget(smallButton("SP+", leftPos + 88, y, () ->
        {
            thermoSetpoint = Math.min(VesselBlockEntity.MAX_THERMO_SETPOINT_C, thermoSetpoint + 1.0);
            sendThermometer();
        }));
        addRenderableWidget(smallButton("H-", leftPos + 108, y, () ->
        {
            thermoHysteresis = Math.max(0.0, Math.round((thermoHysteresis - 0.1) * 10.0) / 10.0);
            sendThermometer();
        }));
        addRenderableWidget(smallButton("H+", leftPos + 126, y, () ->
        {
            thermoHysteresis = Math.min(VesselBlockEntity.MAX_THERMO_HYSTERESIS_C,
                    Math.round((thermoHysteresis + 0.1) * 10.0) / 10.0);
            sendThermometer();
        }));
    }

    /** Dropping funnel mode + maximum dose (row 2), plus the manual rate slider. */
    private void installDoseControls()
    {
        doseControlsInstalled = true;
        int y = topPos + 52;
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
                        Component.translatable("chemical.reactor.dose_mode", doseModeLabel()),
                        b ->
                        {
                            doseMode = doseMode == VesselBlockEntity.DoseControlMode.MANUAL
                                    ? VesselBlockEntity.DoseControlMode.REDSTONE
                                    : VesselBlockEntity.DoseControlMode.MANUAL;
                            b.setMessage(Component.translatable("chemical.reactor.dose_mode",
                                    doseModeLabel()));
                            sendDoseControl();
                        })
                .bounds(leftPos + 8, y, 58, 16).build());
        addRenderableWidget(smallButton("M-", leftPos + 70, y, () ->
        {
            maxDose = Math.max(0.0, maxDose - 1.0);
            sendDoseControl();
        }));
        addRenderableWidget(smallButton("M+", leftPos + 88, y, () ->
        {
            maxDose = Math.min(50.0, maxDose + 1.0);
            sendDoseControl();
        }));
        doseSlider = new DoseSlider(leftPos + 8, topPos + imageHeight - 46, 160, 18, manualDose);
        addRenderableWidget(doseSlider);
    }

    private net.minecraft.client.gui.components.Button smallButton(
            String label, int x, int y, Runnable action)
    {
        return net.minecraft.client.gui.components.Button.builder(Component.literal(label),
                        b -> action.run())
                .bounds(x, y, 16, 16).build();
    }

    private Component thermoModeLabel()
    {
        return Component.translatable(thermoMode == VesselBlockEntity.ThermoMode.SWITCH
                ? "chemical.reactor.thermo_switch" : "chemical.reactor.thermo_linear");
    }

    private Component doseModeLabel()
    {
        return Component.translatable(doseMode == VesselBlockEntity.DoseControlMode.REDSTONE
                ? "chemical.reactor.dose_redstone" : "chemical.reactor.dose_manual");
    }

    private void sendThermometer()
    {
        com.chemical.network.ChemicalNetwork.sendThermometerConfig(menu.blockPos,
                thermoMode.id(), thermoSetpoint, thermoHysteresis);
    }

    private void sendDoseControl()
    {
        com.chemical.network.ChemicalNetwork.sendDoseControl(menu.blockPos,
                doseMode.id(), maxDose);
    }

    /** Client render self-test hook: builds all P2-E controls without a world. */
    public int buildRedstoneControlsForTest()
    {
        installThermometerControls();
        installDoseControls();
        return (thermoControlsInstalled ? 5 : 0) + (doseControlsInstalled ? 3 : 0);
    }

    private static net.minecraft.network.chat.Component valveLabel(boolean open)
    {
        return net.minecraft.network.chat.Component.translatable(
                open ? "chemical.reactor.valve_open" : "chemical.reactor.valve_closed");
    }

    private final class DoseSlider extends net.minecraft.client.gui.components.AbstractSliderButton
    {
        /** Manual dose range: 0..50 mL per tick. */
        private static final double MAX = 50.0;
        private double actual;

        DoseSlider(int x, int y, int width, int height, double initial)
        {
            super(x, y, width, height, net.minecraft.network.chat.Component.empty(),
                    Math.max(0, Math.min(MAX, initial)) / MAX);
            actual = Math.max(0, Math.min(MAX, initial));
            updateMessage();
        }

        @Override
        protected void updateMessage()
        {
            setMessage(net.minecraft.network.chat.Component.translatable("chemical.reactor.dose",
                    String.format("%.1f", actual)));
        }

        @Override
        protected void applyValue()
        {
            actual = Math.round(value * MAX * 10.0) / 10.0; // 0..50 in 0.1 steps
            manualDose = actual;
            updateMessage();
        }

        @Override
        public void onRelease(double mouseX, double mouseY)
        {
            super.onRelease(mouseX, mouseY);
            if (minecraft != null && menu != null)
                com.chemical.network.ChemicalNetwork.sendFunnelDose(menu.blockPos, actual);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);

        VesselBlockEntity vessel = vessel();
        if (vessel == null)
        {
            graphics.drawString(font, Component.translatable("chemical.reactor.unavailable"),
                    leftPos + 10, topPos + 12, 0xE0A0A0, false);
            return;
        }
        var container = vessel.getContainer();

        // channels can start after the screen was opened (e.g. reagents poured
        // while watching): create the tier toggle lazily so the advanced tier is
        // still reachable without closing the panel
        if (channelTierButton == null && vessel.hasSimChannelMetrics()) installChannelTierControl();

        graphics.drawString(font, title, leftPos + 8, topPos + 8, 0xE8E8F8, false);
        // P4.4/V3.2: the setpoint summary and the measured temperature share one
        // scale - the client's current temperature unit - so the pair is always
        // comparable; the hysteresis is a difference and converts without offset.
        if (thermoControlsInstalled)
            graphics.drawString(font, Component.translatable("chemical.reactor.thermo_summary",
                            UnitPreferences.formatTemperature(
                                    UnitPreferences.kelvinFromCelsius(thermoSetpoint),
                                    SetpointReadout.SETPOINT_DECIMALS),
                            UnitPreferences.formatTemperatureDelta(thermoHysteresis,
                                    SetpointReadout.SETPOINT_DECIMALS)),
                    leftPos + 8, topPos + 36, 0xC0C0D0, false);
        if (doseControlsInstalled)
            graphics.drawString(font, Component.translatable("chemical.reactor.dose_summary",
                            doseModeLabel(), String.format("%.1f", maxDose)),
                    leftPos + 8, topPos + 70, 0xC0C080, false);

        int y = topPos + 24 + (thermoControlsInstalled ? 26 : 0) + (doseControlsInstalled ? 32 : 0);
        graphics.drawString(font, Component.translatable("chemical.reactor.temperature",
                UnitPreferences.formatTemperature(
                        UnitPreferences.kelvinFromCelsius(container.getTemperature()),
                        SetpointReadout.REACTOR_TEMPERATURE_DECIMALS)),
                leftPos + 10, y, 0xD0D0D0, false);
        y += 12;
        graphics.drawString(font, Component.translatable("chemical.reactor.dtdt",
                        String.format("%+.3f", vessel.getSimDTdt())),
                leftPos + 10, y, 0xB0D0E0, false);
        y += 12;

        double pressure = PressureModel.pressureKpa(container);
        graphics.drawString(font, Component.translatable("chemical.reactor.pressure",
                pressure > 1e-6 ? UnitPreferences.formatPressure(pressure, 1)
                        : UnitPreferences.formatPressure(Double.NaN, 1)),
                leftPos + 10, y, 0xD0D0D0, false);
        y += 12;

        var phEstimate = PhCalculator.estimate(container);
        String pH = phEstimate.isPresent() ? String.format("%.2f", phEstimate.getAsDouble()) : "--";
        graphics.drawString(font, Component.translatable("chemical.reactor.ph", pH), leftPos + 10, y, 0xD0D0D0, false);
        y += 12;

        graphics.drawString(font, Component.translatable("chemical.reactor.capacity",
                String.format("%.0f", container.getTotalVolume()), container.getCapacity()),
                leftPos + 10, y, 0xD0D0D0, false);
        y += 12;

        graphics.drawString(font, Component.translatable(container.isSealed()
                ? "chemical.msg.sealed" : "chemical.msg.unsealed"), leftPos + 10, y,
                container.isSealed() ? 0xF0C860 : 0xD0D0D0, false);
        y += 16;

        // reaction progress
        String reactionId = vessel.getActiveReaction();
        float progress = vessel.getReactionProgress();
        if (reactionId != null && !reactionId.isEmpty())
        {
            graphics.drawString(font, fitted(reactionName(reactionId), "", 10),
                    leftPos + 10, y, 0xA0E0A0, false);
            // V10.3/17.3: one-line kinetics summary under the active reaction row.
            // A reaction id the client registry does not know is skipped, never
            // rendered as a half-empty line.
            var reaction = com.chemical.reaction.ReactionRegistry.get(reactionId);
            if (reaction.isPresent())
            {
                Component kinetics = Component.translatable("chemical.reactor.kinetics",
                        KineticsSummary.line(reaction.get()));
                graphics.drawString(font, fitted(kinetics, "", 10), leftPos + 10,
                        y + 9, 0x8C94A4, false);
            }
            int barX = leftPos + 10;
            int barY = y + (reaction.isPresent() ? 19 : 10);
            int barW = 156;
            graphics.fill(barX, barY, barX + barW, barY + 8, 0xFF202028);
            graphics.fill(barX, barY, barX + (int) (barW * Math.min(1f, progress)), barY + 8, 0xFF40A050);
            y = barY + 14;
        }
        else
        {
            graphics.drawString(font, Component.translatable("chemical.reactor.no_reaction"),
                    leftPos + 10, y, 0x808088, false);
            y += 12;
        }
        y += 4;

        // P3.6-5: reaction channel table. Basic tier: channel name, net rate and
        // cumulative product. Advanced tier: additionally the catalyst activity
        // and the declared condition window of every channel. A vessel without
        // channel metrics falls back to the legacy reaction-rate list below.
        if (vessel.hasSimChannelMetrics())
        {
            graphics.drawString(font, Component.translatable("chemical.reactor.channels"),
                    leftPos + 10, y, 0xE8E8F8, false);
            y += 11;
            int channelCount = vessel.getSimChannelIds().size();
            int rows = showChannelAdvanced ? channelCount : Math.min(4, channelCount);
            for (int i = 0; i < rows; i++)
            {
                String rate = formatChannelRate(vessel.getSimChannelRates().get(i));
                String label = channelShortName(vessel, i);
                graphics.drawString(font, fitted(Component.literal(label),
                                "  " + rate + " mol/tick  "
                                        + String.format("%.2f", vessel.getSimChannelProductGrams().get(i)) + " g", 12),
                        leftPos + 12, y, 0xB0B0B8, false);
                y += 10;
                if (showChannelAdvanced)
                {
                    String activity = Component.translatable("chemical.reactor.channel_activity",
                            String.format("%.0f%%", vessel.getSimChannelCatalystActivity().get(i) * 100.0))
                            .getString();
                    String detail = channelDetailLine(activity,
                            vessel.getSimChannelConditions().get(i));
                    graphics.drawString(font, fitted(Component.literal(detail), "", 14),
                            leftPos + 14, y, 0x8C94A4, false);
                    y += 10;
                }
            }
            if (channelCount > rows)
                graphics.drawString(font, Component.translatable("chemical.reactor.channels_more",
                        channelCount - rows), leftPos + 12, y, 0x808088, false);
            y += 13;
        }
        else if (!vessel.getSimRateIds().isEmpty())
        {
            graphics.drawString(font, Component.translatable("chemical.reactor.rates"),
                    leftPos + 10, y, 0xE8E8F8, false);
            y += 11;
            for (int i = 0; i < vessel.getSimRateIds().size() && i < 4; i++)
            {
                // The ids are reaction ids (see OdeReactionAdapter): they must be
                // resolved as reaction names, not substance names. Long localized
                // names are clipped so the line stays inside the 176 px panel.
                graphics.drawString(font,
                        fitted(reactionName(vessel.getSimRateIds().get(i)),
                                "  " + String.format("%.4f", vessel.getSimRates().get(i)) + " mol/tick", 12),
                        leftPos + 12, y, 0xB0B0B8, false);
                y += 10;
            }
            y += 2;
        }

        // contents (the channel table takes precedence, so fewer rows fit)
        int contentRows = vessel.hasSimChannelMetrics() ? (showChannelAdvanced ? 2 : 3) : 8;
        graphics.drawString(font, Component.translatable("chemical.reactor.contents"), leftPos + 10, y, 0xE8E8F8, false);
        y += 12;
        int shown = 0;
        if (!vessel.getSimEntryIds().isEmpty())
        {
            for (int i = 0; i < vessel.getSimEntryIds().size() && shown < contentRows; i++, shown++)
            {
                graphics.drawString(font, fitted(substanceName(vessel.getSimEntryIds().get(i)),
                                String.format("  %.3f mol", vessel.getSimEntryMoles().get(i)), 12),
                        leftPos + 12, y, 0xB0B0B8, false);
                y += 11;
            }
        }
        else
        {
            for (var entry : container.getContents().entrySet())
            {
                if (shown++ >= contentRows) break;
                var substance = SubstanceManager.get(entry.getKey());
                Component name = substance.isEmpty() || substance.get().hasFlag("placeholder")
                        ? Component.literal(entry.getKey() + " (missing)")
                        : Component.translatable("chemical.substance." + entry.getKey());
                graphics.drawString(font, fitted(name,
                                "  " + String.format("%.1f g / %.0f mL, %.0f%%",
                                        entry.getValue(), container.getVolume(entry.getKey()),
                                        container.getPurity(entry.getKey()) * 100), 12),
                        leftPos + 12, y, 0xB0B0B8, false);
                y += 11;
            }
        }
        if (shown == 0)
            graphics.drawString(font, Component.translatable("chemical.reactor.empty"),
                    leftPos + 12, y, 0x808088, false);

        if (vessel.hasDosingFunnel())
        {
            graphics.drawString(font, Component.translatable("chemical.reactor.funnel",
                            String.format("%.0f", vessel.getSimFunnelMl()),
                            String.format("%.1f", vessel.getSimFunnelDose())),
                    leftPos + 10, y, 0xC0C080, false);
            y += 11;
        }
        if (vessel.getSimCoolantFlow() > 0 || vessel.getSimCoolantTempC() > 0)
        {
            graphics.drawString(font, Component.translatable("chemical.reactor.coolant",
                            String.format("%.1f", vessel.getSimCoolantTempC()),
                            String.format("%.2f", vessel.getSimCoolantFlow())),
                    leftPos + 10, y, 0x90C0E0, false);
        }

        // warnings (leave room for the channel tier button when channels are shown)
        int wy = topPos + imageHeight - 12 - (vessel.hasSimChannelMetrics() ? 20 : 0);
        if (pressure > SafetyRegistry.pressureLimitKpa())
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.warn_overpressure"));
        if (Safety.isBumping(container, vessel.isStirredByMachine()))
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.warn_bumping"));
        if (vessel.getPortSeal() == com.chemical.apparatus.SealState.LEAK)
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.warn_leak"));
        if (!vessel.isTypeKnown())
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.unknown_apparatus"));
        if (vessel.hasMissingContent())
            wy = drawWarning(graphics, wy, Component.translatable("chemical.reactor.missing_content"));
    }

    private int drawWarning(GuiGraphics graphics, int y, Component message)
    {
        int x = leftPos + 10;
        graphics.fill(x, y - 10, leftPos + imageWidth - 10, y + 1, 0x66000020);
        graphics.drawString(font, message, x + 2, y - 9, 0xFFB060, false);
        return y - 11;
    }

    /** Localized reaction name, falling back to the id for data-pack reactions. */
    private static Component reactionName(String reactionId)
    {
        String key = "chemical.reaction." + reactionId;
        return net.minecraft.client.resources.language.I18n.exists(key)
                ? Component.translatable(key)
                : Component.literal(reactionId);
    }

    /** Localized substance name, falling back to the raw id for unknown content. */
    private static Component substanceName(String substanceId)
    {
        String key = "chemical.substance." + substanceId;
        return net.minecraft.client.resources.language.I18n.exists(key)
                ? Component.translatable(key)
                : Component.literal(substanceId);
    }

    /**
     * Display name of a compiled reaction channel: {@code reaction label · channel
     * name}. The channel name comes from the server update tag in both authored
     * languages, so the client picks the one matching its locale without
     * registering a lang key per data-pack channel.
     */
    private String channelName(VesselBlockEntity vessel, int index)
    {
        String reactionId = vessel.getSimChannelReactionIds().get(index);
        String channelId = vessel.getSimChannelIds().get(index);
        String language = minecraft != null && minecraft.getLanguageManager() != null
                ? minecraft.getLanguageManager().getSelected() : "en_us";
        boolean chinese = language != null
                && language.toLowerCase(java.util.Locale.ROOT).startsWith("zh");
        String authored = chinese ? vessel.getSimChannelNamesZh().get(index)
                : vessel.getSimChannelNamesEn().get(index);
        String name = authored == null || authored.isBlank() ? channelId : authored;
        String reaction = reactionId == null || reactionId.isEmpty()
                ? "" : reactionName(reactionId).getString();
        return reaction.isEmpty() ? name : reaction + " · " + name;
    }

    /**
     * Short channel label for the basic tier: the channel id after '#'
     * (e.g. ortho/para) keeps two competing channels distinguishable in the
     * 176 px panel; the advanced tier shows the authored name.
     */
    private static String channelShortName(VesselBlockEntity vessel, int index)
    {
        String id = vessel.getSimChannelIds().get(index);
        if (id == null || id.isEmpty()) return "?";
        int hash = id.lastIndexOf('#');
        return hash >= 0 && hash + 1 < id.length() ? id.substring(hash + 1) : id;
    }

    /**
     * P3.9 advanced channel row: catalyst activity plus the compact condition
     * window, one line below the channel name line (two content lines per
     * channel; the advanced contents rows are reduced to 2, so the rows still
     * stay above the bottom channel-tier button). Legacy condition strings that
     * still carry the old {@code functional_groups=[...]} label are sanitized on
     * the client, so two channels can never be clipped into the same
     * {@code "grou..."} text: the groups label is dropped and the temperature,
     * pH and catalyst window stay at the front of the line.
     */
    static String channelDetailLine(String activity, String conditions)
    {
        String compact = compactConditions(conditions);
        if (compact.isEmpty()) return activity == null ? "" : activity;
        return activity == null || activity.isEmpty() ? compact : activity + " · " + compact;
    }

    /**
     * Drops legacy functional-group labels from a condition window and compacts
     * the remaining parts for the 176 px row. The server keeps the full text
     * (all declared fields) in the update tag; only this display form is short.
     */
    static String compactConditions(String conditions)
    {
        if (conditions == null || conditions.isBlank()) return "";
        StringBuilder builder = new StringBuilder();
        for (String part : conditions.split(" · "))
        {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("groups=") || lower.startsWith("functional_groups")) continue;
            if (builder.length() > 0) builder.append(" · ");
            builder.append(compactConditionPart(trimmed));
        }
        return builder.toString();
    }

    /**
     * One condition part in compact display form ({@code T 15-95 C} ->
     * {@code T15-95C}, {@code catalyst>=25%} -> {@code c25%}).
     */
    static String compactConditionPart(String part)
    {
        String compact = part;
        if (compact.startsWith("T >=")) compact = "T>=" + compact.substring(4).replace(" C", "C");
        else if (compact.startsWith("T <=")) compact = "T<=" + compact.substring(4).replace(" C", "C");
        else if (compact.startsWith("T ")) compact = "T" + compact.substring(2).replace(" C", "C");
        if (compact.startsWith("pH ")) compact = "pH" + compact.substring(3);
        // P3.9-30: the catalyst window is abbreviated to c<min>% (e.g. c25%) so the
        // full advanced line (T15-95C · c25%) fits the 176 px panel; the server
        // still syncs the full "catalyst>=25%" field.
        compact = compact.replace("catalyst>=", "c").replace("solvent=", "solv=");
        return compact;
    }

    /** Compact channel rate: scientific for trace rates, fixed otherwise. */
    private static String formatChannelRate(double rate)
    {
        if (!Double.isFinite(rate)) return "--";
        double magnitude = Math.abs(rate);
        if (magnitude > 0.0 && magnitude < 1.0e-3) return String.format("%.2e", rate);
        return String.format("%.4f", rate);
    }

    /**
     * One panel line: a localized name plus its value, clipped with an ellipsis
     * when the name is too long for the remaining panel width, so no line can
     * run over the panel edge (some reaction/substance names are 30+ chars).
     */
    private Component fitted(Component name, String suffix, int xOffset)
    {
        int maxWidth = Math.max(8, imageWidth - xOffset - 6);
        String text = name.getString();
        if (font.width(text + suffix) <= maxWidth) return Component.literal(text + suffix);
        String dots = "...";
        int budget = Math.max(0, maxWidth - font.width(suffix) - font.width(dots));
        String line = font.plainSubstrByWidth(text, budget) + dots + suffix;
        if (font.width(line) > maxWidth)
            line = font.plainSubstrByWidth(line, Math.max(0, maxWidth - font.width(dots))) + dots;
        return Component.literal(line);
    }

    private VesselBlockEntity vessel()
    {
        if (minecraft == null || minecraft.level == null) return null;
        return minecraft.level.getBlockEntity(menu.blockPos) instanceof VesselBlockEntity vessel ? vessel : null;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        if (minecraft == null) return;
        graphics.blit(TEXTURE, leftPos, topPos, 0, 0, imageWidth, 166, 176, 166);
        graphics.fill(leftPos, topPos + 166, leftPos + imageWidth, topPos + imageHeight, 0xFF101018);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
    }
}
