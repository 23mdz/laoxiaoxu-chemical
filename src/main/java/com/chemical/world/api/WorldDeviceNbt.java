package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Versioned NBT envelope owned by the platform for a world device block
 * entity.
 *
 * <p>The platform writes the outer key {@value #ENVELOPE_KEY} containing
 * {@code data_version} (platform envelope version, currently
 * {@value #DATA_VERSION}), {@code device_id}, {@code owner}, {@code protocol},
 * {@code runtime_data_version} (the add-on's own payload version) and
 * {@code data} (add-on payload). The add-on only writes {@code data}; it never
 * needs to know the outer keys.</p>
 *
 * <h2>Load rules</h2>
 * <ul>
 *   <li>No envelope and an empty/null tag: {@link LoadStatus#MISSING}.</li>
 *   <li>No envelope but other legacy keys: {@link LoadStatus#LEGACY}; the
 *       platform neither guesses a migration nor modifies the tag.</li>
 *   <li>Future {@code data_version}, a different device/owner or a different
 *       protocol: {@code FUTURE} or {@code MISMATCH}; no payload is returned,
 *       the runtime is not called and {@link #save} refuses to overwrite.
 *       {@link #load(CompoundTag, WorldDeviceSpi, int)} additionally treats a
 *       {@code runtime_data_version} newer than the caller's version as
 *       {@code FUTURE}.</li>
 *   <li>Malformed envelope: {@code MALFORMED}; the original tag is preserved
 *       and never overwritten.</li>
 *   <li>Supported matching envelope: {@code READY}; {@code data} is a deep
 *       copy, so the caller cannot mutate the stored tag without an explicit
 *       {@link #save}.</li>
 * </ul>
 *
 * <h2>Save rules</h2>
 * {@link #save} writes a fresh envelope only into an empty tag. A tag without
 * an envelope that already contains legacy keys is refused
 * ({@code PRESERVED_LEGACY}); an add-on that adopts the SPI supplies its own
 * legacy adapter and calls {@link #adoptLegacy} explicitly. A READY envelope is
 * updated in place only when its {@code runtime_data_version} is not newer than
 * the version being written, keeping unknown envelope fields, all other
 * top-level keys and every key of the {@code data} payload. Future, mismatched
 * or malformed envelopes are preserved byte-for-byte. All non-{@code SAVED}
 * results leave the tag untouched.
 */
public final class WorldDeviceNbt
{
    /** Outer key owned by the platform. */
    public static final String ENVELOPE_KEY = "chemical_world_device";
    /** Current platform envelope version. */
    public static final int DATA_VERSION = 1;
    public static final String DATA_VERSION_KEY = "data_version";
    public static final String DEVICE_ID_KEY = "device_id";
    public static final String OWNER_KEY = "owner";
    public static final String PROTOCOL_KEY = "protocol";
    public static final String RUNTIME_DATA_VERSION_KEY = "runtime_data_version";
    public static final String DATA_KEY = "data";

    /** Result category of {@link #load}. */
    public enum LoadStatus
    {
        /** No tag data at all; a new device may start. */
        MISSING,
        /** No envelope, but the tag already carries legacy data. */
        LEGACY,
        /** Matching, supported envelope; {@code data} is safe to read. */
        READY,
        /** Envelope {@code data_version} is newer than this platform. */
        FUTURE,
        /** Envelope belongs to another device/owner or protocol. */
        MISMATCH,
        /** Envelope is structurally invalid. */
        MALFORMED
    }

    /** Result category of {@link #save} and {@link #adoptLegacy}. */
    public enum SaveStatus
    {
        SAVED,
        ADOPTED,
        PRESERVED_LEGACY,
        PRESERVED_FUTURE,
        PRESERVED_MISMATCH,
        PRESERVED_MALFORMED
    }

    /**
     * Result of one load.
     *
     * @param status             load category
     * @param data               deep copy of payload for {@code READY}, else {@code null}
     * @param runtimeDataVersion add-on payload version, or 0 when unavailable
     * @param reason             bounded diagnostic, empty on success
     */
    public record Loaded(LoadStatus status, CompoundTag data, int runtimeDataVersion,
                         String reason)
    {
        public Loaded
        {
            data = data == null ? null : data.copy();
            reason = reason == null ? "" : WorldDeviceValidation.bounded(reason);
        }

        /** True only for a matching, supported envelope. */
        public boolean ready()
        {
            return status == LoadStatus.READY;
        }
    }

    /**
     * Result of one save; a preserved status means the tag was not changed.
     *
     * @param status save category
     * @param reason bounded diagnostic, empty on success
     */
    public record Saved(SaveStatus status, String reason)
    {
        public Saved
        {
            reason = reason == null ? "" : WorldDeviceValidation.bounded(reason);
        }

        /** True when the envelope was written. */
        public boolean written()
        {
            return status == SaveStatus.SAVED || status == SaveStatus.ADOPTED;
        }
    }

    private WorldDeviceNbt()
    {
    }

    /** True when the tag contains the platform envelope key (any type). */
    public static boolean hasEnvelope(CompoundTag tag)
    {
        return tag != null && tag.contains(ENVELOPE_KEY);
    }

    /**
     * Reads the envelope without modifying the tag.
     *
     * @param tag      block entity tag, may be {@code null}
     * @param expected currently bound world device, never {@code null}
     * @return the load result; only {@link LoadStatus#READY} returns payload data
     */
    public static Loaded load(CompoundTag tag, WorldDeviceSpi expected)
    {
        return readEnvelope(tag, expected);
    }

    /**
     * Reads the envelope and treats a newer {@code runtime_data_version} than
     * the add-on's current payload version as {@link LoadStatus#FUTURE}.
     *
     * <p>An older runtime payload version is still returned as
     * {@code READY}: migrating an old add-on payload is the add-on's job, not
     * the platform's. This overload is the one the P4b runtime should use so a
     * newer save is never misread or overwritten by an older runtime.</p>
     *
     * @param currentRuntimeDataVersion add-on payload version currently understood
     */
    public static Loaded load(CompoundTag tag, WorldDeviceSpi expected,
                              int currentRuntimeDataVersion)
    {
        Loaded loaded = readEnvelope(tag, expected);
        if (loaded.status() == LoadStatus.READY
                && loaded.runtimeDataVersion() > currentRuntimeDataVersion)
        {
            return new Loaded(LoadStatus.FUTURE, null, loaded.runtimeDataVersion(),
                    "envelope runtime_data_version " + loaded.runtimeDataVersion()
                            + " is newer than current " + currentRuntimeDataVersion);
        }
        return loaded;
    }

    private static Loaded readEnvelope(CompoundTag tag, WorldDeviceSpi expected)
    {
        requireDevice(expected);
        if (tag == null || tag.isEmpty())
        {
            return new Loaded(LoadStatus.MISSING, null, 0, "no device data");
        }
        if (!tag.contains(ENVELOPE_KEY))
        {
            return new Loaded(LoadStatus.LEGACY, null, 0,
                    "no device envelope; legacy data is left untouched");
        }
        if (!tag.contains(ENVELOPE_KEY, Tag.TAG_COMPOUND))
        {
            return malformed("device envelope is not a compound tag");
        }
        CompoundTag envelope = tag.getCompound(ENVELOPE_KEY);
        if (!envelope.contains(DATA_VERSION_KEY, Tag.TAG_INT))
        {
            return malformed("device envelope has no integer data_version");
        }
        int version = envelope.getInt(DATA_VERSION_KEY);
        if (version > DATA_VERSION)
        {
            return new Loaded(LoadStatus.FUTURE, null, 0,
                    "envelope data_version " + version + " is newer than supported "
                            + DATA_VERSION);
        }
        if (version < 1)
        {
            return malformed("envelope data_version " + version + " is not supported");
        }
        if (!envelope.contains(DEVICE_ID_KEY, Tag.TAG_STRING)
                || !envelope.contains(OWNER_KEY, Tag.TAG_STRING)
                || !envelope.contains(PROTOCOL_KEY, Tag.TAG_INT)
                || !envelope.contains(RUNTIME_DATA_VERSION_KEY, Tag.TAG_INT))
        {
            return malformed("device envelope is missing an identifier or version field");
        }
        String deviceId = envelope.getString(DEVICE_ID_KEY);
        String owner = envelope.getString(OWNER_KEY);
        int protocol = envelope.getInt(PROTOCOL_KEY);
        int runtimeVersion = envelope.getInt(RUNTIME_DATA_VERSION_KEY);
        if (!expected.id().equals(deviceId) || !expected.owner().equals(owner))
        {
            return new Loaded(LoadStatus.MISMATCH, null, runtimeVersion,
                    "envelope belongs to device '" + deviceId + "' owned by '" + owner + "'");
        }
        if (protocol != expected.protocolVersion())
        {
            return new Loaded(LoadStatus.MISMATCH, null, runtimeVersion,
                    "envelope protocol " + protocol + " does not match "
                            + expected.protocolVersion());
        }
        if (!envelope.contains(DATA_KEY, Tag.TAG_COMPOUND))
        {
            return malformed("device envelope has no compound data");
        }
        return new Loaded(LoadStatus.READY, envelope.getCompound(DATA_KEY).copy(),
                runtimeVersion, "");
    }

    /**
     * Saves the payload into an empty tag or a READY envelope.
     *
     * <p>Legacy tags without an envelope are never modified; use
     * {@link #adoptLegacy} from an explicit legacy adapter. Future, mismatched
     * and malformed envelopes are preserved and reported through the returned
     * status.</p>
     *
     * @param tag                block entity tag, never {@code null}
     * @param device             bound world device, never {@code null}
     * @param runtimeDataVersion add-on payload version, stored as-is
     * @param data               add-on payload, never {@code null}
     * @return save category; {@link Saved#written()} is false when preserved
     */
    public static Saved save(CompoundTag tag, WorldDeviceSpi device,
                             int runtimeDataVersion, CompoundTag data)
    {
        requireTag(tag);
        requireDevice(device);
        requireData(data);
        if (!tag.contains(ENVELOPE_KEY))
        {
            if (!tag.isEmpty())
            {
                return new Saved(SaveStatus.PRESERVED_LEGACY,
                        "tag has no device envelope; legacy data is left untouched");
            }
            writeEnvelope(tag, device, runtimeDataVersion, data, null);
            return new Saved(SaveStatus.SAVED, "");
        }
        return updatePreserving(tag, device, runtimeDataVersion, data);
    }

    /**
     * Explicit legacy-adoption entry point for an add-on's own migration
     * adapter: writes a fresh envelope into a tag that has no envelope, keeping
     * every existing top-level key untouched. The platform never interprets or
     * removes old keys; the caller supplies the already migrated payload.
     *
     * <p>If an envelope already exists this behaves like {@link #save}: READY
     * is updated, future/mismatched/malformed envelopes are preserved.</p>
     *
     * @return {@code ADOPTED} when a new envelope was written; otherwise the
     *         same categories as {@link #save}
     */
    public static Saved adoptLegacy(CompoundTag tag, WorldDeviceSpi device,
                                    int runtimeDataVersion, CompoundTag data)
    {
        requireTag(tag);
        requireDevice(device);
        requireData(data);
        if (!tag.contains(ENVELOPE_KEY))
        {
            writeEnvelope(tag, device, runtimeDataVersion, data, null);
            return new Saved(SaveStatus.ADOPTED,
                    "envelope written by explicit legacy adoption; other keys preserved");
        }
        return updatePreserving(tag, device, runtimeDataVersion, data);
    }

    private static Saved updatePreserving(CompoundTag tag, WorldDeviceSpi device,
                                          int runtimeDataVersion, CompoundTag data)
    {
        // A caller writing an older runtime payload version must not overwrite
        // a newer add-on payload; load(..., runtimeDataVersion) reports that as
        // FUTURE, which preserves the tag.
        Loaded loaded = load(tag, device, runtimeDataVersion);
        return switch (loaded.status())
        {
            case READY ->
            {
                CompoundTag existing = tag.getCompound(ENVELOPE_KEY);
                writeEnvelope(tag, device, runtimeDataVersion, data, existing.copy());
                yield new Saved(SaveStatus.SAVED, "");
            }
            case FUTURE -> new Saved(SaveStatus.PRESERVED_FUTURE, loaded.reason());
            case MISMATCH -> new Saved(SaveStatus.PRESERVED_MISMATCH, loaded.reason());
            case MALFORMED -> new Saved(SaveStatus.PRESERVED_MALFORMED, loaded.reason());
            case LEGACY -> new Saved(SaveStatus.PRESERVED_LEGACY, loaded.reason());
            case MISSING -> new Saved(SaveStatus.PRESERVED_LEGACY, loaded.reason());
        };
    }

    private static void writeEnvelope(CompoundTag tag, WorldDeviceSpi device,
                                      int runtimeDataVersion, CompoundTag data,
                                      CompoundTag existing)
    {
        CompoundTag envelope = existing == null ? new CompoundTag() : existing;
        envelope.putInt(DATA_VERSION_KEY, DATA_VERSION);
        envelope.putString(DEVICE_ID_KEY, device.id());
        envelope.putString(OWNER_KEY, device.owner());
        envelope.putInt(PROTOCOL_KEY, device.protocolVersion());
        envelope.putInt(RUNTIME_DATA_VERSION_KEY, runtimeDataVersion);
        envelope.put(DATA_KEY, data.copy());
        tag.put(ENVELOPE_KEY, envelope);
    }

    private static Loaded malformed(String reason)
    {
        return new Loaded(LoadStatus.MALFORMED, null, 0, reason);
    }

    private static void requireTag(CompoundTag tag)
    {
        if (tag == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "nbt.tag", "tag must not be null",
                    "pass the block entity's CompoundTag");
        }
    }

    private static void requireDevice(WorldDeviceSpi device)
    {
        if (device == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "nbt.device", "device must not be null",
                    "pass the bound world device");
        }
        if (device.id() == null || device.owner() == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    String.valueOf(device), "nbt.device",
                    "device id and owner must not be null",
                    "pass a validated WorldDeviceSpi.Descriptor");
        }
    }

    private static void requireData(CompoundTag data)
    {
        if (data == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "nbt.data", "device data must not be null",
                    "pass an empty CompoundTag when there is no payload");
        }
    }
}
