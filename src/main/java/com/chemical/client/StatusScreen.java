package com.chemical.client;

import com.chemical.blockentity.CoolingJacketBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.menu.StatusMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * Read-only instrument dashboard (cooling jacket / pump). Values come from the
 * client block entity; the render thread never starts chemistry or network IO.
 */
public class StatusScreen extends AbstractContainerScreen<StatusMenu>
{
    private int pumpRpm = 300;
    private boolean pumpExtract = true;
    private com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode pumpControlMode =
            com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode.MANUAL;
    private int pumpSignal;
    private net.minecraft.client.gui.components.Button pumpControlButton;

    public StatusScreen(StatusMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        // the pump dashboard carries the bucket slot and the player inventory
        imageWidth = menu.hasBucketSlot() ? StatusMenu.PUMP_IMAGE_WIDTH : 200;
        imageHeight = menu.hasBucketSlot() ? StatusMenu.PUMP_IMAGE_HEIGHT : 160;
        inventoryLabelY = 1000;
    }

    @Override
    protected void init()
    {
        super.init();
        if (minecraft == null || minecraft.level == null) return;
        if (!(minecraft.level.getBlockEntity(menu.blockPos) instanceof PumpBlockEntity pump)) return;
        pumpRpm = pump.getSpeedRpm();
        pumpControlMode = pump.getControlMode();
        pumpSignal = pump.getRedstoneSignal();
        var state = minecraft.level.getBlockState(menu.blockPos);
        pumpExtract = !state.hasProperty(com.chemical.block.PumpBlock.EXTRACT)
                || state.getValue(com.chemical.block.PumpBlock.EXTRACT);
        addRenderableWidget(new PumpRpmSlider(leftPos + 10, topPos + 114, 180, 20, pumpRpm));
        addPumpControlButton();
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
                        Component.translatable(pumpExtract
                                ? "chemical.status.mode_extract" : "chemical.status.mode_insert"),
                        b ->
                        {
                            pumpExtract = !pumpExtract;
                            b.setMessage(Component.translatable(pumpExtract
                                    ? "chemical.status.mode_extract" : "chemical.status.mode_insert"));
                            sendPump();
                        })
                .bounds(leftPos + 10, topPos + 138, 180, 20).build());
    }

    /** Redstone mode button of the pump dashboard (P2-E). */
    private void addPumpControlButton()
    {
        pumpControlButton = net.minecraft.client.gui.components.Button.builder(
                        Component.translatable("chemical.status.control",
                                controlName(pumpControlMode)),
                        b ->
                        {
                            pumpControlMode = nextControlMode(pumpControlMode);
                            b.setMessage(Component.translatable("chemical.status.control",
                                    controlName(pumpControlMode)));
                            com.chemical.network.ChemicalNetwork.sendMachineControl(menu.blockPos,
                                    pumpControlMode.id());
                        })
                .bounds(leftPos + 10, topPos + 92, 180, 18)
                .build();
        addRenderableWidget(pumpControlButton);
    }

    /** Client render self-test hook: builds the pump redstone control without a world. */
    public int buildRedstoneControlsForTest()
    {
        addPumpControlButton();
        return pumpControlButton == null ? 0 : 1;
    }

    private static com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode nextControlMode(
            com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode mode)
    {
        return switch (mode)
        {
            case MANUAL -> com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode.REDSTONE_ANALOG;
            case REDSTONE_ANALOG ->
                    com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode.REDSTONE_SWITCH;
            case REDSTONE_SWITCH -> com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode.MANUAL;
        };
    }

    private static Component controlName(
            com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode mode)
    {
        return Component.translatable("chemical.control." + mode.name().toLowerCase(java.util.Locale.ROOT));
    }

    private void sendPump()
    {
        com.chemical.network.ChemicalNetwork.sendPumpSettings(menu.blockPos, pumpRpm, pumpExtract);
    }

    private final class PumpRpmSlider extends net.minecraft.client.gui.components.AbstractSliderButton
    {
        PumpRpmSlider(int x, int y, int width, int height, int initial)
        {
            super(x, y, width, height, Component.empty(),
                    Math.max(0, Math.min(1200, initial)) / 1200.0);
            updateMessage();
        }

        @Override
        protected void updateMessage()
        {
            // show the value that is actually sent: the slider has 1200 integer
            // RPM positions, so 20 RPM must read 20 (it used to quantise to
            // 50 RPM steps and showed "Speed 0 RPM" for a 20 RPM pump)
            setMessage(Component.translatable("chemical.status.rpm_slider",
                    String.valueOf(currentRpm())));
        }

        @Override
        protected void applyValue()
        {
            pumpRpm = currentRpm();
        }

        private int currentRpm()
        {
            return (int) Math.max(0, Math.min(1200, Math.round(value * 1200.0)));
        }

        @Override
        public void onRelease(double mouseX, double mouseY)
        {
            super.onRelease(mouseX, mouseY);
            sendPump();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (minecraft == null || minecraft.level == null) return;

        int x = leftPos + 12;
        int y = topPos + 24;
        if (minecraft.level.getBlockEntity(menu.blockPos) instanceof CoolingJacketBlockEntity jacket)
        {
            graphics.drawString(font, Component.translatable("chemical.status.jacket"),
                    x, y - 12, 0xE8E8F8, false);
            graphics.drawString(font, Component.translatable("chemical.status.coolant",
                            String.format("%.1f", jacket.getCoolant().getTemperature()),
                            String.format("%.0f", jacket.getCoolant().getTotalVolume()),
                            String.format("%d", jacket.getCoolant().getCapacity())),
                    x, y, 0xD0D0D0, false);
            y += 14;
            graphics.drawString(font, Component.translatable("chemical.status.flow",
                            String.format("%.2f", jacket.getCoolantFlowLPerS())),
                    x, y, 0x90D0E0, false);
            y += 14;
            graphics.drawString(font, Component.translatable("chemical.status.interfaces"),
                    x, y, 0x9090A0, false);
        }
        else if (minecraft.level.getBlockEntity(menu.blockPos) instanceof PumpBlockEntity pump)
        {
            graphics.drawString(font, Component.translatable("chemical.status.pump"),
                    x, y - 12, 0xE8E8F8, false);
            graphics.drawString(font, Component.translatable("chemical.status.tank",
                            String.format("%.0f", pump.getTank().getTotalVolume()),
                            String.format("%d", pump.getTank().getCapacity())),
                    x, y, 0xD0D0D0, false);
            y += 14;
            graphics.drawString(font, Component.translatable("chemical.status.rpm",
                            pump.getSpeedRpm()), x, y, 0x90D0E0, false);
            y += 14;
            graphics.drawString(font, Component.translatable("chemical.status.budget",
                            String.format("%.1f", pump.transferBudgetMl())),
                    x, y, 0x90D0E0, false);
            y += 14;
            graphics.drawString(font, Component.translatable("chemical.status.water_only"),
                    x, y, 0x70A0C0, false);
            y += 14;
            graphics.drawString(font, Component.translatable("chemical.status.signal",
                            pump.getRedstoneSignal(), pump.effectiveSpeedRpm()),
                    x, y, 0x90D0E0, false);
            if (menu.hasBucketSlot())
            {
                // bucket fill slot on the right, with a wrapped caption below it
                int labelX = leftPos + 164;
                int labelY = topPos + 42;
                for (var line : font.split(Component.translatable("chemical.status.bucket_slot"), 72))
                {
                    graphics.drawString(font, line, labelX, labelY, 0x90D0E0, false);
                    labelY += 10;
                }
            }
        }
        else
        {
            graphics.drawString(font, Component.translatable("chemical.status.unavailable"),
                    x, y, 0xE0A0A0, false);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xFF101018);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + 1, 0xFF30303C);
        if (menu.hasBucketSlot())
        {
            for (var slot : menu.slots)
                drawSlotFrame(graphics, leftPos + slot.x, topPos + slot.y);
        }
    }

    private static void drawSlotFrame(GuiGraphics graphics, int x, int y)
    {
        graphics.fill(x - 1, y - 1, x + 17, y + 17, 0xFF3A3A48);
        graphics.fill(x, y, x + 16, y + 16, 0xFF1C1C26);
    }

    /** Sends the last slider position even if the screen is closed by Escape. */
    @Override
    public void removed()
    {
        super.removed();
        if (minecraft != null && minecraft.level != null
                && minecraft.level.getBlockEntity(menu.blockPos) instanceof PumpBlockEntity)
            sendPump();
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
    }
}
