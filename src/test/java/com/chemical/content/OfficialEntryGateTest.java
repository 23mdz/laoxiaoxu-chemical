package com.chemical.content;

import com.chemical.TestBootstrap;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraftforge.event.LootTableLoadEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-5b: the official-pack switch also gates the vanilla/Forge entry points
 * that do not pass through the content-pack loader (recipes, block loot tables
 * and placed features). The shipped repository still has 171 recipes, 5 block
 * loot tables and 8 worldgen entries; this test locks those counts, proves the
 * default enabled path is untouched, proves the disabled path blocks every
 * {@code chemical:*} entry while leaving other namespaces alone, and proves a
 * simulated server resource reload restores the recipe set after re-enable.
 *
 * <p>The recipe manager / loot event tests use the real vanilla classes after
 * {@link TestBootstrap}; the actual dedicated-server resource reload and a real
 * client are not covered here (see the P3b-5b report).</p>
 */
class OfficialEntryGateTest
{
    private static final Path DATA = ContentPackTestSupport.DATA_CHEMICAL;

    @BeforeEach
    void setUp() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
    }

    @AfterEach
    void tearDown()
    {
        ContentPackLoader.clearTrackingForTests();
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
    }

    private static ContentControlPlane disabledOfficial()
    {
        return ContentControlPlane.of(
                List.of(PackIdentity.BASE_OFFICIAL_ID), List.of(), true);
    }

    private static ResourceLocation id(String namespace, String path)
    {
        return ResourceLocation.fromNamespaceAndPath(namespace, path);
    }

    private static List<Path> jsonFiles(Path directory) throws IOException
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static String stem(Path file)
    {
        String name = file.getFileName().toString();
        return name.substring(0, name.length() - ".json".length());
    }

    private static Recipe<?> recipe(String namespace, String path)
    {
        return new ShapelessRecipe(id(namespace, path), "", CraftingBookCategory.MISC,
                new ItemStack(Items.STICK), NonNullList.withSize(1, Ingredient.EMPTY));
    }

    private static boolean hasRecipe(RecipeManager manager, String namespace, String path)
    {
        return manager.byKey(id(namespace, path)).isPresent();
    }

    @Test
    void defaultEntriesStayVisibleAndShippedCountsAreLocked() throws IOException
    {
        List<Path> recipes = jsonFiles(DATA.resolve("recipes"));
        List<Path> loot = jsonFiles(DATA.resolve("loot_tables").resolve("blocks"));
        List<Path> configured = jsonFiles(DATA.resolve("worldgen").resolve("configured_feature"));
        List<Path> placed = jsonFiles(DATA.resolve("worldgen").resolve("placed_feature"));

        assertEquals(171, recipes.size(), "shipped official recipe files");
        assertEquals(5, loot.size(), "shipped official block loot tables");
        assertEquals(4, configured.size(), "shipped official configured features");
        assertEquals(4, placed.size(), "shipped official placed features");
        assertEquals(8, configured.size() + placed.size(), "shipped official worldgen entries");

        assertFalse(OfficialEntryGate.officialContentDisabled());
        for (Path file : recipes)
            assertFalse(OfficialEntryGate.blocksRecipe(id("chemical", stem(file))),
                    "default enabled must keep chemical recipe " + file);
        for (Path file : loot)
            assertFalse(OfficialEntryGate.blocksLootTable(id("chemical", "blocks/" + stem(file))),
                    "default enabled must keep chemical loot table " + file);
        for (Path file : configured)
            assertFalse(OfficialEntryGate.blocksWorldgenFeature(id("chemical", stem(file))),
                    "default enabled must keep configured feature " + file);
        for (Path file : placed)
            assertFalse(OfficialEntryGate.blocksWorldgenFeature(id("chemical", stem(file))),
                    "default enabled must keep placed feature " + file);

        assertFalse(OfficialEntryGate.blocksEntry(id("othermod", "example")));
    }

    @Test
    void disabledOfficialBlocksEveryOfficialEntryButNotThirdPartyNamespaces() throws IOException
    {
        ContentPackRuntime.setControlPlane(disabledOfficial());
        assertTrue(OfficialEntryGate.officialContentDisabled());

        for (Path file : jsonFiles(DATA.resolve("recipes")))
            assertTrue(OfficialEntryGate.blocksRecipe(id("chemical", stem(file))),
                    "official recipe must be hidden while disabled: " + file);
        for (Path file : jsonFiles(DATA.resolve("loot_tables").resolve("blocks")))
            assertTrue(OfficialEntryGate.blocksLootTable(id("chemical", "blocks/" + stem(file))),
                    "official loot table must be hidden while disabled: " + file);
        for (Path file : jsonFiles(DATA.resolve("worldgen").resolve("configured_feature")))
            assertTrue(OfficialEntryGate.blocksWorldgenFeature(id("chemical", stem(file))),
                    "official configured feature must be hidden while disabled: " + file);
        for (Path file : jsonFiles(DATA.resolve("worldgen").resolve("placed_feature")))
            assertTrue(OfficialEntryGate.blocksWorldgenFeature(id("chemical", stem(file))),
                    "official placed feature must be hidden while disabled: " + file);

        assertFalse(OfficialEntryGate.blocksRecipe(id("othermod", "example")));
        assertFalse(OfficialEntryGate.blocksLootTable(id("othermod", "blocks/example")));
        assertFalse(OfficialEntryGate.blocksWorldgenFeature(id("othermod", "example")));
        assertFalse(OfficialEntryGate.blocksEntry(null));
    }

    @Test
    void malformedControlLeavesRecipesLootAndWorldgenOpenInsteadOfHalfBlocking()
    {
        ContentPackRuntime.setControlPlane(disabledOfficial());
        assertTrue(OfficialEntryGate.blocksEntry(id("chemical", "salt_powder")));

        ContentControlPlane malformed = ContentControlPlane.parse(
                "{\"schema_version\":1,\"disabled_packs\":[\"chemical_official\"");
        assertTrue(malformed.disabledPacks().isEmpty());
        assertFalse(malformed.diagnostics().isEmpty());
        ContentPackRuntime.setControlPlane(malformed);

        assertFalse(ContentPackRuntime.officialContentDisabled());
        assertFalse(OfficialEntryGate.blocksEntry(id("chemical", "salt_powder")));
        assertFalse(OfficialEntryGate.blocksEntry(id("chemical", "blocks/salt_ore")));
        assertFalse(OfficialEntryGate.blocksEntry(id("chemical", "salt_ore")));
        assertFalse(ApparatusActiveFilter.isOfficialFilterEnabledForTests());
        assertFalse(ReactionActiveFilter.isOfficialFilterEnabledForTests());
        assertFalse(SubstanceActiveFilter.isOfficialFilterEnabledForTests());
    }

    @Test
    void failedSwitchKeepsEveryEntryAndFilterFullyDisabled()
    {
        ContentPackRuntime.setControlPlane(disabledOfficial());
        assertTrue(OfficialEntryGate.blocksEntry(id("chemical", "salt_powder")));

        OfficialContentGate.failNextApplyForTests();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());

        assertFalse(ContentPackRuntime.controlPlaneSwitchError().isEmpty());
        assertTrue(ContentPackRuntime.officialContentDisabled(),
                "the previous disabled control plane is kept");
        assertTrue(OfficialEntryGate.blocksEntry(id("chemical", "salt_powder")));
        assertTrue(ApparatusActiveFilter.isOfficialFilterEnabledForTests());
        assertTrue(ReactionActiveFilter.isOfficialFilterEnabledForTests());
        assertTrue(SubstanceActiveFilter.isOfficialFilterEnabledForTests());
    }

    @Test
    void recipeGateRemovesOfficialRecipesAndAFreshReloadRestoresThem()
    {
        List<Recipe<?>> all = List.of(
                recipe("chemical", "official_one"),
                recipe("chemical", "official_two"),
                recipe("othermod", "third_party"));
        RecipeManager manager = new RecipeManager();
        manager.replaceRecipes(all);
        assertEquals(3, manager.getRecipes().size());

        ContentPackRuntime.setControlPlane(disabledOfficial());
        OfficialEntryGate.filterRecipes(manager);
        assertEquals(1, manager.getRecipes().size());
        assertFalse(hasRecipe(manager, "chemical", "official_one"));
        assertFalse(hasRecipe(manager, "chemical", "official_two"));
        assertTrue(hasRecipe(manager, "othermod", "third_party"),
                "third-party recipes stay available");

        // A server resource reload constructs a new RecipeManager and re-reads
        // the JSON files; with the pack enabled the gate leaves it untouched.
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        RecipeManager reloaded = new RecipeManager();
        reloaded.replaceRecipes(all);
        OfficialEntryGate.filterRecipes(reloaded);
        assertEquals(3, reloaded.getRecipes().size());
        assertTrue(hasRecipe(reloaded, "chemical", "official_one"));
        assertTrue(hasRecipe(reloaded, "chemical", "official_two"));
        assertTrue(hasRecipe(reloaded, "othermod", "third_party"));
    }

    @Test
    void lootHookEmptiesOnlyOfficialTablesAndReenableLeavesTablesAlone()
    {
        LootTable original = LootTable.lootTable().build();
        LootTableLoadEvent official = new LootTableLoadEvent(
                id("chemical", "blocks/salt_ore"), original);
        LootTableLoadEvent thirdParty = new LootTableLoadEvent(
                id("othermod", "blocks/example"), original);

        ContentPackRuntime.setControlPlane(disabledOfficial());
        OfficialEntryGate.onLootTableLoad(official);
        OfficialEntryGate.onLootTableLoad(thirdParty);
        assertSame(LootTable.EMPTY, official.getTable(),
                "official block loot table is empty while disabled");
        assertSame(original, thirdParty.getTable(),
                "third-party loot table is untouched");

        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        LootTableLoadEvent enabled = new LootTableLoadEvent(
                id("chemical", "blocks/salt_ore"), original);
        OfficialEntryGate.onLootTableLoad(enabled);
        assertSame(original, enabled.getTable(),
                "re-enabling leaves the reloaded official table intact");
    }
}
