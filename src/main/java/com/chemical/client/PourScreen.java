package com.chemical.client;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.menu.PourMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * Chooses how much of a container is moved into the other: pour mode fills the
 * vessel from the held container, scoop mode (V2.4) fills the held container
 * from the vessel.
 *
 * <p>Opened by sneak + right-click with a non-empty chemical container, or by
 * right-clicking a filled vessel with an empty container. The slider runs from
 * 0 to min(source volume, target free volume) in 1 mL steps and the quick
 * buttons jump to 1 mL / 10 mL / half / everything. Confirming sends one
 * request; the server re-clamps the amount and performs the transfer.</p>
 */
public class PourScreen extends AbstractContainerScreen<PourMenu>
{
    private static final int WIDTH = 200;
    private static final int HEIGHT = 116;

    private double maxMl = 0;
    private double amountMl = 0;
    private AmountSlider slider;

    public PourScreen(PourMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title);
        imageWidth = WIDTH;
        imageHeight = HEIGHT;
        inventoryLabelY = 1000; // no inventory
    }

    @Override
    protected void init()
    {
        super.init();
        maxMl = computeMax();
        amountMl = maxMl;

        slider = new AmountSlider(leftPos + 8, topPos + 24, WIDTH - 16, 20);
        addRenderableWidget(slider);

        int y = topPos + 50;
        addRenderableWidget(Button.builder(Component.translatable("chemical.pour.one"), b -> setAmount(1))
                .bounds(leftPos + 8, y, 34, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chemical.pour.ten"), b -> setAmount(10))
                .bounds(leftPos + 46, y, 40, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chemical.pour.half"),
                        b -> setAmount(maxMl / 2.0))
                .bounds(leftPos + 90, y, 44, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chemical.pour.all"),
                        b -> setAmount(maxMl))
                .bounds(leftPos + 138, y, 54, 18).build());

        int y2 = topPos + HEIGHT - 28;
        Button confirm = Button.builder(Component.translatable(menu.scooping()
                        ? "chemical.pour.scoop" : "chemical.pour.confirm"), b -> confirm())
                .bounds(leftPos + 8, y2, 88, 20).build();
        confirm.active = maxMl > 1e-6;
        addRenderableWidget(confirm);
        addRenderableWidget(Button.builder(Component.translatable("chemical.pour.cancel"), b -> onClose())
                .bounds(leftPos + 104, y2, 88, 20).build());
    }

    /** Highest amount a single pour (or scoop) can move, in millilitres. */
    private double computeMax()
    {
        if (minecraft == null || minecraft.player == null || minecraft.level == null)
            return 0;
        if (!(minecraft.level.getBlockEntity(menu.blockPos) instanceof VesselBlockEntity vessel))
            return 0;
        ItemStack held = minecraft.player.getItemInHand(menu.hand);
        IChemicalContainer heldContainer = held
                .getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve().orElse(null);
        if (heldContainer == null) return 0;
        // scoop out: the vessel is the source, the held container the target
        if (menu.scooping())
            return Math.max(0, Math.min(vessel.getContainer().getTotalVolume(),
                    heldContainer.getFreeVolume()));
        double heldMl = heldContainer.getTotalVolume();
        double freeMl = vessel.getContainer().getFreeVolume();
        return Math.max(0, Math.min(heldMl, freeMl));
    }

    private void setAmount(double millilitres)
    {
        amountMl = Mth.clamp(millilitres, 0, maxMl);
        if (slider != null) slider.sync(amountMl);
    }

    private void confirm()
    {
        double amount = Mth.clamp(amountMl, 0, maxMl);
        if (amount > 1e-6)
            com.chemical.network.ChemicalNetwork.sendPour(menu.blockPos, menu.hand, amount,
                    menu.mode);
        onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        Component heading = Component.translatable(menu.scooping()
                ? "chemical.pour.title_scoop" : "chemical.pour.title");
        graphics.drawString(font, heading, leftPos + 8, topPos + 8, 0xE8E8F8, false);
        String hint = Component.translatable("chemical.pour.max",
                String.format("%.0f", maxMl)).getString();
        graphics.drawString(font, hint, leftPos + 8, topPos + HEIGHT - 42, 0x9AA0B8, false);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xF0101820);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + 1, 0xFF3A4A60);
        graphics.fill(leftPos, topPos + imageHeight - 1, leftPos + imageWidth, topPos + imageHeight, 0xFF3A4A60);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        // title and hint are drawn in render() to keep the panel compact
    }

    /** 0..max mL slider with a 1 mL step and a live label. */
    private final class AmountSlider extends AbstractSliderButton
    {
        AmountSlider(int x, int y, int width, int height)
        {
            super(x, y, width, height, Component.empty(),
                    maxMl > 1e-6 ? Mth.clamp(amountMl / maxMl, 0, 1) : 0);
            updateMessage();
        }

        @Override
        protected void updateMessage()
        {
            setMessage(Component.translatable("chemical.pour.ml",
                    String.format("%.0f", amountMl)));
        }

        @Override
        protected void applyValue()
        {
            amountMl = Math.round(value * maxMl);
            updateMessage();
        }

        void sync(double millilitres)
        {
            value = maxMl > 1e-6 ? Mth.clamp(millilitres / maxMl, 0, 1) : 0;
            updateMessage();
        }
    }
}
