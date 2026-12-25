package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceSpi;
import com.chemical.api.NamespacedId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Two-phase registry for world devices.
 *
 * <h2>Declaration</h2>
 * {@link #declare(WorldDeviceSpi)} runs before the Forge registries freeze.
 * It validates the id grammar, that the owner is the id namespace, that the
 * owner is not a reserved namespace ({@code chemical}, {@code minecraft},
 * {@code forge}, {@code config}, {@code neoforge}, {@code fml}), the protocol
 * version, the resource namespaces, the optional pure device-type binding and
 * every action codec. Duplicate device ids and duplicate block/item/block
 * entity/menu claims reject the later declaration; the first declaration is
 * never overwritten. Validation happens before any table is modified, so a
 * rejected declaration leaves no partial state.
 *
 * <h2>Binding</h2>
 * {@link #bind(WorldDeviceBindingProbe)} runs after the Forge registries
 * freeze and before any world tick. It resolves each declared resource through
 * the probe, checks the block/block-entity relation, validates the bound pure
 * {@link DeviceSpi} type and its model, and re-validates the action codecs.
 * A failing device is marked {@link State#UNAVAILABLE} with a bounded
 * {@link BindFailure} and message; every other device is still bound. A probe
 * exception only affects the device being evaluated. This class never
 * registers or claims a Forge registry object and never touches the world.
 *
 * <p>All methods are safe for concurrent use and return immutable snapshots.
 * The binding probe is pure Java; this class has no Minecraft/Forge import so
 * the ownership and failure-isolation rules run in plain JUnit.</p>
 *
 * @see WorldDeviceSpi
 * @see WorldDeviceBindingProbe
 */
public final class WorldDeviceRegistry
{
    /** Lifecycle states owned by P4a; world tick states belong to P4b. */
    public enum State
    {
        DECLARED,
        BOUND,
        UNAVAILABLE
    }

    /** Stable reason codes for a device that failed binding. */
    public enum BindFailure
    {
        OWNER_NOT_LOADED,
        MISSING_BLOCK,
        MISSING_ITEM,
        MISSING_BLOCK_ENTITY_TYPE,
        MISSING_MENU,
        BLOCK_ENTITY_TYPE_MISMATCH,
        UNKNOWN_DEVICE_TYPE,
        DEVICE_TYPE_OWNER_MISMATCH,
        MISSING_DEVICE_MODEL,
        INVALID_DEVICE_MODEL,
        INVALID_ACTION_CODEC,
        PROBE_FAILURE
    }

    /**
     * One immutable diagnostic view of a declared device.
     *
     * @param id             validated device id
     * @param device         the declared descriptor
     * @param state          current lifecycle state
     * @param failure        binding failure code, or {@code null} when bound
     * @param failureMessage bounded human-readable failure detail
     */
    public record Entry(NamespacedId id, WorldDeviceSpi device, State state,
                        BindFailure failure, String failureMessage)
    {
        public Entry
        {
            failureMessage = failureMessage == null ? ""
                    : WorldDeviceValidation.bounded(failureMessage);
        }

        /** True when the device is bound and usable. */
        public boolean bound()
        {
            return state == State.BOUND;
        }
    }

    /**
     * Result of one binding pass.
     *
     * @param bound       number of devices now bound
     * @param unavailable number of devices marked unavailable
     * @param entries     per-device state in declaration order
     */
    public record BindReport(int bound, int unavailable, List<Entry> entries)
    {
        public BindReport
        {
            entries = List.copyOf(entries);
        }

        /** True when every declared device bound. */
        public boolean allBound()
        {
            return unavailable == 0;
        }
    }

    private final Map<NamespacedId, Registration> registrations = new LinkedHashMap<>();
    private final Map<NamespacedId, NamespacedId> blockClaims = new LinkedHashMap<>();
    private final Map<NamespacedId, NamespacedId> itemClaims = new LinkedHashMap<>();
    private final Map<NamespacedId, NamespacedId> blockEntityTypeClaims = new LinkedHashMap<>();
    private final Map<NamespacedId, NamespacedId> menuClaims = new LinkedHashMap<>();

    /**
     * Declares one world device (declaration phase).
     *
     * @return the same instance
     * @throws ApiContractException {@code INVALID_DEFINITION}, {@code INVALID_ID},
     *                              {@code INVALID_OWNER}, {@code INVALID_VERSION}
     *                              or {@code DUPLICATE_ID}
     */
    public synchronized WorldDeviceSpi declare(WorldDeviceSpi device)
    {
        if (device == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "world_device", "device must not be null",
                    "pass a WorldDeviceSpi.Descriptor");
        }
        String idText;
        String owner;
        int protocol;
        String deviceTypeId;
        WorldDeviceResources resources;
        List<WorldDeviceActionCodec<?>> actions;
        try
        {
            idText = device.id();
            owner = device.owner();
            protocol = device.protocolVersion();
            deviceTypeId = device.deviceTypeId();
            resources = device.resources();
            actions = device.actions();
        }
        catch (RuntimeException error)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    String.valueOf(device), "world_device",
                    "device accessor threw " + describe(error),
                    "make the descriptor accessors side-effect free and non-null");
        }
        NamespacedId id = WorldDeviceValidation.requireDeclaration(idText, owner, protocol,
                deviceTypeId, resources);
        WorldDeviceValidation.Actions validatedActions =
                WorldDeviceValidation.requireActions(owner, actions);
        Registration existing = registrations.get(id);
        if (existing != null)
        {
            throw new ApiContractException(ApiContractException.Code.DUPLICATE_ID,
                    id.toString(), "world_device.id",
                    "world device '" + id + "' is already declared by owner '"
                            + existing.owner + "'; declarations never overwrite",
                    "choose a new id or reuse the declared world device");
        }
        requireUnclaimed(blockClaims, resources.block(), id, "world_device.resource.block");
        requireUnclaimed(itemClaims, resources.item(), id, "world_device.resource.item");
        requireUnclaimed(blockEntityTypeClaims, resources.blockEntityType(), id,
                "world_device.resource.blockEntityType");
        requireUnclaimed(menuClaims, resources.menu(), id, "world_device.resource.menu");

        Registration registration = new Registration(device, id, owner, deviceTypeId,
                resources, validatedActions);
        registrations.put(id, registration);
        blockClaims.put(resources.block(), id);
        if (resources.item() != null)
        {
            itemClaims.put(resources.item(), id);
        }
        if (resources.menu() != null)
        {
            menuClaims.put(resources.menu(), id);
        }
        blockEntityTypeClaims.put(resources.blockEntityType(), id);
        return device;
    }

    /**
     * Binds every declared device against a read-only probe (binding phase).
     *
     * <p>This method never throws because of one device: a missing resource,
     * an invalid relation, an unregistered pure device type/model, an invalid
     * action codec or a probe exception marks only that device unavailable.
     * Calling it again re-evaluates every declared device.</p>
     *
     * @param probe read-only registry probe, never {@code null}
     * @return counts and per-device states
     */
    public synchronized BindReport bind(WorldDeviceBindingProbe probe)
    {
        if (probe == null)
        {
            throw new IllegalArgumentException("probe must not be null");
        }
        List<Entry> entries = new ArrayList<>();
        int bound = 0;
        int unavailable = 0;
        for (Registration registration : registrations.values())
        {
            Failure failure;
            try
            {
                failure = evaluate(registration, probe);
            }
            catch (RuntimeException error)
            {
                failure = new Failure(BindFailure.PROBE_FAILURE,
                        "binding probe threw " + describe(error));
            }
            if (failure == null)
            {
                registration.state = State.BOUND;
                registration.failure = null;
                registration.failureMessage = "";
                bound++;
            }
            else
            {
                registration.state = State.UNAVAILABLE;
                registration.failure = failure.kind();
                registration.failureMessage =
                        WorldDeviceValidation.bounded(failure.message());
                unavailable++;
            }
            entries.add(registration.entry());
        }
        return new BindReport(bound, unavailable, entries);
    }

    private static Failure evaluate(Registration registration, WorldDeviceBindingProbe probe)
    {
        String owner = registration.owner;
        WorldDeviceResources resources = registration.resources;
        if (!probe.ownerLoaded(owner))
        {
            return new Failure(BindFailure.OWNER_NOT_LOADED,
                    "owner mod '" + owner + "' is not loaded");
        }
        if (!probe.blockExists(resources.block()))
        {
            return new Failure(BindFailure.MISSING_BLOCK,
                    "block '" + resources.block() + "' is not registered");
        }
        if (!probe.blockEntityTypeExists(resources.blockEntityType()))
        {
            return new Failure(BindFailure.MISSING_BLOCK_ENTITY_TYPE,
                    "block entity type '" + resources.blockEntityType()
                            + "' is not registered");
        }
        if (resources.item() != null && !probe.itemExists(resources.item()))
        {
            return new Failure(BindFailure.MISSING_ITEM,
                    "item '" + resources.item() + "' is not registered");
        }
        if (resources.menu() != null && !probe.menuTypeExists(resources.menu()))
        {
            return new Failure(BindFailure.MISSING_MENU,
                    "menu type '" + resources.menu() + "' is not registered");
        }
        if (!probe.blockEntityTypeSupportsBlock(resources.blockEntityType(),
                resources.block()))
        {
            return new Failure(BindFailure.BLOCK_ENTITY_TYPE_MISMATCH,
                    "block entity type '" + resources.blockEntityType()
                            + "' is not valid for block '" + resources.block() + "'");
        }
        try
        {
            WorldDeviceValidation.requireActions(owner, registration.device.actions());
        }
        catch (RuntimeException error)
        {
            return new Failure(BindFailure.INVALID_ACTION_CODEC,
                    "action codecs are invalid at binding time: " + describe(error));
        }
        if (registration.deviceTypeId == null)
        {
            return null;
        }
        NamespacedId typeId;
        try
        {
            typeId = NamespacedId.parse(registration.deviceTypeId);
        }
        catch (RuntimeException error)
        {
            return new Failure(BindFailure.UNKNOWN_DEVICE_TYPE,
                    "device type id '" + registration.deviceTypeId + "' is invalid");
        }
        Optional<DeviceSpi> found = ChemicalApi.devices().find(typeId);
        if (found.isEmpty())
        {
            return new Failure(BindFailure.UNKNOWN_DEVICE_TYPE,
                    "pure device type '" + typeId + "' is not registered");
        }
        DeviceSpi pure = found.get();
        if (!owner.equals(pure.owner()))
        {
            return new Failure(BindFailure.DEVICE_TYPE_OWNER_MISMATCH,
                    "pure device type '" + typeId + "' is owned by '" + pure.owner()
                            + "', expected '" + owner + "'");
        }
        if (pure.modelId() != null)
        {
            Optional<?> model;
            try
            {
                model = ApiExtensions.deviceModelFor(pure);
            }
            catch (RuntimeException error)
            {
                return new Failure(BindFailure.INVALID_DEVICE_MODEL,
                        "pure device type '" + typeId + "' declares an invalid model: "
                                + describe(error));
            }
            if (model.isEmpty())
            {
                return new Failure(BindFailure.MISSING_DEVICE_MODEL,
                        "pure device type '" + typeId + "' declares model '"
                                + pure.modelId() + "' which is not registered");
            }
        }
        return null;
    }

    private static void requireUnclaimed(Map<NamespacedId, NamespacedId> claims,
                                         NamespacedId resource, NamespacedId deviceId,
                                         String field)
    {
        if (resource == null)
        {
            return;
        }
        NamespacedId claimedBy = claims.get(resource);
        if (claimedBy != null)
        {
            throw new ApiContractException(ApiContractException.Code.DUPLICATE_ID,
                    resource.toString(), field,
                    "resource '" + resource + "' is already declared by world device '"
                            + claimedBy + "'; the later declaration is rejected",
                    "register a distinct key under your own mod id");
        }
    }

    private static String describe(RuntimeException error)
    {
        String message = error.getMessage();
        String detail = message == null ? "" : ": " + message;
        return WorldDeviceValidation.bounded(error.getClass().getSimpleName() + detail);
    }

    /** Declared device by id, or empty when unknown. */
    public synchronized Optional<WorldDeviceSpi> find(NamespacedId id)
    {
        Registration registration = id == null ? null : registrations.get(id);
        return Optional.ofNullable(registration == null ? null : registration.device);
    }

    /**
     * Declared device by id.
     *
     * @throws ApiContractException {@code UNKNOWN_ID} when absent
     */
    public synchronized WorldDeviceSpi require(NamespacedId id)
    {
        return requireRegistration(id).device;
    }

    /** Diagnostic entry by id, or empty when unknown. */
    public synchronized Optional<Entry> entry(NamespacedId id)
    {
        Registration registration = id == null ? null : registrations.get(id);
        return Optional.ofNullable(registration == null ? null : registration.entry());
    }

    /**
     * Current state by id.
     *
     * @throws ApiContractException {@code UNKNOWN_ID} when absent
     */
    public synchronized State stateOf(NamespacedId id)
    {
        return requireRegistration(id).state;
    }

    /** Binding failure of a device, or empty when bound or not failed. */
    public synchronized Optional<BindFailure> failureOf(NamespacedId id)
    {
        Registration registration = id == null ? null : registrations.get(id);
        if (registration == null || registration.state != State.UNAVAILABLE)
        {
            return Optional.empty();
        }
        return Optional.ofNullable(registration.failure);
    }

    /** Declared devices in declaration order; immutable. */
    public synchronized List<WorldDeviceSpi> all()
    {
        List<WorldDeviceSpi> result = new ArrayList<>();
        for (Registration registration : registrations.values())
        {
            result.add(registration.device);
        }
        return List.copyOf(result);
    }

    /** Declared ids in declaration order; immutable. */
    public synchronized List<NamespacedId> ids()
    {
        return List.copyOf(registrations.keySet());
    }

    /** Number of declared devices. */
    public synchronized int size()
    {
        return registrations.size();
    }

    /** Action codec of one device, or empty when unknown. */
    public synchronized Optional<WorldDeviceActionCodec<?>> findAction(NamespacedId deviceId,
                                                                       NamespacedId actionId)
    {
        Registration registration = deviceId == null ? null : registrations.get(deviceId);
        if (registration == null || actionId == null)
        {
            return Optional.empty();
        }
        return Optional.ofNullable(registration.actionIndex.get(actionId));
    }

    /**
     * Action codec of one device.
     *
     * @throws ApiContractException {@code UNKNOWN_ID} when the device or action
     *                              is not declared
     */
    public synchronized WorldDeviceActionCodec<?> requireAction(NamespacedId deviceId,
                                                                NamespacedId actionId)
    {
        Registration registration = deviceId == null ? null : registrations.get(deviceId);
        if (registration == null)
        {
            throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                    String.valueOf(deviceId), "world_device.action",
                    "world device is not declared",
                    "declare the world device before dispatching actions to it");
        }
        WorldDeviceActionCodec<?> codec =
                actionId == null ? null : registration.actionIndex.get(actionId);
        if (codec == null)
        {
            throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                    String.valueOf(actionId), "world_device.action",
                    "action is not declared by world device '" + deviceId + "'",
                    "use an action id registered for this device owner");
        }
        return codec;
    }

    /**
     * Codec for one validated action envelope.
     *
     * <p>The envelope already guarantees ownership and the platform 8 KiB
     * ceiling. This method additionally checks the declared codec version and
     * the codec's own payload limit.</p>
     *
     * @throws ApiContractException {@code UNKNOWN_ID}, {@code INVALID_VERSION}
     *                              or {@code INVALID_DEFINITION}
     */
    public synchronized WorldDeviceActionCodec<?> requireAction(
            WorldDeviceActionEnvelope envelope)
    {
        if (envelope == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "world_device.action", "envelope must not be null",
                    "decode an action envelope before dispatching it");
        }
        WorldDeviceActionCodec<?> codec =
                requireAction(envelope.deviceId(), envelope.actionId());
        int version;
        int maxPayload;
        try
        {
            version = codec.codecVersion();
            maxPayload = codec.maxPayloadBytes();
        }
        catch (RuntimeException error)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    String.valueOf(envelope.actionId()), "world_device.action",
                    "action codec accessor threw " + describe(error),
                    "make codecVersion() and maxPayloadBytes() side-effect free");
        }
        if (version != envelope.payloadCodecVersion())
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                    String.valueOf(envelope.payloadCodecVersion()), "action.payloadCodecVersion",
                    "envelope uses codec version " + envelope.payloadCodecVersion()
                            + " but the registered codec is version " + version,
                    "encode with the codec version registered by the device owner");
        }
        if (maxPayload < 1 || maxPayload > WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    String.valueOf(maxPayload), "action.maxPayloadBytes",
                    "registered codec payload limit is outside 1.."
                            + WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES,
                    "re-declare the codec with a valid payload limit");
        }
        if (envelope.payloadSize() > maxPayload)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    String.valueOf(envelope.payloadSize()), "action.payload",
                    "payload is " + envelope.payloadSize()
                            + " bytes but the codec accepts at most " + maxPayload,
                    "keep the payload within the codec's declared limit");
        }
        return codec;
    }

    /** Clears every declaration and claim; intended for tests and reload. */
    public synchronized void clear()
    {
        registrations.clear();
        blockClaims.clear();
        itemClaims.clear();
        blockEntityTypeClaims.clear();
        menuClaims.clear();
    }

    private Registration requireRegistration(NamespacedId id)
    {
        Registration registration = id == null ? null : registrations.get(id);
        if (registration == null)
        {
            throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                    String.valueOf(id), "world_device.id",
                    "no world device is declared with this id",
                    "declare the world device before referencing it");
        }
        return registration;
    }

    private record Failure(BindFailure kind, String message)
    {
    }

    private static final class Registration
    {
        private final WorldDeviceSpi device;
        private final NamespacedId id;
        private final String owner;
        private final String deviceTypeId;
        private final WorldDeviceResources resources;
        private final Map<NamespacedId, WorldDeviceActionCodec<?>> actionIndex;
        private State state = State.DECLARED;
        private BindFailure failure;
        private String failureMessage = "";

        private Registration(WorldDeviceSpi device, NamespacedId id, String owner,
                             String deviceTypeId, WorldDeviceResources resources,
                             WorldDeviceValidation.Actions actions)
        {
            this.device = device;
            this.id = id;
            this.owner = owner;
            this.deviceTypeId = deviceTypeId;
            this.resources = resources;
            this.actionIndex = actions.byId();
        }

        private Entry entry()
        {
            return new Entry(id, device, state, failure, failureMessage);
        }
    }
}
