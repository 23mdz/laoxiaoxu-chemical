package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Service provider interface for a third-party <em>device type</em>
 * (task 17-02): its owned id, flow ports, declared capabilities and an
 * optional tick callback.
 *
 * <p>The V17 device contract is deliberately split in two:</p>
 * <ul>
 *   <li>{@link DeviceSpi} (this interface) declares what a device type
 *       <em>is</em>: an owned {@code namespace:path} id, its ports and
 *       capabilities and the per-tick hook. It is Minecraft-free.</li>
 *   <li>{@link DeviceModelProvider} still supplies the flowsheet computation
 *       model ({@code create(deviceId, parameters)} returning a
 *       {@code FlowDevice}). Registering a {@code DeviceSpi} does not register
 *       a model; a full device add-on usually does both.</li>
 * </ul>
 *
 * <h2>Ownership and defaults</h2>
 * <ul>
 *   <li>{@link #id()} must be a {@link NamespacedId} and {@link #owner()} must
 *       equal its namespace; registration fails with {@code INVALID_OWNER}
 *       otherwise. Duplicate ids fail with {@code DUPLICATE_ID} and never
 *       overwrite the first registration.</li>
 *   <li>{@link #ports()} defaults to an empty list, {@link #capabilities()} to
 *       an empty set and {@link #tick(TickContext)} to a no-op. A descriptor
 *       with no behaviour is therefore valid.</li>
 *   <li>Port names must be unique inside one device; ports use the stable
 *       {@link PortSpec} type of the flowsheet contract (LIQUID/GAS/SOLID/
 *       ENERGY/CONTROL, IN/OUT, capacity, valve flag).</li>
 *   <li>Capabilities are lower-case labels such as {@code tick},
 *       {@code heater} or {@code examplepack:controlled}. They describe
 *       behaviour for tooling and other mods; the API does not infer physics
 *       from them.</li>
 *   <li>{@link #tick(TickContext)} must report failures through
 *       {@link DeviceException}, must not retain the context and must be
 *       thread-safe if the device can tick on several threads. The registry
 *       never calls it.</li>
 * </ul>
 *
 * <h2>Device type model association (V17.1)</h2>
 * A device type may declare the computation model that backs it through
 * {@link #modelId()}; the default returns {@code null} (no association). The
 * id uses the {@code DeviceModelProvider} grammar
 * ({@code [a-z][a-z0-9_.-]{0,63}}) and is checked when the device type is
 * constructed/registered and again when it is resolved:
 * <ul>
 *   <li>it must be in the owner's namespace ({@code <owner>.<model>}) or in
 *       the reserved built-in {@code chemical} namespace;</li>
 *   <li>at {@link Registry#register(DeviceSpi)} (and the {@link Descriptor}
 *       constructor) the model must already be registered in
 *       {@link ApiExtensions}, otherwise registration fails with
 *       {@code UNKNOWN_ID}; register model providers first;</li>
 *   <li>{@link ApiExtensions#deviceModelFor(DeviceSpi)} and
 *       {@link ApiExtensions#requireDeviceModel(DeviceSpi)} resolve and
 *       re-validate the declared id at query time.</li>
 * </ul>
 *
 * <h2>Scope of API v1: devices are not blocks</h2>
 * <p>{@code DeviceSpi} is a flowsheet/type contract, not a block, block
 * entity, menu, screen, NBT or world-tick framework. Chemical v1 does not
 * create or register those things for add-ons, and its own runtime does not
 * call {@link #tick(TickContext)}; a third-party device that needs a block or
 * a world tick supplies its own Forge adapter and calls {@code tick}
 * itself. Likewise, research/progression is not part of the v1 API and an
 * add-on stores its own research data. See {@link ChemicalApi} for the
 * complete V17/V17.1 scope statement.</p>
 *
 * <h2>Registration</h2>
 * Registration is explicit through {@link Registry#register(DeviceSpi)} (or
 * the shared registry in {@link ChemicalApi#devices()}). There is no
 * classpath magic here, because a device type must be owned by a namespace;
 * the caller supplies that owner. {@link Descriptor} is the default
 * data-only implementation used by the example pack's {@code devices.json}.
 *
 * @see DeviceModelProvider
 * @see ChemicalApi
 */
public interface DeviceSpi
{
    /**
     * Stable device-type id in {@code namespace:path} form.
     *
     * @return the id, never {@code null}
     */
    String id();

    /**
     * Mod id that owns the id's namespace.
     *
     * @return owner mod id, never {@code null}
     */
    String owner();

    /**
     * Optional id of the {@link DeviceModelProvider} that creates this device
     * type's flowsheet model. The id must match
     * {@code [a-z][a-z0-9_.-]{0,63}}, live in the owner's namespace
     * ({@code <owner>.<model>}) or in the built-in {@code chemical}
     * namespace, and refer to a model registered before the device type.
     *
     * @return the model id, or {@code null} when this device type declares no
     *         associated model
     */
    default String modelId()
    {
        return null;
    }

    /**
     * Flow ports of this device type.
     *
     * @return immutable port list; defaults to empty
     */
    default List<PortSpec> ports()
    {
        return List.of();
    }

    /**
     * Declared capability labels.
     *
     * @return immutable label set; defaults to empty
     */
    default Set<String> capabilities()
    {
        return Set.of();
    }

    /**
     * Per-tick callback. The default does nothing.
     *
     * @param context tick data, never {@code null}
     * @throws DeviceException for a reportable device failure; never throw raw
     *                         runtime exceptions from game code
     */
    default void tick(TickContext context) throws DeviceException
    {
    }

    /**
     * Data passed to one tick.
     *
     * @param deviceId   placed-device id inside its world/flowsheet
     * @param dtSeconds  positive finite time step in seconds
     * @param gameTime   game time in ticks, non-negative
     * @param parameters read-only scalar parameters; values must be finite
     */
    record TickContext(String deviceId, double dtSeconds, long gameTime,
                       Map<String, Double> parameters)
    {
        public TickContext
        {
            if (deviceId == null || deviceId.isBlank())
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        deviceId, "tick.deviceId", "deviceId must not be blank",
                        "pass the placed device id");
            if (!Double.isFinite(dtSeconds) || !(dtSeconds > 0.0))
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        String.valueOf(dtSeconds), "tick.dtSeconds",
                        "dtSeconds must be finite and > 0",
                        "use the elapsed seconds of this tick, e.g. 0.05");
            if (gameTime < 0)
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        String.valueOf(gameTime), "tick.gameTime",
                        "gameTime must be >= 0", "pass the world game time in ticks");
            Map<String, Double> copy = new LinkedHashMap<>();
            if (parameters != null)
                for (Map.Entry<String, Double> entry : parameters.entrySet())
                {
                    if (entry.getKey() == null || entry.getKey().isBlank())
                        throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                                entry.getKey(), "tick.parameters", "parameter key must not be blank",
                                "use a named scalar parameter");
                    if (entry.getValue() == null || !Double.isFinite(entry.getValue()))
                        throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                                entry.getKey(), "tick.parameters." + entry.getKey(),
                                "parameter value must be finite",
                                "pass a finite double or omit the parameter");
                    copy.put(entry.getKey(), entry.getValue());
                }
            parameters = Collections.unmodifiableMap(copy);
        }
    }

    /**
     * Default data-only device type: id, owner, ports, capabilities and an
     * optional associated model id; its tick callback is the inherited no-op.
     *
     * <p>The example pack's {@code devices.json} is parsed into descriptors.
     * A mod that needs a tick callback implements {@link DeviceSpi} directly
     * (see the example class in {@code docs/developers/example-pack/}).</p>
     */
    record Descriptor(String id, String owner, List<PortSpec> ports,
                      Set<String> capabilities, String modelId) implements DeviceSpi
    {
        public Descriptor
        {
            ApiChecks.requireOwnedId(id, owner, "device");
            ports = ApiChecks.copyPorts(ports, "device.ports");
            capabilities = ApiChecks.copyCapabilities(capabilities, "device.capabilities");
            modelId = ApiChecks.requireDeviceModelId(modelId, id, owner);
        }

        /** Descriptor without an associated model. */
        public Descriptor(String id, String owner, List<PortSpec> ports, Set<String> capabilities)
        {
            this(id, owner, ports, capabilities, null);
        }

        /** Descriptor without ports or capabilities. */
        public Descriptor(String id, String owner)
        {
            this(id, owner, List.of(), Set.of(), null);
        }
    }

    /**
     * Registration table for device types.
     *
     * <p>Registrations are validated, owned and duplicate-checked. All methods
     * are safe for concurrent use and return immutable snapshots.</p>
     */
    final class Registry
    {
        private final Map<NamespacedId, DeviceSpi> devices = new LinkedHashMap<>();

        /**
         * Registers one device type.
         *
         * @return the same instance
         * @throws ApiContractException {@code INVALID_OWNER} for a mismatched
         *                              owner, {@code DUPLICATE_ID} for an
         *                              existing id, {@code INVALID_DEFINITION}
         *                              for null/duplicate ports or a null
         *                              capability, {@code INVALID_OWNER}/
         *                              {@code INVALID_DEFINITION} for a model
         *                              id outside the owner's namespace, and
         *                              {@code UNKNOWN_ID} when the declared
         *                              model is not registered yet
         */
        public synchronized DeviceSpi register(DeviceSpi device)
        {
            if (device == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        "<null>", "device", "device must not be null",
                        "pass a DeviceSpi implementation");
            NamespacedId id = ApiChecks.requireOwnedId(device.id(), device.owner(), "device");
            ApiChecks.copyPorts(device.ports(), "device.ports");
            ApiChecks.copyCapabilities(device.capabilities(), "device.capabilities");
            String modelId = ApiChecks.requireDeviceModelId(device.modelId(), id.toString(),
                    device.owner());
            if (modelId != null && ApiExtensions.deviceModel(modelId).isEmpty())
                throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                        modelId, "device.modelId",
                        "device type '" + id + "' declares model '" + modelId
                                + "' but no device model provider is registered",
                        "register the provider with ApiExtensions.registerDeviceModel(...) or"
                                + " ServiceLoader before the device type, or omit modelId()");
            DeviceSpi existing = devices.get(id);
            if (existing != null)
                throw new ApiContractException(ApiContractException.Code.DUPLICATE_ID,
                        id.toString(), "device.id",
                        "already registered by owner '" + existing.owner()
                                + "'; registrations never overwrite",
                        "choose a new id or reuse the registered device type");
            devices.put(id, device);
            return device;
        }

        /**
         * Removes one device type. Only the owning namespace may unregister.
         *
         * @throws ApiContractException {@code UNKNOWN_ID} when absent,
         *                              {@code NOT_OWNED} for another requester
         */
        public synchronized DeviceSpi unregister(NamespacedId id, String requester)
        {
            DeviceSpi existing = require(id);
            if (requester == null || !existing.owner().equals(requester))
                throw new ApiContractException(ApiContractException.Code.NOT_OWNED,
                        id.toString(), "requester",
                        "device is owned by '" + existing.owner() + "' and '" + requester
                                + "' may not remove it",
                        "only '" + existing.owner() + "' may unregister it");
            devices.remove(id);
            return existing;
        }

        /** Registered device type by id, or empty when unknown. */
        public synchronized Optional<DeviceSpi> find(NamespacedId id)
        {
            return Optional.ofNullable(id == null ? null : devices.get(id));
        }

        /**
         * Registered device type by id.
         *
         * @throws ApiContractException {@code UNKNOWN_ID} when absent
         */
        public synchronized DeviceSpi require(NamespacedId id)
        {
            DeviceSpi existing = id == null ? null : devices.get(id);
            if (existing == null)
                throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                        String.valueOf(id), "device.id", "no device type is registered",
                        "register the device type before referencing it");
            return existing;
        }

        /** Registered device types in registration order; immutable. */
        public synchronized List<DeviceSpi> all()
        {
            return List.copyOf(new ArrayList<>(devices.values()));
        }

        /** Registered ids in registration order; immutable. */
        public synchronized List<NamespacedId> ids()
        {
            return List.copyOf(new LinkedHashSet<>(devices.keySet()));
        }

        /** Number of registered device types. */
        public synchronized int size()
        {
            return devices.size();
        }

        /** Clears every device type; intended for tests/reload. */
        public synchronized void clear()
        {
            devices.clear();
        }
    }
}
