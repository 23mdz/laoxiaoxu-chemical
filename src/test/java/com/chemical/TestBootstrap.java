package com.chemical;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;

import java.lang.reflect.Field;

/**
 * Test-only vanilla registry bootstrap.
 *
 * <p>Forge patches {@code Bootstrap.bootStrap()} so that it ends with
 * {@code NetworkHooks.init()}; those network classes are not usable in a plain
 * test JVM (the remapped {@code NetworkEvent} has no no-arg constructor). This
 * flips the guard {@code MappedRegistry} checks and then runs the vanilla
 * registry population step that {@code Bootstrap} would have run before the
 * Forge tail.</p>
 *
 * <p>The bootstrap is process-wide and one-shot: the first test class that
 * touches {@code BuiltInRegistries} decides whether the JVM works, so every
 * affected suite must go through this helper instead of inlining the
 * reflection. Calling it again once the flag is set is a no-op.</p>
 */
public final class TestBootstrap
{
    private TestBootstrap()
    {
    }

    public static synchronized void bootstrapOnce() throws ReflectiveOperationException
    {
        Field bootstrapped = Bootstrap.class.getDeclaredField("isBootstrapped");
        bootstrapped.setAccessible(true);
        if (bootstrapped.getBoolean(null)) return;
        bootstrapped.setBoolean(null, true);
        SharedConstants.tryDetectVersion();
        BuiltInRegistries.bootStrap();
    }
}
