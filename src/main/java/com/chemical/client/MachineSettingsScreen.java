package com.chemical.client;

import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.menu.MachineSettingsMenu;
import com.chemical.network.ChemicalNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

/**
 * Settings screen of the bench machines: one temperature slider for the
 * heating mantle, temperature + stirring speed for the magnetic hotplate.
 * Slider changes are sent to the block entity when released.
 */
public class MachineSettingsScreen extends AbstractContainerScreen<MachineSettingsMenu>
{
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("chemical", "textures/gui/machine.png");

    private double temperature = 250.0;
    private int rpm = 0;
    private int powerWatts = 0;
    private boolean stirringMachine;
    private MachineSettingsBlockEntity.ControlMode controlMode = MachineSettingsBlockEntity.ControlMode.MANUAL;
    private int redstoneSignal;

    private ValueSlider temperatureSlider;
    private ValueSlider rpmSlider;
    private ValueSlider powerSlider;
    private net.minecraft.client.gui.components.Button controlButton;

    public MachineSettingsScreen(MachineSettingsMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = 176;
        // the panel texture is 176x120; a taller window stretched it vertically
        imageHeight = 120;
        inventoryLabelY = 200; // hidden
    }

    @Override
    protected void init()
    {
        super.init();
        if (minecraft != null && minecraft.level != null
                && minecraft.level.getBlockEntity(menu.blockPos) instanceof MachineSettingsBlockEntity machine)
        {
            temperature = machine.getTargetTemperature();
            rpm = machine.getRpm();
            powerWatts = machine.getPowerWatts();
            controlMode = machine.getControlMode();
            redstoneSignal = machine.getRedstoneSignal();
            stirringMachine = machine.getRpm() > 0
                    || minecraft.level.getBlockState(menu.blockPos).getBlock()
                    instanceof com.chemical.block.MagneticStirrerBlock;
            if (temperature < MachineSettingsBlockEntity.MIN_TEMPERATURE)
                temperature = MachineSettingsBlockEntity.MIN_TEMPERATURE;
        }
        else
        {
            temperature = 250.0;
            rpm = 0;
            stirringMachine = false;
        }
        addControlButton();

        temperatureSlider = new ValueSlider(leftPos + 8, topPos + 32, 160, 20,
                MachineSettingsBlockEntity.MIN_TEMPERATURE, MachineSettingsBlockEntity.MAX_TEMPERATURE, 5,
                temperature, "chemical.machine.temperature",
                value -> temperature = value);
        addRenderableWidget(temperatureSlider);

        if (stirringMachine)
        {
            rpmSlider = new ValueSlider(leftPos + 8, topPos + 62, 160, 20,
                    MachineSettingsBlockEntity.MIN_RPM, MachineSettingsBlockEntity.MAX_RPM, 50,
                    rpm, "chemical.machine.rpm",
                    value -> rpm = (int) Math.round(value));
            addRenderableWidget(rpmSlider);
        }

        powerSlider = new ValueSlider(leftPos + 8, topPos + 92, 160, 20, 0, 2000, 50,
                powerWatts, "chemical.machine.power",
                value -> powerWatts = (int) Math.round(value));
        addRenderableWidget(powerSlider);
    }

    /** Redstone control mode button (P2-E): cycles MANUAL -> ANALOG -> SWITCH. */
    private void addControlButton()
    {
        controlButton = net.minecraft.client.gui.components.Button.builder(controlLabel(controlMode), b ->
                {
                    controlMode = nextControlMode(controlMode);
                    b.setMessage(controlLabel(controlMode));
                    ChemicalNetwork.sendMachineControl(menu.blockPos, controlMode.id());
                })
                .bounds(leftPos + imageWidth - 64, topPos + 4, 56, 14)
                .build();
        addRenderableWidget(controlButton);
    }

    private static MachineSettingsBlockEntity.ControlMode nextControlMode(
            MachineSettingsBlockEntity.ControlMode mode)
    {
        return switch (mode)
        {
            case MANUAL -> MachineSettingsBlockEntity.ControlMode.REDSTONE_ANALOG;
            case REDSTONE_ANALOG -> MachineSettingsBlockEntity.ControlMode.REDSTONE_SWITCH;
            case REDSTONE_SWITCH -> MachineSettingsBlockEntity.ControlMode.MANUAL;
        };
    }

    private static Component controlLabel(MachineSettingsBlockEntity.ControlMode mode)
    {
        return Component.translatable("chemical.control." + mode.name().toLowerCase(java.util.Locale.ROOT));
    }

    /** Client render self-test hook: builds the redstone control without a world. */
    public int buildRedstoneControlsForTest()
    {
        addControlButton();
        return controlButton == null ? 0 : 1;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(font, title, leftPos + 8, topPos + 10, 0xE8E8F8, false);
        graphics.drawString(font, Component.translatable("chemical.machine.redstone", redstoneSignal),
                leftPos + 8, topPos + 20, 0x9090A0, false);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        if (minecraft == null) return;
        graphics.blit(TEXTURE, leftPos, topPos, 0, 0, imageWidth, imageHeight, 176, 120);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        // no inventory labels
    }

    private void send()
    {
        ChemicalNetwork.sendMachineSettings(menu.blockPos, temperature, rpm, powerWatts);
    }

    @Override
    public void onClose()
    {
        send();
        super.onClose();
    }

    /** 0..1 slider mapped onto value range with a step. */
    private final class ValueSlider extends AbstractSliderButton
    {
        private final double min;
        private final double max;
        private final double step;
        private final String labelKey;
        private final java.util.function.DoubleConsumer setter;
        private double actual;

        ValueSlider(int x, int y, int width, int height, double min, double max, double step,
                    double initial, String labelKey, java.util.function.DoubleConsumer setter)
        {
            super(x, y, width, height, Component.empty(),
                    (Math.max(min, Math.min(max, initial)) - min) / (max - min));
            this.min = min;
            this.max = max;
            this.step = step;
            this.labelKey = labelKey;
            this.setter = setter;
            this.actual = clamp(Math.max(min, Math.min(max, initial)));
            updateMessage();
        }

        private double clamp(double value)
        {
            double steps = Math.round((value - min) / step);
            return Math.max(min, Math.min(max, min + steps * step));
        }

        @Override
        protected void updateMessage()
        {
            setMessage(Component.translatable(labelKey, format(actual)));
        }

        private String format(double value)
        {
            if ("chemical.machine.rpm".equals(labelKey)) return String.valueOf(Math.round(value));
            return String.format("%.0f", value);
        }

        @Override
        protected void applyValue()
        {
            actual = clamp(min + (max - min) * value);
            setter.accept(actual);
            updateMessage();
        }

        @Override
        public void onRelease(double mouseX, double mouseY)
        {
            super.onRelease(mouseX, mouseY);
            send();
        }
    }
}
