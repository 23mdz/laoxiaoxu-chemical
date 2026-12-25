package com.chemical.world.api;

import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraftforge.network.NetworkHooks;

import java.util.function.Consumer;

/**
 * Platform menu helper for world devices (ADR-001 D7, P4b-2a).
 *
 * <p>The add-on still registers and owns its {@code MenuType} and client
 * {@code Screen}. This helper only performs the server-side pre-checks
 * (server side, online player, interaction distance, {@code mayInteract},
 * bound/usable target device), invokes the add-on menu factory and opens the
 * resulting add-on menu through Forge's {@link NetworkHooks#openScreen}. The
 * platform never registers or creates a third-party {@code MenuType},
 * {@code Screen} or menu resource; the {@link MenuFactory} creates the
 * add-on's own menu instance.</p>
 *
 * <p>{@link WorldDeviceBlockEntity#notifyMenuOpened()} is called only after the
 * pre-checks passed and the menu factory produced a non-null menu and the open
 * call returned. The runtime {@code onMenuOpened} callback is isolated by the
 * block entity: an exception is recorded as a bounded failure and never
 * escapes to the caller. A throwing menu factory or open call is caught and
 * reported as {@code false} without invoking the callback.</p>
 *
 * <p>Add-on menus should implement {@link AbstractContainerMenu#stillValid}
 * with {@link #stillValid(Player, BlockPos)} (or the expected-device-id
 * overload) so the server keeps re-checking distance and interaction while
 * the menu is open. The server still performs its own complete validation in
 * the add-on menu logic; menu data from the client is untrusted.</p>
 */
public final class WorldDeviceMenus
{
    /**
     * Creates the add-on's own menu for one container id. The add-on decides
     * which registered {@code MenuType} the returned menu uses.
     */
    @FunctionalInterface
    public interface MenuFactory
    {
        AbstractContainerMenu create(int containerId, Inventory inventory, Player player);
    }

    /** Package-private seam so the open/failure path is headless-testable. */
    @FunctionalInterface
    interface MenuOpenAction
    {
        boolean open();
    }

    private WorldDeviceMenus()
    {
    }

    /**
     * Distance and interaction check for an add-on menu's {@code stillValid}.
     * Works on both sides; on the client {@code mayInteract} is the vanilla
     * default true, on the server it enforces spawn protection/build rights.
     */
    public static boolean stillValid(Player player, BlockPos pos)
    {
        return stillValid(player, pos, null);
    }

    /**
     * Same check as {@link #stillValid(Player, BlockPos)} and additionally
     * requires the block entity's device id to equal the expected one.
     */
    public static boolean stillValid(Player player, BlockPos pos,
                                     NamespacedId expectedDeviceId)
    {
        if (player == null || pos == null)
        {
            return false;
        }
        Level level = player.level();
        if (level == null)
        {
            return false;
        }
        if (!(level.getBlockEntity(pos) instanceof WorldDeviceBlockEntity device))
        {
            return false;
        }
        if (expectedDeviceId != null && !expectedDeviceId.equals(device.deviceId()))
        {
            return false;
        }
        double distanceSq = player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5,
                pos.getZ() + 0.5);
        return WorldDeviceMenuRules.stillValid(!player.isRemoved(), device.usable(),
                distanceSq, level.mayInteract(player, pos));
    }

    /** Opens the add-on menu at {@code pos} without extra menu data. */
    public static boolean openMenu(ServerPlayer player, BlockPos pos, Component title,
                                   MenuFactory factory)
    {
        return openMenu(player, pos, title, factory, buf ->
        {
        });
    }

    /**
     * Server-side entry point: runs every pre-check, creates the add-on menu
     * with the container id Forge assigns and opens it.
     *
     * @param player    connected server player
     * @param pos       block position of the world device
     * @param title     menu title shown by the client; {@code null} falls back
     *                  to the device id
     * @param factory   add-on menu factory; never registers anything
     * @param extraData optional extra data written into the open-screen packet
     * @return true only when the add-on menu was created and handed to Forge
     */
    public static boolean openMenu(ServerPlayer player, BlockPos pos, Component title,
                                   MenuFactory factory, Consumer<FriendlyByteBuf> extraData)
    {
        if (player == null || pos == null || factory == null)
        {
            return false;
        }
        Level level = player.level();
        if (level == null || level.isClientSide)
        {
            return false;
        }
        if (!(level.getBlockEntity(pos) instanceof WorldDeviceBlockEntity device))
        {
            return false;
        }
        double distanceSq = player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5,
                pos.getZ() + 0.5);
        boolean mayInteract = level.mayInteract(player, pos);
        if (WorldDeviceMenuRules.checkOpen(true, isOnline(player), device.usable(),
                distanceSq, mayInteract) != WorldDeviceMenuRules.Reject.NONE)
        {
            return false;
        }
        Component safeTitle = title == null
                ? Component.literal(device.deviceId().toString()) : title;
        Consumer<FriendlyByteBuf> safeExtra = extraData == null ? buf ->
        {
        } : extraData;
        return completeOpen(device, () ->
        {
            OpenCapture capture = new OpenCapture(factory, safeTitle);
            NetworkHooks.openScreen(player, capture, safeExtra);
            return capture.created();
        });
    }

    /**
     * Post-check path shared with the headless tests: an action opens the
     * add-on menu; only a successful non-throwing open invokes the
     * {@code onMenuOpened} callback.
     */
    static boolean completeOpen(WorldDeviceBlockEntity device, MenuOpenAction action)
    {
        if (device == null || action == null || !device.usable())
        {
            return false;
        }
        boolean opened;
        try
        {
            opened = action.open();
        }
        catch (RuntimeException error)
        {
            return false;
        }
        if (!opened)
        {
            return false;
        }
        device.notifyMenuOpened();
        return true;
    }

    /** Creates an add-on menu, turning a factory exception into {@code null}. */
    static AbstractContainerMenu createMenuSafely(MenuFactory factory, int containerId,
                                                  Inventory inventory, Player player)
    {
        if (factory == null)
        {
            return null;
        }
        try
        {
            return factory.create(containerId, inventory, player);
        }
        catch (RuntimeException error)
        {
            return null;
        }
    }

    private static boolean isOnline(ServerPlayer player)
    {
        return player.connection != null
                && player.server != null
                && !player.isRemoved()
                && player.server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    /** MenuProvider wrapper that detects whether the add-on factory succeeded. */
    private static final class OpenCapture implements MenuProvider
    {
        private final MenuFactory factory;
        private final Component title;
        private boolean created;

        private OpenCapture(MenuFactory factory, Component title)
        {
            this.factory = factory;
            this.title = title;
        }

        @Override
        public Component getDisplayName()
        {
            return title;
        }

        @Override
        public AbstractContainerMenu createMenu(int containerId, Inventory inventory,
                                                Player player)
        {
            AbstractContainerMenu menu =
                    createMenuSafely(factory, containerId, inventory, player);
            if (menu != null)
            {
                created = true;
            }
            return menu;
        }

        private boolean created()
        {
            return created;
        }
    }
}
