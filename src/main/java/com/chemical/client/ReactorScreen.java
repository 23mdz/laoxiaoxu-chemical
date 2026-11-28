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
        imageHeight = 166;
        inventoryLabelY = 1000; // hidden
    }

    @Override
    protected void init()
    {
        super.init();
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

        graphics.drawString(font, title, leftPos + 8, topPos + 8, 0xE8E8F8, false);

        int y = topPos + 24;
        graphics.drawString(font, Component.translatable("chemical.reactor.temperature",
                String.format("%.1f", container.getTemperature())), leftPos + 10, y, 0xD0D0D0, false);
        y += 12;

        double pressure = PressureModel.pressureKpa(container);
        graphics.drawString(font, Component.translatable("chemical.reactor.pressure",
                pressure > 1e-6 ? String.format("%.1f", pressure) : "--"), leftPos + 10, y, 0xD0D0D0, false);
        y += 12;

        String pH = PhCalculator.estimate(container).isPresent()
                ? String.format("%.2f", PhCalculator.estimate(container).getAsDouble()) : "--";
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
            graphics.drawString(font, Component.translatable("chemical.reaction." + reactionId),
                    leftPos + 10, y, 0xA0E0A0, false);
            int barX = leftPos + 10;
            int barY = y + 10;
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

        // contents
        graphics.drawString(font, Component.translatable("chemical.reactor.contents"), leftPos + 10, y, 0xE8E8F8, false);
        y += 12;
        int shown = 0;
        for (var entry : container.getContents().entrySet())
        {
            if (shown++ >= 8) break;
            var substance = SubstanceManager.get(entry.getKey());
            Component name = substance.isEmpty() || substance.get().hasFlag("placeholder")
                    ? Component.literal(entry.getKey() + " (missing)")
                    : Component.translatable("chemical.substance." + entry.getKey());
            graphics.drawString(font, name.copy()
                            .append("  " + String.format("%.1f g / %.0f mL, %.0f%%",
                                    entry.getValue(), container.getVolume(entry.getKey()),
                                    container.getPurity(entry.getKey()) * 100)),
                    leftPos + 12, y, 0xB0B0B8, false);
            y += 11;
        }
        if (shown == 0)
            graphics.drawString(font, Component.translatable("chemical.reactor.empty"),
                    leftPos + 12, y, 0x808088, false);

        // warnings
        int wy = topPos + imageHeight - 12;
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

    private VesselBlockEntity vessel()
    {
        if (minecraft == null || minecraft.level == null) return null;
        return minecraft.level.getBlockEntity(menu.blockPos) instanceof VesselBlockEntity vessel ? vessel : null;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        if (minecraft == null) return;
        graphics.blit(TEXTURE, leftPos, topPos, 0, 0, imageWidth, imageHeight, 176, 166);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
    }
}
