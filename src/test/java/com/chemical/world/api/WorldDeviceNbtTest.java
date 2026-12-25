package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P4a NBT envelope round-trip and preservation tests. */
class WorldDeviceNbtTest
{
    private static final WorldDeviceSpi DEVICE =
            WorldDeviceTestSupport.descriptor("testindustry", "retort");
    private static final String ENVELOPE = WorldDeviceNbt.ENVELOPE_KEY;

    private static void assertCode(ApiContractException.Code code, Executable action)
    {
        ApiContractException error = assertThrows(ApiContractException.class, action);
        assertEquals(code, error.code(), error.getMessage());
    }

    private static CompoundTag payload()
    {
        CompoundTag data = new CompoundTag();
        data.putString("mystery", "keep");
        data.putInt("level", 7);
        return data;
    }

    private static CompoundTag savedTag()
    {
        CompoundTag tag = new CompoundTag();
        WorldDeviceNbt.Saved saved = WorldDeviceNbt.save(tag, DEVICE, 3, payload());
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED, saved.status());
        return tag;
    }

    @Test
    void missingTagAndEmptyTagAreMissing()
    {
        WorldDeviceNbt.Loaded absent = WorldDeviceNbt.load(null, DEVICE);
        assertEquals(WorldDeviceNbt.LoadStatus.MISSING, absent.status());
        assertNull(absent.data());
        assertEquals(WorldDeviceNbt.LoadStatus.MISSING,
                WorldDeviceNbt.load(new CompoundTag(), DEVICE).status());
        assertFalse(WorldDeviceNbt.hasEnvelope(null));
    }

    @Test
    void saveWritesTheEnvelopeAndLoadRoundTrips()
    {
        CompoundTag tag = savedTag();
        assertTrue(WorldDeviceNbt.hasEnvelope(tag));
        CompoundTag envelope = tag.getCompound(ENVELOPE);
        assertEquals(WorldDeviceNbt.DATA_VERSION,
                envelope.getInt(WorldDeviceNbt.DATA_VERSION_KEY));
        assertEquals("testindustry:retort", envelope.getString(WorldDeviceNbt.DEVICE_ID_KEY));
        assertEquals("testindustry", envelope.getString(WorldDeviceNbt.OWNER_KEY));
        assertEquals(1, envelope.getInt(WorldDeviceNbt.PROTOCOL_KEY));
        assertEquals(3, envelope.getInt(WorldDeviceNbt.RUNTIME_DATA_VERSION_KEY));
        assertEquals(payload(), envelope.getCompound(WorldDeviceNbt.DATA_KEY));

        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(tag, DEVICE);
        assertEquals(WorldDeviceNbt.LoadStatus.READY, loaded.status());
        assertTrue(loaded.ready());
        assertEquals(3, loaded.runtimeDataVersion());
        assertEquals(payload(), loaded.data());
    }

    @Test
    void loadReturnsAPayloadCopy()
    {
        CompoundTag tag = savedTag();
        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(tag, DEVICE);
        loaded.data().putString("mystery", "changed");
        assertEquals("keep", tag.getCompound(ENVELOPE)
                .getCompound(WorldDeviceNbt.DATA_KEY).getString("mystery"));
    }

    @Test
    void savePreservesUnknownEnvelopePayloadAndTopLevelKeys()
    {
        CompoundTag tag = savedTag();
        tag.putString("outside", "keep");
        tag.getCompound(ENVELOPE).putString("future_extension", "keep");
        CompoundTag data = WorldDeviceNbt.load(tag, DEVICE).data();
        data.putString("extra", "keep2");

        WorldDeviceNbt.Saved saved = WorldDeviceNbt.save(tag, DEVICE, 4, data);
        assertTrue(saved.written());
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED, saved.status());
        assertEquals("keep", tag.getString("outside"));
        assertEquals("keep", tag.getCompound(ENVELOPE).getString("future_extension"));
        assertEquals(4, tag.getCompound(ENVELOPE)
                .getInt(WorldDeviceNbt.RUNTIME_DATA_VERSION_KEY));
        CompoundTag stored = tag.getCompound(ENVELOPE)
                .getCompound(WorldDeviceNbt.DATA_KEY);
        assertEquals("keep", stored.getString("mystery"));
        assertEquals("keep2", stored.getString("extra"));
        assertEquals(7, stored.getInt("level"));
    }

    @Test
    void futureEnvelopeIsPreservedAndNotOverwritten()
    {
        CompoundTag tag = savedTag();
        tag.getCompound(ENVELOPE).putInt(WorldDeviceNbt.DATA_VERSION_KEY,
                WorldDeviceNbt.DATA_VERSION + 1);
        CompoundTag before = tag.copy();

        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(tag, DEVICE);
        assertEquals(WorldDeviceNbt.LoadStatus.FUTURE, loaded.status());
        assertNull(loaded.data());
        assertFalse(loaded.ready());
        assertEquals(before, tag);

        WorldDeviceNbt.Saved saved = WorldDeviceNbt.save(tag, DEVICE, 9, payload());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_FUTURE, saved.status());
        assertFalse(saved.written());
        assertEquals(before, tag);
        assertEquals(WorldDeviceNbt.DATA_VERSION + 1,
                tag.getCompound(ENVELOPE).getInt(WorldDeviceNbt.DATA_VERSION_KEY));
    }

    @Test
    void futureRuntimeDataVersionIsPreservedAndNotOverwritten()
    {
        CompoundTag tag = savedTag();
        CompoundTag before = tag.copy();

        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(tag, DEVICE, 2);
        assertEquals(WorldDeviceNbt.LoadStatus.FUTURE, loaded.status());
        assertNull(loaded.data());
        assertEquals(before, tag);

        WorldDeviceNbt.Saved saved = WorldDeviceNbt.save(tag, DEVICE, 2, payload());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_FUTURE, saved.status());
        assertFalse(saved.written());
        assertEquals(before, tag);
        assertEquals(3, tag.getCompound(ENVELOPE)
                .getInt(WorldDeviceNbt.RUNTIME_DATA_VERSION_KEY));

        // Same version and older payload versions are readable; older is the
        // add-on's migration concern, not a platform FUTURE block.
        assertEquals(WorldDeviceNbt.LoadStatus.READY,
                WorldDeviceNbt.load(tag, DEVICE, 3).status());
        assertEquals(WorldDeviceNbt.LoadStatus.READY,
                WorldDeviceNbt.load(tag, DEVICE, 4).status());
        // The newer runtime may upgrade the stored payload version.
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED,
                WorldDeviceNbt.save(tag, DEVICE, 4, payload()).status());
        assertEquals(4, tag.getCompound(ENVELOPE)
                .getInt(WorldDeviceNbt.RUNTIME_DATA_VERSION_KEY));
    }

    @Test
    void futureEnvelopeStillWinsWhenNewFieldsAreMissing()
    {
        CompoundTag tag = savedTag();
        CompoundTag envelope = tag.getCompound(ENVELOPE);
        envelope.putInt(WorldDeviceNbt.DATA_VERSION_KEY, WorldDeviceNbt.DATA_VERSION + 1);
        envelope.remove(WorldDeviceNbt.DATA_KEY);
        envelope.remove(WorldDeviceNbt.OWNER_KEY);
        CompoundTag before = tag.copy();

        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(tag, DEVICE);
        assertEquals(WorldDeviceNbt.LoadStatus.FUTURE, loaded.status());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_FUTURE,
                WorldDeviceNbt.save(tag, DEVICE, 1, payload()).status());
        assertEquals(before, tag);
    }

    @Test
    void mismatchedOwnerDeviceAndProtocolArePreserved()
    {
        CompoundTag wrongOwner = savedTag();
        wrongOwner.getCompound(ENVELOPE).putString(WorldDeviceNbt.OWNER_KEY, "otherowner");
        CompoundTag ownerBefore = wrongOwner.copy();
        assertEquals(WorldDeviceNbt.LoadStatus.MISMATCH,
                WorldDeviceNbt.load(wrongOwner, DEVICE).status());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_MISMATCH,
                WorldDeviceNbt.save(wrongOwner, DEVICE, 1, payload()).status());
        assertEquals(ownerBefore, wrongOwner);

        CompoundTag wrongDevice = savedTag();
        wrongDevice.getCompound(ENVELOPE).putString(WorldDeviceNbt.DEVICE_ID_KEY,
                "testindustry:other");
        CompoundTag deviceBefore = wrongDevice.copy();
        assertEquals(WorldDeviceNbt.LoadStatus.MISMATCH,
                WorldDeviceNbt.load(wrongDevice, DEVICE).status());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_MISMATCH,
                WorldDeviceNbt.save(wrongDevice, DEVICE, 1, payload()).status());
        assertEquals(deviceBefore, wrongDevice);

        CompoundTag wrongProtocol = savedTag();
        wrongProtocol.getCompound(ENVELOPE).putInt(WorldDeviceNbt.PROTOCOL_KEY, 2);
        CompoundTag protocolBefore = wrongProtocol.copy();
        assertEquals(WorldDeviceNbt.LoadStatus.MISMATCH,
                WorldDeviceNbt.load(wrongProtocol, DEVICE).status());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_MISMATCH,
                WorldDeviceNbt.save(wrongProtocol, DEVICE, 1, payload()).status());
        assertEquals(protocolBefore, wrongProtocol);
    }

    @Test
    void legacyTagWithoutEnvelopeIsNeverGuessedOrModified()
    {
        CompoundTag legacy = new CompoundTag();
        legacy.putString("LegacyMode", "retort-v1");
        legacy.putInt("LegacyVersion", 2);
        CompoundTag before = legacy.copy();

        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(legacy, DEVICE);
        assertEquals(WorldDeviceNbt.LoadStatus.LEGACY, loaded.status());
        assertNull(loaded.data());
        assertEquals(before, legacy);

        WorldDeviceNbt.Saved saved = WorldDeviceNbt.save(legacy, DEVICE, 1, payload());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_LEGACY, saved.status());
        assertFalse(saved.written());
        assertFalse(WorldDeviceNbt.hasEnvelope(legacy));
        assertEquals(before, legacy);
    }

    @Test
    void explicitLegacyAdoptionWritesEnvelopeAndKeepsOldKeys()
    {
        CompoundTag legacy = new CompoundTag();
        legacy.putString("LegacyMode", "retort-v1");
        CompoundTag migrated = new CompoundTag();
        migrated.putInt("new_level", 1);

        WorldDeviceNbt.Saved adopted = WorldDeviceNbt.adoptLegacy(legacy, DEVICE, 5, migrated);
        assertEquals(WorldDeviceNbt.SaveStatus.ADOPTED, adopted.status());
        assertTrue(adopted.written());
        assertTrue(WorldDeviceNbt.hasEnvelope(legacy));
        assertEquals("retort-v1", legacy.getString("LegacyMode"));
        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(legacy, DEVICE);
        assertEquals(WorldDeviceNbt.LoadStatus.READY, loaded.status());
        assertEquals(5, loaded.runtimeDataVersion());
        assertEquals(migrated, loaded.data());
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED,
                WorldDeviceNbt.adoptLegacy(legacy, DEVICE, 6, migrated).status());
    }

    @Test
    void malformedEnvelopeIsPreserved()
    {
        CompoundTag wrongType = new CompoundTag();
        wrongType.putString(ENVELOPE, "not-a-compound");
        assertMalformedPreserved(wrongType);

        CompoundTag missingData = savedTag();
        missingData.getCompound(ENVELOPE).remove(WorldDeviceNbt.DATA_KEY);
        assertMalformedPreserved(missingData);

        CompoundTag wrongData = savedTag();
        wrongData.getCompound(ENVELOPE).putString(WorldDeviceNbt.DATA_KEY, "not-a-compound");
        assertMalformedPreserved(wrongData);

        CompoundTag missingVersion = savedTag();
        missingVersion.getCompound(ENVELOPE).remove(WorldDeviceNbt.DATA_VERSION_KEY);
        assertMalformedPreserved(missingVersion);

        CompoundTag zeroVersion = savedTag();
        zeroVersion.getCompound(ENVELOPE).putInt(WorldDeviceNbt.DATA_VERSION_KEY, 0);
        assertMalformedPreserved(zeroVersion);

        CompoundTag wrongRuntime = savedTag();
        wrongRuntime.getCompound(ENVELOPE).putString(
                WorldDeviceNbt.RUNTIME_DATA_VERSION_KEY, "v");
        assertMalformedPreserved(wrongRuntime);
    }

    private static void assertMalformedPreserved(CompoundTag tag)
    {
        CompoundTag before = tag.copy();
        WorldDeviceNbt.Loaded loaded = WorldDeviceNbt.load(tag, DEVICE);
        assertEquals(WorldDeviceNbt.LoadStatus.MALFORMED, loaded.status());
        assertNull(loaded.data());
        assertEquals(before, tag);
        WorldDeviceNbt.Saved saved = WorldDeviceNbt.save(tag, DEVICE, 1, payload());
        assertEquals(WorldDeviceNbt.SaveStatus.PRESERVED_MALFORMED, saved.status());
        assertFalse(saved.written());
        assertEquals(before, tag);
    }

    @Test
    void nullArgumentsAreRejected()
    {
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> WorldDeviceNbt.load(new CompoundTag(), null));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> WorldDeviceNbt.save(null, DEVICE, 1, payload()));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> WorldDeviceNbt.save(new CompoundTag(), null, 1, payload()));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> WorldDeviceNbt.save(new CompoundTag(), DEVICE, 1, null));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> WorldDeviceNbt.adoptLegacy(null, DEVICE, 1, payload()));
    }

    @Test
    void saveIntoAnEmptyTagStartsWithTheEnvelopeOnly()
    {
        CompoundTag tag = new CompoundTag();
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED,
                WorldDeviceNbt.save(tag, DEVICE, 0, new CompoundTag()).status());
        assertEquals(1, tag.size());
        assertTrue(tag.contains(ENVELOPE));
        assertEquals(List.of(ENVELOPE), tag.getAllKeys().stream().toList());
    }
}
