package com.chemical.selftest;

import com.chemical.ChemicalMod;
import net.minecraft.server.MinecraftServer;

/**
 * Thin production-side hook into the optional self-test source set.
 *
 * <p>The 30 {@code com.chemical.debug} classes live in {@code src/selftest/java},
 * not in {@code src/main/java}, so a production jar contains no self-test code.
 * The hook is the only production reference: it loads the self-test entry point
 * reflectively, and only when the {@code chemical.selfTestEnabled} system
 * property is set (the verify script injects it). With the property off nothing
 * is loaded or looked up.</p>
 *
 * <p>If the property is set but the self-test classes are absent (e.g. a release
 * jar), the error is logged and the server keeps running: the release artifact
 * must never crash because of a debug switch. The local verification harness fails
 * instead, because it requires the {@code [SELFTEST-HOOK] loaded} marker.</p>
 */
public final class SelfTestHooks
{
    private static final String PROPERTY = "chemical.selfTestEnabled";
    private static final String ENTRY = "com.chemical.debug.ContainerSelfTest";
    private static final String RUN = "run";

    private SelfTestHooks()
    {
    }

    /** Runs the headless self-test when the verify property is set; otherwise a no-op. */
    public static void runIfEnabled(MinecraftServer server)
    {
        if (!Boolean.getBoolean(PROPERTY)) return;

        Class<?> entry;
        try
        {
            // The mod class loader, not the thread context loader; both are usually
            // the same in Forge, but the explicit one cannot be swapped by a caller.
            entry = Class.forName(ENTRY, true, SelfTestHooks.class.getClassLoader());
        }
        catch (ClassNotFoundException | LinkageError e)
        {
            ChemicalMod.LOGGER.error("[SELFTEST-HOOK] {} is missing (release jar?); "
                    + "run the selftest source set with -Pselftest (see P7-DEBUG-plan.md)", ENTRY, e);
            return;
        }

        try
        {
            entry.getMethod(RUN, MinecraftServer.class).invoke(null, server);
            ChemicalMod.LOGGER.info("[SELFTEST-HOOK] loaded {}", ENTRY);
        }
        catch (NoSuchMethodException e)
        {
            // The entry exists but its signature changed: fail loudly when the
            // self-test was explicitly enabled, so verify cannot silently pass.
            throw new IllegalStateException("[SELFTEST-HOOK] " + ENTRY
                    + " has no run(MinecraftServer)", e);
        }
        catch (ReflectiveOperationException | LinkageError e)
        {
            throw new IllegalStateException("chemical self-test entry failed", e);
        }
    }
}
