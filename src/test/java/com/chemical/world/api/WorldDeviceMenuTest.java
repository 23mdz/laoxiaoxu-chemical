package com.chemical.world.api;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-2a menu gating and callback-isolation tests. The pure distance/
 * interaction rules and the post-check open/callback seam run headlessly; the
 * live {@code Player}/{@code ServerPlayer} adapter is verified only in a real
 * Forge client/server.
 */
class WorldDeviceMenuTest
{
    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        WorldDeviceRuntimeTestSupport.bootstrap();
    }

    @BeforeEach
    void declareAndBind()
    {
        WorldDevices.clear();
        WorldDeviceRuntimeTestSupport.declareAndBind();
    }

    @AfterEach
    void clearRegistry()
    {
        WorldDevices.clear();
    }

    @Test
    void interactionRangeAcceptsTheBoundaryAndRejectsNonFiniteValues()
    {
        assertTrue(WorldDeviceMenuRules.withinRange(0.0));
        assertTrue(WorldDeviceMenuRules.withinRange(63.999));
        assertTrue(WorldDeviceMenuRules.withinRange(64.0));
        assertFalse(WorldDeviceMenuRules.withinRange(64.0001));
        assertFalse(WorldDeviceMenuRules.withinRange(-1.0));
        assertFalse(WorldDeviceMenuRules.withinRange(Double.NaN));
        assertFalse(WorldDeviceMenuRules.withinRange(Double.POSITIVE_INFINITY));
        assertFalse(WorldDeviceMenuRules.withinRange(Double.NEGATIVE_INFINITY));
    }

    @Test
    void stillValidRequiresAliveUsableInRangeAndInteractable()
    {
        assertTrue(WorldDeviceMenuRules.stillValid(true, true, 64.0, true));
        assertFalse(WorldDeviceMenuRules.stillValid(false, true, 1.0, true));
        assertFalse(WorldDeviceMenuRules.stillValid(true, false, 1.0, true));
        assertFalse(WorldDeviceMenuRules.stillValid(true, true, 65.0, true));
        assertFalse(WorldDeviceMenuRules.stillValid(true, true, 1.0, false));
    }

    @Test
    void openPrecheckReportsEachFailedRuleInOrder()
    {
        assertEquals(WorldDeviceMenuRules.Reject.NOT_SERVER_SIDE,
                WorldDeviceMenuRules.checkOpen(false, true, true, 1.0, true));
        assertEquals(WorldDeviceMenuRules.Reject.PLAYER_OFFLINE,
                WorldDeviceMenuRules.checkOpen(true, false, true, 1.0, true));
        assertEquals(WorldDeviceMenuRules.Reject.DEVICE_UNAVAILABLE,
                WorldDeviceMenuRules.checkOpen(true, true, false, 1.0, true));
        assertEquals(WorldDeviceMenuRules.Reject.TOO_FAR,
                WorldDeviceMenuRules.checkOpen(true, true, true, 64.01, true));
        assertEquals(WorldDeviceMenuRules.Reject.INTERACTION_DENIED,
                WorldDeviceMenuRules.checkOpen(true, true, true, 1.0, false));
        assertEquals(WorldDeviceMenuRules.Reject.NONE,
                WorldDeviceMenuRules.checkOpen(true, true, true, 64.0, true));
    }

    @Test
    void successfulOpenInvokesOnMenuOpenedAfterTheOpener()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        boolean opened = WorldDeviceMenus.completeOpen(entity, () ->
        {
            runtime.events.add("open");
            return true;
        });

        assertTrue(opened);
        assertEquals(List.of("open", "onMenuOpened"), runtime.events);
        assertEquals(1, runtime.menuCalls);
        assertTrue(entity.failures().isEmpty());
        assertTrue(entity.usable());
    }

    @Test
    void failedOrThrowingOpenNeverInvokesOnMenuOpened()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        assertFalse(WorldDeviceMenus.completeOpen(entity, () -> false));
        assertFalse(WorldDeviceMenus.completeOpen(entity, () ->
        {
            throw new IllegalStateException("open failed");
        }));
        assertFalse(WorldDeviceMenus.completeOpen(null, () -> true));
        assertFalse(WorldDeviceMenus.completeOpen(entity, null));
        assertEquals(0, runtime.menuCalls);

        assertTrue(WorldDeviceMenus.completeOpen(entity, () -> true));
        assertEquals(1, runtime.menuCalls, "only the successful open notifies");
    }

    @Test
    void unavailableDeviceNeverOpensOrNotifies()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.notifyBlockRemoved();
        assertFalse(entity.usable());
        assertFalse(WorldDeviceMenus.completeOpen(entity, () -> true));
        assertEquals(0, runtime.menuCalls);
    }

    @Test
    void menuCallbackExceptionIsIsolatedAndTheDeviceKeepsTicking()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        runtime.menuError = new IllegalStateException("menu callback failed");
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        entity.onLoad();

        assertTrue(WorldDeviceMenus.completeOpen(entity, () -> true));
        assertEquals(1, runtime.menuCalls);
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        assertFalse(entity.tickDisabled());
        assertEquals(WorldDeviceFailure.Kind.ON_MENU_OPENED_CALLBACK_FAILED,
                entity.failures().get(0).kind());

        entity.tickServer();
        assertEquals(1, runtime.tickCalls, "menu failure must not disable ticking");
        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());
    }

    @Test
    void menuFactoryFailureIsCaughtAndNullIsReturned()
    {
        assertNull(WorldDeviceMenus.createMenuSafely(null, 1, null, null));
        assertNull(WorldDeviceMenus.createMenuSafely((containerId, inventory, player) ->
        {
            throw new IllegalStateException("factory failed");
        }, 1, null, null));

        AbstractContainerMenu menu = WorldDeviceMenus.createMenuSafely(
                (containerId, inventory, player) -> new TestMenu(containerId),
                7, null, null);
        assertNotNull(menu);
    }

    /** Minimal headless menu: the add-on owns the real registered MenuType. */
    private static final class TestMenu extends AbstractContainerMenu
    {
        private TestMenu(int containerId)
        {
            super(null, containerId);
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index)
        {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player)
        {
            return true;
        }
    }
}
