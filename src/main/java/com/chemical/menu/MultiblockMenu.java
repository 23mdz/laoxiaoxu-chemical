package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.multiblock.MultiblockPatterns;
import com.chemical.apparatus.multiblock.MultiblockUiPayload;
import com.chemical.blockentity.MultiblockControllerBlockEntity;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.multiblock.MultiblockUiModel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * V9-a.1 multiblock controller menu (no item slots).
 *
 * <p>The server owns every action: assemble, disassemble, select the next
 * pattern and a read-only validate. Clicks arrive through the vanilla
 * menu-button channel ({@link #clickMenuButton}) and are gated by the pure
 * {@link MultiblockUiModel}: server side, non-spectator, within 64 blocks, and
 * enabled for the current state. The screen reads the transient view the
 * controller pushes in its update tag ({@code MultiblockUiPayload}); no custom
 * network packet is introduced.</p>
 */
public class MultiblockMenu extends AbstractContainerMenu
{
    /** Button ids shared with {@link MultiblockUiModel}. */
    public static final int BUTTON_ASSEMBLE = MultiblockUiModel.BUTTON_ASSEMBLE;
    public static final int BUTTON_DISASSEMBLE = MultiblockUiModel.BUTTON_DISASSEMBLE;
    public static final int BUTTON_SELECT_NEXT = MultiblockUiModel.BUTTON_SELECT_NEXT;
    public static final int BUTTON_VALIDATE = MultiblockUiModel.BUTTON_VALIDATE;

    public final BlockPos blockPos;
    @Nullable
    private final Level level;
    /** Last UI payload pushed to the client; lets the tick broadcast skip unchanged frames. */
    @Nullable
    private CompoundTag lastUi;

    public MultiblockMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        this(ChemicalRegistries.MULTIBLOCK_MENU.get(), containerId, inventory, pos);
    }

    /**
     * Injected-menu-type constructor, also usable headless (tests and the
     * server menu factory). A null inventory/type creates a menu with no level.
     */
    public MultiblockMenu(@Nullable MenuType<?> type, int containerId, @Nullable Inventory inventory, BlockPos pos)
    {
        super(type, containerId);
        this.blockPos = pos;
        this.level = inventory != null && inventory.player != null ? inventory.player.level() : null;
        if (this.level != null && !this.level.isClientSide)
        {
            // push the live update tag as soon as the menu opens (ProcessMenu does the same)
            pushUpdate();
            if (this.level.getBlockEntity(pos) instanceof MultiblockControllerBlockEntity be)
                lastUi = MultiblockUiPayload.write(be);
        }
    }

    public static MultiblockMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new MultiblockMenu(containerId, inventory, buf.readBlockPos());
    }

    /** Opens the menu for a player (controller block, sneak-click and config wand entry point). */
    public static void open(ServerPlayer player, BlockPos pos)
    {
        NetworkHooks.openScreen(player, new SimpleMenuProvider(
                        (id, inventory, p) -> new MultiblockMenu(id, inventory, pos),
                        Component.translatable("chemical.multiblock.title")),
                buf -> buf.writeBlockPos(pos));
    }

    /**
     * Headless mirror of the click gate: a known button id, a permitted actor
     * (server side, non-spectator, within 64 blocks) and a button enabled for
     * the current state / pattern count.
     */
    public static boolean canHandle(int buttonId, double distanceSq, boolean serverSide, boolean spectator,
                                    MultiblockState state, int patternCount)
    {
        return MultiblockUiModel.Action.fromButtonId(buttonId) != null
                && MultiblockUiModel.mayAct(distanceSq, serverSide, spectator)
                && MultiblockUiModel.isEnabled(buttonId, state, patternCount);
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId)
    {
        if (player == null || player.level() == null || player.level().isClientSide) return false;
        if (!(player.level().getBlockEntity(blockPos) instanceof MultiblockControllerBlockEntity be)) return false;
        double distanceSq = player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5);
        List<MultiblockPattern> patterns = MultiblockPatterns.patternsForController();
        if (!canHandle(buttonId, distanceSq, true, player.isSpectator(), be.multiblockState(), patterns.size()))
            return false;
        MultiblockUiModel.Action action = MultiblockUiModel.Action.fromButtonId(buttonId);
        if (action == null) return false;
        boolean handled = switch (action)
        {
            case ASSEMBLE -> be.assemble();
            case DISASSEMBLE -> be.disassemble();
            case SELECT_NEXT -> selectNext(be, patterns);
            case VALIDATE ->
            {
                be.validateForUi();
                yield true;
            }
        };
        syncUi(be);
        return handled;
    }

    private static boolean selectNext(MultiblockControllerBlockEntity be, List<MultiblockPattern> patterns)
    {
        if (patterns.size() <= 1) return false;
        List<String> ids = new ArrayList<>(patterns.size());
        for (MultiblockPattern pattern : patterns) ids.add(pattern.id());
        String current = be.selectedPatternId() == null ? null : be.selectedPatternId().toString();
        String next = MultiblockUiModel.nextPatternId(ids, current);
        ResourceLocation id = next == null ? null : ResourceLocation.tryParse(next);
        return id != null && be.selectPattern(id);
    }

    /**
     * Pushes the controller's display payload when it changed since the last
     * tick (state, diagnostics, contents, pattern list). This keeps the open
     * screen current for changes made by commands or by another player without
     * a custom packet and without a per-tick block-entity packet.
     */
    @Override
    public void broadcastChanges()
    {
        super.broadcastChanges();
        if (level == null || level.isClientSide) return;
        if (!(level.getBlockEntity(blockPos) instanceof MultiblockControllerBlockEntity be)) return;
        CompoundTag ui = MultiblockUiPayload.write(be);
        if (!ui.equals(lastUi))
        {
            lastUi = ui;
            pushUpdate();
        }
    }

    /** Current client-side view from the controller's transient UI payload, or {@code null}. */
    @Nullable
    public MultiblockUiModel.ViewModel currentView()
    {
        if (level == null) return null;
        if (!(level.getBlockEntity(blockPos) instanceof MultiblockControllerBlockEntity be)) return null;
        CompoundTag ui = be.clientUi();
        return ui == null ? null : MultiblockUiPayload.decode(ui);
    }

    private void syncUi(MultiblockControllerBlockEntity be)
    {
        if (level == null || level.isClientSide) return;
        lastUi = MultiblockUiPayload.write(be);
        pushUpdate();
    }

    private void pushUpdate()
    {
        if (level == null || level.isClientSide) return;
        BlockState state = level.getBlockState(blockPos);
        level.sendBlockUpdated(blockPos, state, state, 3);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        if (player == null) return false;
        return player.level().getBlockEntity(blockPos) instanceof MultiblockControllerBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) <= 64.0;
    }
}
