package com.chemical.testindustry.client;

import com.chemical.testindustry.world.WorldDeviceExample;
import com.chemical.testindustry.world.WorldDeviceExampleActionCodec;
import com.chemical.testindustry.world.WorldDeviceExampleMenu;
import com.chemical.world.network.WorldDeviceActionNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * Client screen of the example world-device menu.
 *
 * <p>The screen is client-only. It displays the two synced data slots and sends
 * the next level as an action <em>intent</em> through the platform channel
 * ({@link WorldDeviceActionNetwork#sendAction}). It never writes a device field
 * directly: the server re-validates the sender, position, owner namespace,
 * codec version, payload size and rate limit, then calls the block entity's
 * runtime {@code onAction}. The screen is compiled and registered by
 * {@code ClientSetup}; it is not launched by the headless JUnit suite and must
 * not be reported as in-game verified.</p>
 */
public class WorldDeviceExampleScreen extends AbstractContainerScreen<WorldDeviceExampleMenu>
{
    public WorldDeviceExampleScreen(WorldDeviceExampleMenu menu, Inventory inventory,
                                    Component title)
    {
        super(menu, inventory, title);
        this.imageWidth = 176;
        this.imageHeight = 140;
    }

    @Override
    protected void init()
    {
        super.init();
        addRenderableWidget(Button.builder(
                Component.translatable("gui.chemical_test_industry.example_device.set_level"),
                button -> sendNextLevel())
                .bounds(this.leftPos + 8, this.topPos + 112, this.imageWidth - 16, 20)
                .build());
    }

    private void sendNextLevel()
    {
        int current = this.menu.level();
        int next = current >= WorldDeviceExample.MAX_LEVEL
                ? WorldDeviceExample.MIN_LEVEL : current + 1;
        byte[] payload = WorldDeviceExample.actionCodec().encode(next);
        WorldDeviceActionNetwork.sendAction(WorldDeviceExample.deviceId(),
                this.menu.blockPos(), WorldDeviceExample.actionId(),
                WorldDeviceExampleActionCodec.CODEC_VERSION, payload);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY)
    {
        graphics.fill(this.leftPos, this.topPos, this.leftPos + this.imageWidth,
                this.topPos + this.imageHeight, 0xFFC6C6C6);
        graphics.fill(this.leftPos + 4, this.topPos + 4, this.leftPos + this.imageWidth - 4,
                this.topPos + this.imageHeight - 4, 0xFF8B8B8B);
        graphics.fill(this.leftPos + 8, this.topPos + 20, this.leftPos + this.imageWidth - 8,
                this.topPos + 108, 0xFF1E1E1E);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY)
    {
        graphics.drawString(this.font, this.title, 8, 6, 0x404040, false);
        graphics.drawString(this.font,
                Component.translatable("gui.chemical_test_industry.example_device.level")
                        .append(": " + this.menu.level()), 12, 28, 0xE0E0E0, false);
        graphics.drawString(this.font,
                Component.translatable("gui.chemical_test_industry.example_device.ticks")
                        .append(": " + this.menu.ticks()), 12, 46, 0xE0E0E0, false);
    }
}
