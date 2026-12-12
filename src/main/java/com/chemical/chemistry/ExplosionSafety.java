package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Accident explosions, scaled by TNT equivalent mass and bounded by the
 * configurable radius cap. The cap (default 3, hard window 1..8 blocks) is the
 * save-safety guarantee: an accident can damage the machine that failed, never
 * the whole base.
 */
public final class ExplosionSafety
{
    /** Blast radius at a 1 kg TNT equivalent before the cap is applied. */
    public static final double BASE_RADIUS_BLOCKS = 1.0;
    /** Extra radius per sqrt(kg); 4 kg TNT would ask for 5 blocks without the cap. */
    public static final double RADIUS_PER_SQRT_KG = 2.0;

    private ExplosionSafety()
    {
    }

    /**
     * Radius for a given TNT equivalent mass: {@code min(cap, 1 + 2*sqrt(kg))}.
     * Zero for a non-positive or non-finite mass.
     */
    public static double radiusFor(double equivalentKg)
    {
        if (!Double.isFinite(equivalentKg) || equivalentKg <= 0.0) return 0.0;
        double requested = BASE_RADIUS_BLOCKS + RADIUS_PER_SQRT_KG * Math.sqrt(equivalentKg);
        return Math.min(SafetyRegistry.explosionRadiusCap(), requested);
    }

    /**
     * Detonates at the centre of {@code pos} when explosions are enabled.
     *
     * <p>{@code preserve_explosion_drops} is part of the config surface but does
     * not alter block drops yet: 1.20.1's {@link Level#explode} has no per-call
     * drops switch, so wiring it would mean rewriting the vanilla explosion path.
     * The radius cap bounds what an accident can destroy until P2.3/P2.5 revisit
     * this.
     *
     * @return true when an explosion was spawned
     */
    public static boolean explode(ServerLevel level, BlockPos pos, double equivalentKg)
    {
        if (level == null || pos == null) return false;
        if (!SafetyRegistry.explosionEnabled()) return false;
        double radius = radiusFor(equivalentKg);
        if (radius <= 0.0) return false;
        ChemicalMod.LOGGER.info("Explosion at {} ({} kg TNT equivalent, radius {})",
                pos, equivalentKg, radius);
        level.explode(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                (float) radius, Level.ExplosionInteraction.TNT);
        return true;
    }
}
