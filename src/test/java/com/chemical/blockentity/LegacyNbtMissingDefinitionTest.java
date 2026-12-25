package com.chemical.blockentity;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.core.save.MigrationReport;
import com.chemical.core.save.SaveCategory;
import com.chemical.core.save.SaveSchema;
import com.chemical.reaction.ReactionEngine;
import com.chemical.reaction.ReactionRegistry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-1 legacy NBT tolerance: an old save may still carry an official reaction
 * id or apparatus id whose definition is currently unavailable (content pack
 * deletion, future disabled official provider). Loading must not throw and
 * must not rewrite the stored keys. The live block entity cannot be constructed
 * headless, so this exercises the delegates its load path uses:
 * {@link ReactionEngine#load(CompoundTag)}, {@link BlockEntitySave#migrate} and
 * the same {@link ApparatusRegistry#resolve} lookup the item/vessel read path
 * performs. No production change was needed for these NBT paths; the tests pin
 * that absence of a throw.
 */
class LegacyNbtMissingDefinitionTest
{
    private static final String MISSING_REACTION = "bleach_acid_chlorine";
    private static final String MISSING_APPARATUS = "round_flask";
    private static final String MISSING_VARIANT = "p3b_missing_variant";
    private static final String MISSING_ATTACHMENT = "p3b_missing_attachment";

    @Test
    void legacyEngineNbtWithMissingReactionAndApparatusIdsLoadsWithoutThrowing()
    {
        ReactionRegistry.Snapshot reactionsBefore = ReactionRegistry.snapshot();
        ApparatusRegistry.Snapshot apparatusBefore = ApparatusRegistry.snapshot();
        try
        {
            ReactionRegistry.remove(MISSING_REACTION);
            ApparatusRegistry.remove(MISSING_APPARATUS);
            assertTrue(ReactionRegistry.get(MISSING_REACTION).isEmpty());
            assertTrue(ApparatusRegistry.get(MISSING_APPARATUS).isEmpty());

            CompoundTag engineTag = new CompoundTag();
            engineTag.putString("reaction", MISSING_REACTION);
            engineTag.putString("reaction_id", MISSING_REACTION);
            engineTag.putString("activeReaction", MISSING_REACTION);
            engineTag.putString("apparatus", MISSING_APPARATUS);
            engineTag.putInt("step", 4);
            engineTag.putFloat("progress", 0.5f);

            ReactionEngine engine = new ReactionEngine(null);
            assertDoesNotThrow(() -> engine.load(engineTag));
            assertNull(engine.getActiveReaction(), "a legacy reaction id is ignored, not resolved");
            assertEquals(0.0f, engine.getProgress());
        }
        finally
        {
            ApparatusRegistry.restore(apparatusBefore);
            ReactionRegistry.restore(reactionsBefore);
        }
    }

    @Test
    void legacyVesselNbtWithMissingApparatusAndReactionDefinitionsMigratesSafely()
    {
        ApparatusRegistry.Snapshot apparatusBefore = ApparatusRegistry.snapshot();
        ReactionRegistry.Snapshot reactionsBefore = ReactionRegistry.snapshot();
        try
        {
            ApparatusRegistry.remove(MISSING_APPARATUS);
            ReactionRegistry.remove(MISSING_REACTION);
            assertTrue(ApparatusRegistry.get(MISSING_APPARATUS).isEmpty());
            assertTrue(ReactionRegistry.get(MISSING_REACTION).isEmpty());

            CompoundTag tag = new CompoundTag();
            CompoundTag container = new CompoundTag();
            container.putInt("capacity", 500);
            container.putDouble("temperature", 25.0);
            container.putDouble("pressureBoostKpa", 0.0);
            container.putBoolean("sealed", false);
            tag.put("container", container);
            tag.putString("apparatus", MISSING_APPARATUS);
            tag.putString("apparatus_variant", MISSING_VARIANT);
            ListTag attachments = new ListTag();
            attachments.add(StringTag.valueOf(MISSING_ATTACHMENT));
            tag.put("attachments", attachments);

            CompoundTag engineTag = new CompoundTag();
            engineTag.putString("reaction", MISSING_REACTION);
            engineTag.putString("activeReaction", MISSING_REACTION);
            tag.put("engine", engineTag);

            CompoundTag channel = new CompoundTag();
            channel.putString("reaction", MISSING_REACTION);
            channel.putString("id", "channel_0");
            channel.putDouble("rate", 0.0);
            channel.putDouble("cumulative_mol", 0.0);
            channel.putDouble("product_g", 0.0);
            channel.putDouble("catalyst_activity", 1.0);
            ListTag channels = new ListTag();
            channels.add(channel);
            tag.put("simChannels", channels);
            tag.putString("activeReaction", MISSING_REACTION);

            MigrationReport report = assertDoesNotThrow(
                    () -> BlockEntitySave.migrate(SaveCategory.VESSEL, tag));
            assertTrue(report.ok(), () -> "migration failed: " + report);
            assertEquals(BlockEntitySave.currentVersion(SaveCategory.VESSEL),
                    tag.getInt(SaveSchema.VERSION_KEY));
            assertEquals(MISSING_APPARATUS, tag.getString("apparatus"),
                    "the stored apparatus key is not rewritten");
            assertEquals(MISSING_VARIANT, tag.getString("apparatus_variant"),
                    "the stored variant key is not rewritten");
            assertEquals(MISSING_REACTION, tag.getCompound("engine").getString("reaction"),
                    "the stored reaction key is not rewritten");
            assertEquals(MISSING_REACTION,
                    tag.getList("simChannels", Tag.TAG_COMPOUND).getCompound(0).getString("reaction"));

            ApparatusType resolved = assertDoesNotThrow(() -> ApparatusRegistry.resolve(
                    tag.getString("apparatus"), tag.getString("apparatus_variant")));
            assertNotNull(resolved);
            assertFalse(resolved.id().isEmpty(), "a missing definition resolves to a safe type");
            assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback(MISSING_ATTACHMENT));
        }
        finally
        {
            ApparatusRegistry.restore(apparatusBefore);
            ReactionRegistry.restore(reactionsBefore);
        }
    }
}
