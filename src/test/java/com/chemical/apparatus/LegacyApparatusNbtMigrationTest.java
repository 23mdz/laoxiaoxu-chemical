package com.chemical.apparatus;

import com.chemical.blockentity.BlockEntitySave;
import com.chemical.core.save.MigrationReport;
import com.chemical.core.save.SaveCategory;
import com.chemical.core.save.SaveSchema;
import com.chemical.util.ContainerItemBehavior;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1.9 legacy apparatus NBT migration assertions.
 *
 * <p>A pre-P1.4 item or block tag carries only {@code apparatus} (a legacy id)
 * and no {@code apparatus_variant}. Loading such a tag must keep the thing
 * intact: the id still resolves to the exact legacy type, so its shape, flags,
 * behaviours and capacities survive, while the P1 family layer names its
 * family identity and exact variant from {@code aliases.json}.</p>
 *
 * <p>Covered here:</p>
 * <ul>
 *   <li>item NBT ({@link ContainerItemBehavior#TAG_APPARATUS}, read by
 *   {@code GenericApparatusItem.typeOf}) for the representative legacy ids
 *   retort / drop_funnel / multi_neck_flask / separating_funnel;</li>
 *   <li>vessel save NBT through the real save migration
 *   ({@link BlockEntitySave#migrate(SaveCategory, CompoundTag)}, the first call
 *   of {@code VesselBlockEntity.load}) for all 99 legacy ids;</li>
 *   <li>the complete 99-row alias table (family + exact variant) and the 36
 *   families / 99 variants baseline;</li>
 *   <li>a compressed-disk NBT round trip for both the legacy tag after
 *   migration and the P1 family + variant tag, including a second load that
 *   must not re-run the migration or change the identity.</li>
 * </ul>
 *
 * <p>Headless by design: {@code VesselBlockEntity} and
 * {@code GenericApparatusItem} cannot be instantiated without bootstrapping
 * Minecraft ({@code FeatureElement} / Forge registries), so this fixture drives
 * the pure production pieces those classes call (the NBT key readers,
 * {@link ApparatusRegistry#resolve(String, String)},
 * {@link ApparatusRegistry#familyOf(String)} and the save migration); the
 * block-entity classes themselves are exercised by the in-game self-tests.</p>
 */
class LegacyApparatusNbtMigrationTest
{
    private static final String RESOURCE_DIR = "/assets/chemical/apparatus/";

    /** The ids called out by P1.9, plus the family-level funnels they live in. */
    private static final List<String> REPRESENTATIVE_LEGACY_IDS =
            List.of("retort", "drop_funnel", "multi_neck_flask", "separating_funnel");

    private static final int CURRENT_VESSEL_VERSION = 2;

    /** One aliases.json row: the legacy id is the exact {@code variant} of {@code family}. */
    private record AliasRow(String family, String variant)
    {
    }

    private static Map<String, AliasRow> aliases;

    private static JsonElement document(String name) throws IOException
    {
        try (InputStream in = LegacyApparatusNbtMigrationTest.class.getResourceAsStream(RESOURCE_DIR + name))
        {
            assertNotNull(in, "missing bundled resource " + RESOURCE_DIR + name);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static JsonObject aliasesJson() throws IOException
    {
        return document("aliases.json").getAsJsonObject().getAsJsonObject("aliases");
    }

    private static Map<String, AliasRow> readAliases() throws IOException
    {
        Map<String, AliasRow> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : aliasesJson().entrySet())
        {
            JsonObject row = entry.getValue().getAsJsonObject();
            out.put(entry.getKey(), new AliasRow(
                    row.get("family").getAsString(), row.get("variant").getAsString()));
        }
        return out;
    }

    @BeforeAll
    static void loadBundledDataWithoutMinecraft() throws IOException
    {
        ApparatusRegistry.clearTables();

        for (JsonElement el : document("builtin.json").getAsJsonArray())
            ApparatusRegistry.register(ApparatusRegistry.parseApparatus(el.getAsJsonObject()));

        ApparatusRegistry.loadFamilies(
                document("families.json").getAsJsonObject().getAsJsonArray("families"));
        aliases = readAliases();
        ApparatusRegistry.loadAliases(aliasesJson());
    }

    @AfterAll
    static void clearRegistry()
    {
        ApparatusRegistry.clearTables();
    }

    // ---------------------------------------------------------------- fixtures --

    /** A pre-P1.4 item tag: only the legacy id, no variant, no container needed. */
    private static CompoundTag legacyItemTag(String legacyId)
    {
        CompoundTag tag = new CompoundTag();
        tag.putString(ContainerItemBehavior.TAG_APPARATUS, legacyId);
        return tag;
    }

    /** A pre-P3.9 vessel save tag: legacy {@code apparatus} id and no data_version. */
    private static CompoundTag legacyVesselTag(String legacyId)
    {
        CompoundTag tag = new CompoundTag();
        tag.put("container", containerTag());
        tag.putString(ContainerItemBehavior.TAG_APPARATUS, legacyId);
        return tag;
    }

    private static CompoundTag containerTag()
    {
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", 500);
        container.putDouble("temperature", 25.0);
        container.putDouble("pressureBoostKpa", 0.0);
        container.putBoolean("sealed", false);
        ListTag contents = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("id", "water");
        entry.putDouble("mass", 50.0);
        entry.putDouble("purity", 1.0);
        entry.putBoolean("dissolved", false);
        entry.putBoolean("ground", false);
        contents.add(entry);
        container.put("contents", contents);
        return container;
    }

    /** Writes a tag as compressed NBT and reads it back, like a world save/reload. */
    private static CompoundTag writeAndRead(Path file, CompoundTag tag) throws IOException
    {
        NbtIo.writeCompressed(tag, file.toFile());
        return NbtIo.readCompressed(file.toFile());
    }

    private static double firstMass(CompoundTag container)
    {
        ListTag contents = container.getList("contents", Tag.TAG_COMPOUND);
        assertFalse(contents.isEmpty(), "fixture container has no contents");
        return contents.getCompound(0).getDouble("mass");
    }

    // -------------------------------------------------------------- assertions --

    /**
     * The load rule shared by old item stacks and old vessel saves: the legacy
     * id (no variant tag) keeps resolving to its exact type, and the P1 family
     * layer names the family identity + exact variant for it.
     */
    private static void assertLegacyIdResolvesToFamilyAndExactVariant(String legacyId, String source)
    {
        AliasRow alias = aliases.get(legacyId);
        assertNotNull(alias, source + ": aliases.json has no row for " + legacyId);
        ApparatusType exact = ApparatusRegistry.get(legacyId)
                .orElseThrow(() -> new AssertionError(source + ": legacy type is not registered: " + legacyId));

        // family identity of the old id
        assertEquals(alias.family(), ApparatusRegistry.familyOf(legacyId)
                .orElseThrow(() -> new AssertionError(source + ": no family for " + legacyId)),
                source + ": family identity of " + legacyId);
        assertEquals(alias.family(), ApparatusRegistry.getOrAlias(legacyId)
                .orElseThrow(() -> new AssertionError(source + ": family-facing lookup failed for " + legacyId)).id(),
                source + ": family-facing lookup of " + legacyId);

        // exact variant of the old id
        assertEquals(legacyId, alias.variant(), source + ": exact variant of " + legacyId);
        ApparatusType exactVariant = ApparatusRegistry.resolve(alias.family(), alias.variant());
        assertEquals(exact.id(), exactVariant.id(), source + ": exact variant type of " + legacyId);
        assertEquals(exact.shape(), exactVariant.shape(), source + ": shape must not be lost for " + legacyId);
        assertEquals(exact.flags(), exactVariant.flags(), source + ": flags must not be lost for " + legacyId);
        assertEquals(exact.behaviors(), exactVariant.behaviors(),
                source + ": behaviours must not be lost for " + legacyId);
        assertEquals(exact.capacities(), exactVariant.capacities(),
                source + ": capacities must not be lost for " + legacyId);

        // a tag that predates apparatus_variant resolves to the exact legacy type
        assertEquals(exact.id(), ApparatusRegistry.resolve(legacyId, "").id(),
                source + ": legacy id without a variant tag");
    }

    // ------------------------------------------------------------------ tests --

    @Test
    void legacyItemNbtLoadsFamilyIdentityAndExactVariant()
    {
        for (String legacyId : REPRESENTATIVE_LEGACY_IDS)
        {
            CompoundTag itemTag = legacyItemTag(legacyId);

            // pre-P1.4 stacks never wrote apparatus_variant
            assertFalse(itemTag.contains(ContainerItemBehavior.TAG_APPARATUS_VARIANT), legacyId);
            assertEquals("", ContainerItemBehavior.variantOf(itemTag), legacyId);
            String loadedId = itemTag.getString(ContainerItemBehavior.TAG_APPARATUS);
            assertEquals(legacyId, loadedId, "the legacy item id must load unchanged");

            assertLegacyIdResolvesToFamilyAndExactVariant(loadedId, "item NBT " + legacyId);
        }
    }

    @Test
    void representativeLegacyIdsKeepTheirBehaviourAndShape()
    {
        // the retort distills through its exact legacy type, not through a family default
        assertTrue(ApparatusRegistry.get("retort").orElseThrow().hasFlag("DISTILLS"));

        // multi-neck: the exact variant shape differs from its flask family
        ApparatusType multiNeck = ApparatusRegistry.resolve("flask", "multi_neck_flask");
        assertEquals("multi_flask", multiNeck.shape());
        assertNotEquals(ApparatusRegistry.get("flask").orElseThrow().shape(), multiNeck.shape());
        assertTrue(multiNeck.hasFlag("REACTOR"));

        // drop funnel: the ATTACH capability lives on the exact variant, the family must not absorb it
        ApparatusType dropFunnel = ApparatusRegistry.resolve("separating_funnel", "drop_funnel");
        assertEquals("sep_funnel", dropFunnel.shape());
        assertTrue(dropFunnel.hasFlag("SEPARATES"));
        assertTrue(dropFunnel.hasFlag("ATTACH"));
        assertFalse(ApparatusRegistry.get("separating_funnel").orElseThrow().hasFlag("ATTACH"),
                "the family must not replace the exact legacy drop-funnel behaviour");

        assertEquals("sep_funnel", ApparatusRegistry.get("separating_funnel").orElseThrow().shape());
    }

    @Test
    void all99LegacyAliasesMapToFamilyAndExactVariant()
    {
        assertEquals(99, aliases.size(), "aliases.json must map all 99 legacy ids");
        for (Map.Entry<String, AliasRow> entry : aliases.entrySet())
        {
            String legacyId = entry.getKey();
            AliasRow alias = entry.getValue();
            assertLegacyIdResolvesToFamilyAndExactVariant(legacyId, "aliases.json " + legacyId);
            assertEquals(legacyId, alias.variant(), legacyId + ": exact variant id");
            assertTrue(ApparatusRegistry.variantsOf(alias.family()).stream()
                            .anyMatch(type -> type.id().equals(alias.variant())),
                    legacyId + ": " + alias.variant() + " is not listed under family " + alias.family());
        }

        assertEquals(36, ApparatusRegistry.families().size(), "36-family baseline");
        int listedVariants = ApparatusRegistry.families().stream()
                .mapToInt(family -> ApparatusRegistry.variantsOf(family.id()).size()).sum();
        assertEquals(99, listedVariants, "families.json must list all 99 legacy variants exactly once");

        // the reverse direction: every family variant has an alias that maps back to its family
        for (ApparatusType family : ApparatusRegistry.families())
            for (ApparatusType variant : ApparatusRegistry.variantsOf(family.id()))
            {
                AliasRow alias = aliases.get(variant.id());
                assertNotNull(alias, "family variant without an alias: " + family.id() + " / " + variant.id());
                assertEquals(family.id(), alias.family(), variant.id() + ": alias family");
                assertEquals(variant.id(), alias.variant(), variant.id() + ": alias variant");
            }
    }

    @Test
    void all99LegacyVesselSaveTagsMigrateWithoutLosingIdentityOrContents()
    {
        for (String legacyId : aliases.keySet())
        {
            CompoundTag tag = legacyVesselTag(legacyId);
            MigrationReport report = BlockEntitySave.migrate(SaveCategory.VESSEL, tag);

            assertTrue(report.ok(), legacyId + ": " + report);
            assertTrue(report.legacyTag(), legacyId + ": a pre-P3.9 tag must be detected as legacy");
            assertEquals(CURRENT_VESSEL_VERSION, BlockEntitySave.currentVersion(SaveCategory.VESSEL));
            assertEquals(CURRENT_VESSEL_VERSION, tag.getInt(SaveSchema.VERSION_KEY), legacyId);

            // zero loss: the old identity and the contents survive the migration
            assertEquals(legacyId, tag.getString(ContainerItemBehavior.TAG_APPARATUS), legacyId);
            assertFalse(tag.contains(ContainerItemBehavior.TAG_APPARATUS_VARIANT), legacyId);
            assertEquals(50.0, firstMass(tag.getCompound("container")), 1.0e-9, legacyId);

            // the loaded vessel resolves through the same rule the item path uses
            assertLegacyIdResolvesToFamilyAndExactVariant(
                    tag.getString(ContainerItemBehavior.TAG_APPARATUS), "vessel save NBT " + legacyId);
        }
    }

    @Test
    void migratedLegacyVesselSaveRoundTripsThroughDiskNbt(@TempDir Path directory) throws IOException
    {
        for (String legacyId : REPRESENTATIVE_LEGACY_IDS)
        {
            CompoundTag saved = legacyVesselTag(legacyId);
            assertTrue(BlockEntitySave.migrate(SaveCategory.VESSEL, saved).ok());

            CompoundTag disk = writeAndRead(directory.resolve("legacy-" + legacyId + ".nbt"), saved);
            assertEquals(legacyId, disk.getString(ContainerItemBehavior.TAG_APPARATUS));
            assertFalse(disk.contains(ContainerItemBehavior.TAG_APPARATUS_VARIANT));
            assertEquals(50.0, firstMass(disk.getCompound("container")), 1.0e-9);

            // the family / exact-variant mapping is the same before and after the round trip
            AliasRow expected = aliases.get(legacyId);
            assertEquals(expected.family(), ApparatusRegistry.familyOf(
                    disk.getString(ContainerItemBehavior.TAG_APPARATUS)).orElseThrow(), legacyId);
            assertEquals(expected.variant(), ApparatusRegistry.resolve(expected.family(), expected.variant()).id(),
                    legacyId);

            // re-entry: the first call of VesselBlockEntity.load() must not migrate again
            MigrationReport again = BlockEntitySave.migrate(SaveCategory.VESSEL, disk);
            assertTrue(again.ok());
            assertFalse(again.legacyTag(), legacyId + ": the migrated tag carries data_version");
            assertFalse(again.migrated(), legacyId + ": a current tag must not migrate twice");
            assertEquals(legacyId, disk.getString(ContainerItemBehavior.TAG_APPARATUS));
            assertFalse(disk.contains(ContainerItemBehavior.TAG_APPARATUS_VARIANT));

            assertLegacyIdResolvesToFamilyAndExactVariant(
                    disk.getString(ContainerItemBehavior.TAG_APPARATUS), "disk round-trip " + legacyId);
        }
    }

    @Test
    void familyVariantSaveRoundTripKeepsIdentityAndExactBehaviour(@TempDir Path directory) throws IOException
    {
        for (Map.Entry<String, AliasRow> entry : aliases.entrySet())
        {
            String legacyId = entry.getKey();
            AliasRow alias = entry.getValue();

            CompoundTag saved = new CompoundTag();
            saved.put("container", containerTag());
            saved.putString(ContainerItemBehavior.TAG_APPARATUS, alias.family());
            saved.putString(ContainerItemBehavior.TAG_APPARATUS_VARIANT, alias.variant());
            BlockEntitySave.stamp(SaveCategory.VESSEL, saved);

            CompoundTag disk = writeAndRead(directory.resolve("family-" + legacyId + ".nbt"), saved);
            assertEquals(alias.family(), disk.getString(ContainerItemBehavior.TAG_APPARATUS), legacyId);
            assertEquals(alias.variant(), ContainerItemBehavior.variantOf(disk), legacyId);
            assertEquals(CURRENT_VESSEL_VERSION, disk.getInt(SaveSchema.VERSION_KEY), legacyId);

            // the identity stays a family; the exact variant keeps the legacy behaviour
            ApparatusType exact = ApparatusRegistry.get(legacyId).orElseThrow();
            ApparatusType loaded = ApparatusRegistry.resolve(
                    disk.getString(ContainerItemBehavior.TAG_APPARATUS),
                    ContainerItemBehavior.variantOf(disk));
            assertEquals(exact.id(), loaded.id(), legacyId);
            assertEquals(exact.shape(), loaded.shape(), legacyId);
            assertEquals(exact.flags(), loaded.flags(), legacyId);
            assertEquals(exact.behaviors(), loaded.behaviors(), legacyId);
            assertEquals(alias.family(), ApparatusRegistry.familyOf(
                    disk.getString(ContainerItemBehavior.TAG_APPARATUS)).orElseThrow(), legacyId);

            MigrationReport report = BlockEntitySave.migrate(SaveCategory.VESSEL, disk);
            assertTrue(report.ok(), legacyId + ": " + report);
            assertFalse(report.legacyTag(), legacyId);
            assertEquals(alias.family(), disk.getString(ContainerItemBehavior.TAG_APPARATUS), legacyId);
            assertEquals(alias.variant(), ContainerItemBehavior.variantOf(disk), legacyId);
        }
    }

    @Test
    void familyVariantItemNbtRoundTripsThroughDiskNbt(@TempDir Path directory) throws IOException
    {
        for (String legacyId : REPRESENTATIVE_LEGACY_IDS)
        {
            AliasRow alias = aliases.get(legacyId);
            assertNotNull(alias, legacyId);

            // an old item tag keeps its legacy identity through the disk round trip
            CompoundTag legacyDisk = writeAndRead(
                    directory.resolve("legacy-item-" + legacyId + ".nbt"), legacyItemTag(legacyId));
            assertEquals(legacyId, legacyDisk.getString(ContainerItemBehavior.TAG_APPARATUS), legacyId);
            assertFalse(legacyDisk.contains(ContainerItemBehavior.TAG_APPARATUS_VARIANT), legacyId);
            assertLegacyIdResolvesToFamilyAndExactVariant(legacyId, "legacy item disk round-trip " + legacyId);

            CompoundTag itemTag = new CompoundTag();
            itemTag.putString(ContainerItemBehavior.TAG_APPARATUS, alias.family());
            itemTag.putString(ContainerItemBehavior.TAG_APPARATUS_VARIANT, alias.variant());

            CompoundTag disk = writeAndRead(directory.resolve("item-" + legacyId + ".nbt"), itemTag);
            assertEquals(alias.family(), disk.getString(ContainerItemBehavior.TAG_APPARATUS), legacyId);
            assertEquals(alias.variant(), ContainerItemBehavior.variantOf(disk), legacyId);
            assertEquals(alias.family(), ApparatusRegistry.familyOf(
                    disk.getString(ContainerItemBehavior.TAG_APPARATUS)).orElseThrow(), legacyId);

            ApparatusType exact = ApparatusRegistry.get(legacyId).orElseThrow();
            ApparatusType loaded = ApparatusRegistry.resolve(
                    disk.getString(ContainerItemBehavior.TAG_APPARATUS),
                    ContainerItemBehavior.variantOf(disk));
            assertEquals(exact.id(), loaded.id(), legacyId);
            assertEquals(exact.shape(), loaded.shape(), legacyId);
            assertEquals(exact.flags(), loaded.flags(), legacyId);
        }
    }
}
