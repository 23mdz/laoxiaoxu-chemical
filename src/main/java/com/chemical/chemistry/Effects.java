package com.chemical.chemistry;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Server-side particle helper.
 *
 * <p>{@link Level#addParticle} is a client-only hook: on a dedicated server it
 * does nothing, so every bubble / reflux drip / leak cloud in the mod was
 * invisible. Everything that wants a visible effect goes through
 * {@link #particle} instead, which broadcasts from the server.</p>
 */
public final class Effects
{
    private Effects()
    {
    }

    /** Shows one particle at the given position, spread and speed. */
    public static void particle(Level level, ParticleOptions type, double x, double y, double z,
                                double spreadX, double spreadY, double spreadZ)
    {
        if (level instanceof ServerLevel server)
            server.sendParticles(type, x, y, z, 1, spreadX, spreadY, spreadZ, 0.0);
    }
}
