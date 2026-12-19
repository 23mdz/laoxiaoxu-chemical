package com.chemical.api;

import java.util.List;

/**
 * Outcome of one extension-registry load or the state of the registry at the
 * time {@link ApiExtensions#report()} was called.
 *
 * <p>Loading is deliberately fault tolerant: a broken, duplicate or blank-id
 * extension never prevents the other extensions from being used. Every
 * rejected extension is recorded as a {@link Failure}; the list is bounded by
 * {@link #MAX_FAILURES} so a hostile or badly packaged classpath cannot grow
 * memory without limit. When the bound is reached {@link #truncated()} becomes
 * {@code true} and further failures are counted but not stored.</p>
 *
 * @param loadedDeviceModels     model ids of the currently registered device
 *                               model providers, in registration order:
 *                               built-in {@code chemical.*} models first, then
 *                               add-on/discovered models (V17.1)
 * @param loadedPropertyProviders number of registered property providers
 * @param failures               bounded list of rejected/failed extensions
 * @param truncated              {@code true} when more failures occurred than
 *                               {@link #MAX_FAILURES}
 */
public record ExtensionReport(List<String> loadedDeviceModels,
                              int loadedPropertyProviders,
                              List<Failure> failures,
                              boolean truncated)
{
    /** Hard upper bound on the number of retained {@link Failure} entries. */
    public static final int MAX_FAILURES = 32;

    public ExtensionReport
    {
        loadedDeviceModels = List.copyOf(loadedDeviceModels);
        if (loadedPropertyProviders < 0)
            throw new IllegalArgumentException("loadedPropertyProviders must be >= 0: " + loadedPropertyProviders);
        failures = List.copyOf(failures);
        if (failures.size() > MAX_FAILURES)
            throw new IllegalArgumentException(
                    "failures must be bounded by " + MAX_FAILURES + ", got " + failures.size());
    }

    /** One rejected or failed extension. */
    public record Failure(String extensionType, String extensionId, String message)
    {
        public Failure
        {
            if (extensionType == null || extensionType.isBlank())
                throw new IllegalArgumentException("extension type must not be blank");
            extensionId = extensionId == null ? "" : extensionId;
            message = message == null ? "" : message;
        }
    }

    /** Empty report for a registry that has no extensions and no failures. */
    public static ExtensionReport empty()
    {
        return new ExtensionReport(List.of(), 0, List.of(), false);
    }

    /** Number of healthy extensions (device models plus property providers). */
    public int loadedExtensions()
    {
        return loadedDeviceModels.size() + loadedPropertyProviders;
    }

    public boolean hasFailures()
    {
        return !failures.isEmpty() || truncated;
    }
}
