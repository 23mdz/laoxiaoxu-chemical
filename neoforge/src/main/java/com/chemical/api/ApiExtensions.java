package com.chemical.api;

import com.chemical.core.species.SpeciesApi.PropertyProvider;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.regex.Pattern;

/**
 * Registry and query facade for the public extension points.
 *
 * <p>The facade is Minecraft free and works in plain JUnit as well as in the
 * game. It owns exactly two extension kinds:</p>
 * <ul>
 *   <li>{@link DeviceModelProvider SPIs} - device computation models, looked up
 *       by stable model id and turned into a flowsheet
 *       {@code com.chemical.core.flowsheet.FlowsheetApi.FlowDevice};</li>
 *   <li>{@link PropertyProvider property providers} - species property values
 *       consumed through {@link #property(SpeciesId, String, double, double)}.</li>
 * </ul>
 *
 * <h2>Loading</h2>
 * On first class initialization the registry runs {@link #reload()} once, so
 * providers declared in
 * {@code META-INF/services/com.chemical.api.DeviceModelProvider} and
 * {@code META-INF/services/com.chemical.core.species.SpeciesApi$PropertyProvider}
 * are available without an explicit call. {@link #reload()} and
 * {@link #reload(ClassLoader)} replace the discovered state with a fresh scan.
 * {@link #reset()} clears discovered and manually registered extensions; it is
 * intended for tests and for a "disable all extensions" mode. Both operations
 * are idempotent.
 *
 * <p>Chemical's own service-free device models are separate from the add-on
 * extension table: they are always registered under {@code chemical.*}
 * (see {@link #builtinDeviceModelIds()}) and survive {@link #reset()} and
 * {@link #reload()}. Queries such as {@link #deviceModel(String)} and
 * {@link #deviceModelIds()} include both built-in and add-on models; the
 * {@link ExtensionReport} also lists both. Add-on providers may not claim a
 * built-in model id.</p>
 *
 * <h2>Failure isolation and bounded reports</h2>
 * Loading and querying never throw because of a broken extension: a provider
 * that has a blank/duplicate id, cannot be instantiated, throws from
 * {@link PropertyProvider#property} or returns a non-finite value is skipped
 * and recorded in {@link ExtensionReport}. The report retains at most
 * {@link ExtensionReport#MAX_FAILURES} entries and then sets
 * {@link ExtensionReport#truncated()}. A manual registration with an invalid
 * id throws {@link IllegalArgumentException} immediately, because that is a
 * programming error in the caller, not a classpath accident.
 *
 * <h2>Thread model</h2>
 * Every public method is safe for concurrent use. Registry mutations are
 * serialized on one internal lock; {@link #property} snapshots the provider
 * list and then invokes providers on the calling thread without holding the
 * lock, so a slow provider only blocks its own query. Provider implementations
 * must be thread-safe if the registry can be queried from several threads.
 */
public final class ApiExtensions
{
    private static final Pattern MODEL_ID_PATTERN = Pattern.compile("[a-z][a-z0-9_.-]{0,63}");
    private static final int MAX_FAILURE_MESSAGE_LENGTH = 512;

    private static final Object LOCK = new Object();
    private static final Map<String, DeviceModelProvider> BUILTIN_MODELS =
            BuiltinDeviceModels.providers();
    private static final Map<String, DeviceModelProvider> DEVICE_MODELS = new LinkedHashMap<>();
    private static final List<PropertyProvider> PROPERTY_PROVIDERS = new ArrayList<>();
    private static final List<ExtensionReport.Failure> FAILURES = new ArrayList<>();
    private static boolean failuresTruncated;

    static
    {
        reload();
    }

    private ApiExtensions()
    {
    }

    // ------------------------------------------------------------- loading --

    /**
     * Replaces the registry with a fresh ServiceLoader scan using the current
     * thread context class loader (falling back to the class loader that loaded
     * {@code ApiExtensions} when the context class loader is {@code null}).
     *
     * @return the report of the new registry state
     */
    public static ExtensionReport reload()
    {
        return reload(defaultClassLoader());
    }

    /**
     * Replaces the registry with a fresh ServiceLoader scan using the supplied
     * class loader.
     *
     * @param classLoader class loader used to discover extensions
     * @return the report of the new registry state
     * @throws NullPointerException when {@code classLoader} is {@code null}
     */
    public static ExtensionReport reload(ClassLoader classLoader)
    {
        Objects.requireNonNull(classLoader, "classLoader");
        synchronized (LOCK)
        {
            clearLocked();
            discoverDeviceModelsLocked(classLoader);
            discoverPropertyProvidersLocked(classLoader);
            return reportLocked();
        }
    }

    /**
     * Clears every discovered and manually registered extension, including the
     * failure report. The next {@link #reload()} (or {@link #reload(ClassLoader)})
     * discovers classpath extensions again. Repeated calls are no-ops.
     */
    public static void reset()
    {
        synchronized (LOCK)
        {
            clearLocked();
        }
    }

    private static void clearLocked()
    {
        DEVICE_MODELS.clear();
        PROPERTY_PROVIDERS.clear();
        FAILURES.clear();
        failuresTruncated = false;
    }

    private static ClassLoader defaultClassLoader()
    {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        return context != null ? context : ApiExtensions.class.getClassLoader();
    }

    private static void discoverDeviceModelsLocked(ClassLoader classLoader)
    {
        Iterator<DeviceModelProvider> iterator;
        try
        {
            iterator = ServiceLoader.load(DeviceModelProvider.class, classLoader).iterator();
        }
        catch (ServiceConfigurationError error)
        {
            recordFailureLocked("device-model", "<services>", describe(error));
            return;
        }
        while (true)
        {
            DeviceModelProvider provider;
            try
            {
                if (!iterator.hasNext()) return;
                provider = iterator.next();
            }
            catch (ServiceConfigurationError error)
            {
                recordFailureLocked("device-model", "<services>", describe(error));
                return;
            }
            if (provider == null)
            {
                recordFailureLocked("device-model", "<null>", "ServiceLoader returned a null provider");
                continue;
            }
            String modelId;
            try
            {
                modelId = requireModelId(provider.modelId());
            }
            catch (RuntimeException error)
            {
                recordFailureLocked("device-model", providerName(provider),
                        "invalid model id: " + describe(error));
                continue;
            }
            if (BUILTIN_MODELS.containsKey(modelId)
                    || DEVICE_MODELS.putIfAbsent(modelId, provider) != null)
            {
                recordFailureLocked("device-model", modelId,
                        "duplicate model id ignored; the first registration wins");
            }
        }
    }

    private static void discoverPropertyProvidersLocked(ClassLoader classLoader)
    {
        Iterator<PropertyProvider> iterator;
        try
        {
            iterator = ServiceLoader.load(PropertyProvider.class, classLoader).iterator();
        }
        catch (ServiceConfigurationError error)
        {
            recordFailureLocked("property-provider", "<services>", describe(error));
            return;
        }
        while (true)
        {
            PropertyProvider provider;
            try
            {
                if (!iterator.hasNext()) return;
                provider = iterator.next();
            }
            catch (ServiceConfigurationError error)
            {
                recordFailureLocked("property-provider", "<services>", describe(error));
                return;
            }
            if (provider == null)
            {
                recordFailureLocked("property-provider", "<null>",
                        "ServiceLoader returned a null provider");
                continue;
            }
            PROPERTY_PROVIDERS.add(provider);
        }
    }

    // -------------------------------------------------------- registration --

    /**
     * Registers one device model provider by its own
     * {@link DeviceModelProvider#modelId() model id}.
     *
     * <p>Manual registration is intended for add-ons that cannot ship a
     * ServiceLoader file (for example unit tests or scripted setup). Calling
     * this again with the same id is rejected: the first registration wins and
     * the duplicate is recorded in the failure report.</p>
     *
     * @param provider provider to register
     * @return {@code true} when the provider was registered, {@code false} for
     *         a duplicate id
     * @throws IllegalArgumentException when the provider is {@code null}, its
     *                                  id is blank/invalid, or {@code modelId()}
     *                                  itself throws
     */
    public static boolean registerDeviceModel(DeviceModelProvider provider)
    {
        if (provider == null)
            throw new IllegalArgumentException("device model provider must not be null");
        String modelId;
        try
        {
            modelId = requireModelId(provider.modelId());
        }
        catch (RuntimeException error)
        {
            throw new IllegalArgumentException("invalid device model id: " + describe(error), error);
        }
        synchronized (LOCK)
        {
            if (BUILTIN_MODELS.containsKey(modelId))
            {
                recordFailureLocked("device-model", modelId,
                        "model id is reserved to a built-in Chemical device model");
                return false;
            }
            if (DEVICE_MODELS.containsKey(modelId))
            {
                recordFailureLocked("device-model", modelId,
                        "duplicate model id ignored; the first registration wins");
                return false;
            }
            DEVICE_MODELS.put(modelId, provider);
            return true;
        }
    }

    /**
     * Registers a species property provider. Several providers may be
     * registered; they are queried in registration order and the first present
     * finite value wins.
     *
     * @param provider provider to register
     * @throws IllegalArgumentException when {@code provider} is {@code null}
     */
    public static void registerPropertyProvider(PropertyProvider provider)
    {
        if (provider == null)
            throw new IllegalArgumentException("property provider must not be null");
        synchronized (LOCK)
        {
            PROPERTY_PROVIDERS.add(provider);
        }
    }

    // -------------------------------------------------------------- queries --

    /**
     * Looks up a registered device model provider.
     *
     * @param modelId model id, matched after trim/lower-case
     * @return the provider, or empty when no such model is registered
     * @throws IllegalArgumentException when the id is {@code null}, blank or
     *                                  does not match {@code [a-z][a-z0-9_.-]{0,63}}
     */
    public static Optional<DeviceModelProvider> deviceModel(String modelId)
    {
        String normalized = requireModelId(modelId);
        synchronized (LOCK)
        {
            return Optional.ofNullable(lookupDeviceModelLocked(normalized));
        }
    }

    /** Registered model ids in registration order; immutable. */
    public static List<String> deviceModelIds()
    {
        synchronized (LOCK)
        {
            return List.copyOf(deviceModelIdsLocked());
        }
    }

    /** Registered device model providers in registration order; immutable. */
    public static List<DeviceModelProvider> deviceModelProviders()
    {
        synchronized (LOCK)
        {
            List<DeviceModelProvider> providers = new ArrayList<>(BUILTIN_MODELS.values());
            providers.addAll(DEVICE_MODELS.values());
            return List.copyOf(providers);
        }
    }

    /**
     * Built-in model ids ({@code chemical.*}) in declared order; immutable.
     * Built-ins are always available and are not removed by {@link #reset()}.
     */
    public static List<String> builtinDeviceModelIds()
    {
        return List.copyOf(BUILTIN_MODELS.keySet());
    }

    /** Built-in model providers in declared order; immutable. */
    public static List<DeviceModelProvider> builtinDeviceModelProviders()
    {
        return List.copyOf(BUILTIN_MODELS.values());
    }

    /**
     * Looks up one built-in model by id.
     *
     * @param modelId model id, matched after trim/lower-case
     * @return the built-in provider, or empty when the id is not built in
     * @throws IllegalArgumentException for a null/blank/malformed id
     */
    public static Optional<DeviceModelProvider> builtinDeviceModel(String modelId)
    {
        String normalized = requireModelId(modelId);
        return Optional.ofNullable(BUILTIN_MODELS.get(normalized));
    }

    /**
     * Resolves the model declared by a device type through
     * {@link DeviceSpi#modelId()}.
     *
     * <p>This is the query-time half of the device/model association: the id
     * grammar and the owner/namespace rule are checked here as well as at
     * device registration time.</p>
     *
     * @param device registered or unregistered device type
     * @return the provider, or empty when the device type declares no model
     * @throws IllegalArgumentException for an invalid declared model id
     */
    public static Optional<DeviceModelProvider> deviceModelFor(DeviceSpi device)
    {
        if (device == null)
            throw new IllegalArgumentException("device must not be null");
        String modelId = device.modelId();
        if (modelId == null)
            return Optional.empty();
        String normalized = ApiChecks.requireDeviceModelId(modelId, device.id(), device.owner());
        synchronized (LOCK)
        {
            return Optional.ofNullable(lookupDeviceModelLocked(normalized));
        }
    }

    /**
     * Resolves the model declared by a device type or fails with a locatable
     * contract error. Use this when a device type must be backed by a model
     * (for example before creating the device's flowsheet node).
     *
     * @throws ApiContractException {@code UNKNOWN_ID} when the device declares
     *                              no model or its model is not registered
     */
    public static DeviceModelProvider requireDeviceModel(DeviceSpi device)
    {
        if (device == null)
            throw new IllegalArgumentException("device must not be null");
        String modelId = device.modelId();
        if (modelId == null)
            throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                    device.id(), "device.modelId",
                    "device type '" + device.id() + "' declares no device model",
                    "override modelId() with a registered model or use deviceModelFor(...)");
        String normalized = ApiChecks.requireDeviceModelId(modelId, device.id(), device.owner());
        synchronized (LOCK)
        {
            DeviceModelProvider provider = lookupDeviceModelLocked(normalized);
            if (provider == null)
                throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                        normalized, "device.modelId",
                        "no device model provider is registered for '" + normalized + "'",
                        "register the model provider before using the device type");
            return provider;
        }
    }

    /** Registered property providers in registration order; immutable. */
    public static List<PropertyProvider> propertyProviders()
    {
        synchronized (LOCK)
        {
            return List.copyOf(PROPERTY_PROVIDERS);
        }
    }

    /**
     * Queries every registered property provider for one species property.
     *
     * <p>Providers are asked in registration order and the first present finite
     * value is returned. A provider that throws or returns a non-finite value
     * is isolated: the failure is recorded in {@link #report()} and the search
     * continues with the next provider. When no provider knows the property the
     * result is empty - absence means "unknown", never a fabricated value.</p>
     *
     * @param species      species identity, never {@code null}
     * @param propertyName property name (for example {@code heat_capacity});
     *                     case-sensitive, must not be blank
     * @param temperatureK temperature in kelvin, finite and above absolute zero
     * @param pressurePa   pressure in pascal, finite and non-negative
     * @return the first value, or empty when no provider knows it
     * @throws IllegalArgumentException for a {@code null} species or invalid
     *                                  property/temperature/pressure argument
     */
    public static OptionalDouble property(SpeciesId species, String propertyName,
                                          double temperatureK, double pressurePa)
    {
        if (species == null)
            throw new IllegalArgumentException("species must not be null");
        String name = propertyName == null ? "" : propertyName.trim();
        if (name.isEmpty())
            throw new IllegalArgumentException("property name must not be blank");
        if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
            throw new IllegalArgumentException("temperatureK must be finite and > 0: " + temperatureK);
        if (!Double.isFinite(pressurePa) || pressurePa < 0.0)
            throw new IllegalArgumentException("pressurePa must be finite and >= 0: " + pressurePa);

        List<PropertyProvider> providers;
        synchronized (LOCK)
        {
            providers = List.copyOf(PROPERTY_PROVIDERS);
        }
        for (PropertyProvider provider : providers)
        {
            OptionalDouble value;
            try
            {
                value = provider.property(species, name, temperatureK, pressurePa);
            }
            catch (RuntimeException error)
            {
                recordFailure("property-provider", providerName(provider),
                        "property('" + name + "') threw " + describe(error));
                continue;
            }
            if (value == null)
            {
                recordFailure("property-provider", providerName(provider),
                        "property('" + name + "') returned null instead of OptionalDouble");
                continue;
            }
            if (value.isEmpty())
                continue;
            double number = value.getAsDouble();
            if (!Double.isFinite(number))
            {
                recordFailure("property-provider", providerName(provider),
                        "property('" + name + "') returned a non-finite value: " + number);
                continue;
            }
            return value;
        }
        return OptionalDouble.empty();
    }

    /** Snapshot of the current registry state and failure report. */
    public static ExtensionReport report()
    {
        synchronized (LOCK)
        {
            return reportLocked();
        }
    }

    // -------------------------------------------------------------- helpers --

    private static ExtensionReport reportLocked()
    {
        return new ExtensionReport(List.copyOf(deviceModelIdsLocked()),
                PROPERTY_PROVIDERS.size(), List.copyOf(FAILURES), failuresTruncated);
    }

    private static List<String> deviceModelIdsLocked()
    {
        List<String> ids = new ArrayList<>(BUILTIN_MODELS.keySet());
        ids.addAll(DEVICE_MODELS.keySet());
        return ids;
    }

    private static DeviceModelProvider lookupDeviceModelLocked(String modelId)
    {
        DeviceModelProvider provider = DEVICE_MODELS.get(modelId);
        return provider != null ? provider : BUILTIN_MODELS.get(modelId);
    }

    private static String requireModelId(String modelId)
    {
        if (modelId == null)
            throw new IllegalArgumentException("model id must not be null");
        String normalized = modelId.trim().toLowerCase(Locale.ROOT);
        if (!MODEL_ID_PATTERN.matcher(normalized).matches())
            throw new IllegalArgumentException(
                    "model id must match [a-z][a-z0-9_.-]{0,63}: '" + modelId + "'");
        return normalized;
    }

    private static void recordFailure(String extensionType, String extensionId, String message)
    {
        synchronized (LOCK)
        {
            recordFailureLocked(extensionType, extensionId, message);
        }
    }

    private static void recordFailureLocked(String extensionType, String extensionId, String message)
    {
        if (FAILURES.size() >= ExtensionReport.MAX_FAILURES)
        {
            failuresTruncated = true;
            return;
        }
        String bounded = message == null ? "" : message;
        if (bounded.length() > MAX_FAILURE_MESSAGE_LENGTH)
            bounded = bounded.substring(0, MAX_FAILURE_MESSAGE_LENGTH) + "...";
        FAILURES.add(new ExtensionReport.Failure(extensionType, extensionId, bounded));
    }

    private static String providerName(Object provider)
    {
        return provider.getClass().getName();
    }

    private static String describe(Throwable error)
    {
        if (error == null) return "<unknown>";
        String message = error.getMessage();
        return message == null || message.isBlank()
                ? error.getClass().getName()
                : error.getClass().getName() + ": " + message;
    }
}
