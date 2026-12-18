package com.chemical.apparatus.multiblock;

import com.chemical.blockentity.MultiblockControllerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-level index of live multiblock controllers. Block break/place events use
 * it to mark only the controllers whose 343-cell envelope can be affected
 * (Chebyshev distance <= {@value #EVENT_SCAN_RADIUS}, which covers a 7-cell axis
 * span plus the port neighbour). The index is server-thread only; a controller
 * registers in {@code onLoad} and unregisters in {@code setRemoved}.
 */
public final class MultiblockService
{
    /** Max axis span 7 plus the controller/port margin. */
    public static final int EVENT_SCAN_RADIUS = 8;

    private static final Map<Level, Map<BlockPos, MultiblockControllerBlockEntity>> CONTROLLERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private MultiblockService()
    {
    }

    public static void register(Level level, MultiblockControllerBlockEntity controller)
    {
        if (level == null || level.isClientSide || controller == null) return;
        synchronized (CONTROLLERS)
        {
            CONTROLLERS.computeIfAbsent(level, ignored -> new ConcurrentHashMap<>())
                    .put(controller.getBlockPos().immutable(), controller);
        }
    }

    public static void unregister(Level level, BlockPos pos)
    {
        if (level == null || pos == null) return;
        synchronized (CONTROLLERS)
        {
            Map<BlockPos, MultiblockControllerBlockEntity> map = CONTROLLERS.get(level);
            if (map != null) map.remove(pos);
        }
    }

    /** Number of registered controllers in a level (diagnostics / self-tests). */
    public static int count(Level level)
    {
        if (level == null) return 0;
        synchronized (CONTROLLERS)
        {
            Map<BlockPos, MultiblockControllerBlockEntity> map = CONTROLLERS.get(level);
            return map == null ? 0 : map.size();
        }
    }

    /** Marks every controller near {@code changed} for a re-check on its next tick. */
    public static void markNear(Level level, BlockPos changed)
    {
        if (level == null || level.isClientSide || changed == null) return;
        Map<BlockPos, MultiblockControllerBlockEntity> map;
        synchronized (CONTROLLERS)
        {
            map = CONTROLLERS.get(level);
        }
        if (map == null || map.isEmpty()) return;
        for (MultiblockControllerBlockEntity controller : map.values())
        {
            if (controller == null || controller.isRemoved()) continue;
            BlockPos pos = controller.getBlockPos();
            if (Math.abs(pos.getX() - changed.getX()) <= EVENT_SCAN_RADIUS
                    && Math.abs(pos.getY() - changed.getY()) <= EVENT_SCAN_RADIUS
                    && Math.abs(pos.getZ() - changed.getZ()) <= EVENT_SCAN_RADIUS)
                controller.markStructureDirty();
        }
    }

    /** Marks every controller of a level (used by tests / bulk invalidation). */
    public static void markAll(Level level)
    {
        if (level == null || level.isClientSide) return;
        Map<BlockPos, MultiblockControllerBlockEntity> map;
        synchronized (CONTROLLERS)
        {
            map = CONTROLLERS.get(level);
        }
        if (map == null) return;
        for (MultiblockControllerBlockEntity controller : map.values())
            if (controller != null && !controller.isRemoved()) controller.markStructureDirty();
    }
}
