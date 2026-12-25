package com.chemical.apparatus;

import com.chemical.content.ApparatusActiveFilter;
import com.chemical.content.ContentAvailability;
import com.chemical.content.ContentControlPlane;
import com.chemical.content.ContentOwnership;
import com.chemical.content.ContentPackRuntime;
import com.chemical.content.PackIdentity;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.route.RouteEquipment;
import com.chemical.reaction.route.RouteStep;
import com.chemical.reaction.route.RouteTestSupport;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-2 apparatus active-filter slice, including the P3b-5a control-plane
 * switch. The official-apparatus filter hides official apparatus from the
 * active catalog by provider ownership while the registration shell (107
 * types, 71 non-family legacy variants), family/alias metadata and old-NBT
 * fallbacks stay complete. Default state, the control plane and visible-entry
 * rules stay consistent.
 */
class ApparatusActiveFilterTest
{
    private static final String RESOURCE_DIR = "/assets/chemical/apparatus/";

    private static JsonElement document(String name) throws IOException
    {
        try (InputStream in = ApparatusActiveFilterTest.class
                .getResourceAsStream(RESOURCE_DIR + name))
        {
            assertNotNull(in, "missing bundled resource " + RESOURCE_DIR + name);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Path mainSource(String relative)
    {
        Path direct = Path.of("src", "main", "java", relative);
        if (Files.isRegularFile(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/java").resolve(relative);
            if (Files.isRegularFile(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate " + relative + " from "
                + Path.of("").toAbsolutePath());
    }

    private static Set<String> familyIds() throws IOException
    {
        Set<String> ids = new LinkedHashSet<>();
        for (JsonElement el : document("families.json").getAsJsonObject().getAsJsonArray("families"))
            ids.add(el.getAsJsonObject().get("id").getAsString());
        return ids;
    }

    private static Set<String> aliasIds() throws IOException
    {
        return new LinkedHashSet<>(document("aliases.json").getAsJsonObject()
                .getAsJsonObject("aliases").keySet());
    }

    @BeforeEach
    void loadBundledData()
    {
        ApparatusActiveFilter.setOfficialFilterEnabledForTests(false);
        ApparatusRegistry.clearTables();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        try
        {
            JsonArray builtin = document("builtin.json").getAsJsonArray();
            for (JsonElement el : builtin)
                ApparatusRegistry.register(ApparatusRegistry.parseApparatus(el.getAsJsonObject()));
            ApparatusRegistry.loadFamilies(
                    document("families.json").getAsJsonObject().getAsJsonArray("families"));
            ApparatusRegistry.loadAliases(
                    document("aliases.json").getAsJsonObject().getAsJsonObject("aliases"));
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot load bundled apparatus data", e);
        }
    }

    @AfterEach
    void reset()
    {
        ApparatusActiveFilter.setOfficialFilterEnabledForTests(false);
        ApparatusRegistry.clearTables();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
    }

    @Test
    void defaultStateKeeps107ActiveTypes36Families99AliasesAnd71LegacyVariants() throws IOException
    {
        assertFalse(ApparatusActiveFilter.isOfficialFilterEnabledForTests(),
                "the internal filter is off by default");
        assertEquals(107, ApparatusRegistry.all().size(), "99 variants + 8 family-only ids");
        assertEquals(107, ApparatusRegistry.sorted().size());
        assertEquals(107, ApparatusRegistry.registrationCatalog().size());
        assertEquals(36, ApparatusRegistry.families().size());
        assertEquals(99, aliasIds().size());
        Set<String> families = familyIds();
        long nonFamily = ApparatusRegistry.registrationCatalog().stream()
                .filter(type -> !families.contains(type.id())).count();
        assertEquals(71, nonFamily, "71 legacy variants stay registered");
        assertTrue(ApparatusRegistry.get("beaker").isPresent());
        assertTrue(ApparatusRegistry.get("round_flask").isPresent());

        assertEquals(107, ContentOwnership.officialIds(ContentOwnership.Kind.APPARATUS).size());
        ContentAvailability.Status beaker =
                ContentAvailability.status(ContentOwnership.Kind.APPARATUS, "beaker");
        assertEquals(ContentOwnership.Provider.OFFICIAL, beaker.provider());
        assertTrue(beaker.present());
        assertTrue(beaker.enabled());
        assertTrue(beaker.available());
    }

    @Test
    void internalFilterHidesOfficialActiveApparatusButKeepsRegistrationShellAndMetadata() throws IOException
    {
        ApparatusActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(ApparatusActiveFilter.isOfficialFilterEnabledForTests());
        assertTrue(ApparatusRegistry.all().isEmpty(),
                "all 107 bundled types are official provider content");
        assertTrue(ApparatusRegistry.sorted().isEmpty());
        assertTrue(ApparatusRegistry.families().isEmpty());
        assertTrue(ApparatusRegistry.get("beaker").isEmpty());
        assertTrue(ApparatusRegistry.get("round_flask").isEmpty());
        assertTrue(ApparatusRegistry.get("hydrometer").isEmpty());
        assertTrue(ApparatusRegistry.getOrAlias("gauge").isEmpty());
        assertTrue(ApparatusRegistry.variantsOf("gauge").isEmpty());
        assertEquals("beaker",
                ApparatusRegistry.resolve("multi_neck_flask", "drop_funnel").id(),
                "old variant NBT falls back to the registration-shell beaker");

        assertEquals(107, ApparatusRegistry.registrationCatalog().size(),
                "the registration shell keeps all 107 types");
        ApparatusRegistry.Snapshot snapshot = ApparatusRegistry.snapshot();
        assertEquals(107, snapshot.registered().size());
        assertEquals(107, snapshot.types().size(),
                "the raw transaction snapshot still holds the complete table");
        assertEquals(36, snapshot.familyVariants().size());
        assertEquals(99, snapshot.aliases().size());
        Set<String> families = familyIds();
        long nonFamily = ApparatusRegistry.registrationCatalog().stream()
                .filter(type -> !families.contains(type.id())).count();
        assertEquals(71, nonFamily, "71 legacy variant shells stay registered");

        assertEquals("gauge", ApparatusRegistry.familyOf("hydrometer").orElse(""));
        assertEquals("thermometer", ApparatusRegistry.baseVariantOf("gauge"));
        assertTrue(ApparatusRegistry.sameVariant("gauge", "thermometer"));
        assertFalse(ApparatusRegistry.sameVariant("hydrometer", "thermometer"));
        assertEquals("beaker", assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback("missing")).id());
        assertEquals("beaker", assertDoesNotThrow(() -> ApparatusRegistry.getOrFallback(null)).id());

        ContentAvailability.Status beaker =
                ContentAvailability.status(ContentOwnership.Kind.APPARATUS, "beaker");
        assertEquals(ContentOwnership.Provider.OFFICIAL, beaker.provider(),
                "ownership is not changed by the active filter");
        assertFalse(beaker.present(), "active view reflects the internal filter");
        assertTrue(beaker.enabled(), "the user control plane is unchanged");
        assertFalse(beaker.available());
        assertEquals(107, ContentOwnership.officialIds(ContentOwnership.Kind.APPARATUS).size());
        assertEquals(107, ContentOwnership.providers(ContentOwnership.Kind.APPARATUS).size(),
                "ownership still lists all 107 official ids after the active filter");
    }

    @Test
    void disablingTheInternalFilterRestoresTheDefaultActiveState()
    {
        ApparatusActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(ApparatusRegistry.all().isEmpty());

        ApparatusActiveFilter.setOfficialFilterEnabledForTests(false);
        assertFalse(ApparatusActiveFilter.isOfficialFilterEnabledForTests());
        assertEquals(107, ApparatusRegistry.all().size());
        assertEquals(107, ApparatusRegistry.sorted().size());
        assertEquals(36, ApparatusRegistry.families().size());
        assertTrue(ApparatusRegistry.get("beaker").isPresent());
        assertTrue(ApparatusRegistry.get("hydrometer").isPresent());
        ContentAvailability.Status beaker =
                ContentAvailability.status(ContentOwnership.Kind.APPARATUS, "beaker");
        assertTrue(beaker.present());
        assertTrue(beaker.enabled());
        assertTrue(beaker.available());
    }

    @Test
    void disabledOfficialPackDrivesTheActiveFilterAndReEnableRestores() throws IOException
    {
        ContentPackRuntime.setControlPlane(ContentControlPlane.of(
                List.of(PackIdentity.BASE_OFFICIAL_ID), List.of(), true));
        assertTrue(ContentPackRuntime.controlPlane().isPackDisabled(PackIdentity.BASE_OFFICIAL_ID));
        assertTrue(ApparatusActiveFilter.isOfficialFilterEnabledForTests(),
                "P3b-5a: disabled_packs drives the official apparatus active filter");
        assertTrue(ApparatusRegistry.all().isEmpty());
        assertTrue(ApparatusRegistry.families().isEmpty());
        assertEquals(107, ApparatusRegistry.registrationCatalog().size(),
                "the Forge registration shell keeps every item/block id");
        Set<String> families = familyIds();
        assertEquals(71, ApparatusRegistry.registrationCatalog().stream()
                .filter(type -> !families.contains(type.id())).count(),
                "71 non-family legacy variants stay registered");
        assertEquals("beaker", ApparatusRegistry.getOrFallback("round_flask").id(),
                "old NBT ids resolve through the registration shell, never throw");

        ContentAvailability.Status beaker =
                ContentAvailability.status(ContentOwnership.Kind.APPARATUS, "beaker");
        assertEquals(ContentOwnership.Provider.OFFICIAL, beaker.provider());
        assertFalse(beaker.present(), "the active view hides official apparatus");
        assertFalse(beaker.enabled());
        assertFalse(beaker.available());
        assertEquals(107, ContentOwnership.officialIds(ContentOwnership.Kind.APPARATUS).size(),
                "ownership is unchanged by the active filter");

        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        assertFalse(ApparatusActiveFilter.isOfficialFilterEnabledForTests());
        assertEquals(107, ApparatusRegistry.all().size());
        assertEquals(36, ApparatusRegistry.families().size());
        assertTrue(ApparatusRegistry.get("beaker").isPresent());
        assertTrue(ApparatusRegistry.get("hydrometer").isPresent());
    }

    @Test
    void p3b1FallbacksStillWorkWithTheFilterEnabled()
    {
        ApparatusActiveFilter.setOfficialFilterEnabledForTests(true);
        assertEquals("beaker", ApparatusRegistry.getOrFallback("no_such_apparatus").id(),
                "populated registration shell falls back to beaker, never throws");
        assertEquals("beaker",
                ApparatusRegistry.resolve("round_flask", "multi_neck_flask").id());

        ApparatusRegistry.clearTables();
        ApparatusType placeholder = assertDoesNotThrow(
                () -> ApparatusRegistry.getOrFallback("no_such_apparatus"));
        assertSame(ApparatusRegistry.PLACEHOLDER, placeholder,
                "empty shell + empty active table uses the fixed placeholder");
        assertEquals(ApparatusRegistry.PLACEHOLDER_ID, placeholder.id());
    }

    @Test
    void visibleListingRulesHideLegacyAndFilteredApparatusWithNoEarlyReturn() throws IOException
    {
        assertEquals(36, ApparatusVisibility.activeFamilyIds().size());
        assertEquals(71, ApparatusVisibility.hiddenRegistrationIds().size());
        assertFalse(ApparatusVisibility.isHiddenForListing("flask"),
                "an active family remains listed");
        assertTrue(ApparatusVisibility.isHiddenForListing("round_flask"),
                "a legacy variant stays hidden");
        assertTrue(ApparatusVisibility.isHiddenForListing("reagent_bottle"));
        assertFalse(ApparatusVisibility.isHiddenForListing(""));

        ApparatusActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(ApparatusVisibility.activeFamilyIds().isEmpty());
        assertEquals(107, ApparatusVisibility.hiddenRegistrationIds().size(),
                "an empty family set hides every registration-shell id");
        for (ApparatusType type : ApparatusRegistry.registrationCatalog())
            assertTrue(ApparatusVisibility.isHiddenForListing(type.id()), type.id());
    }

    @Test
    void routeEquipmentDoesNotAdvertiseInactiveKnownApparatus()
    {
        Reaction reactor = RouteTestSupport.reaction("p3b2_reactor", "a", "b",
                List.of("REACTOR"), 20.0, 200.0);
        RouteStep step = RouteStep.forward(reactor);
        assertEquals(List.of("flask"), RouteEquipment.forStep(step));

        ApparatusActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(RouteEquipment.forStep(step).isEmpty(),
                "an inactive official apparatus is not advertised as usable equipment");
        Reaction custom = RouteTestSupport.reaction("p3b2_custom", "a", "b",
                List.of("P3B2_CUSTOM_FLAG"), 20.0, 200.0);
        assertEquals(List.of("p3b2_custom_flag"),
                RouteEquipment.forStep(RouteStep.forward(custom)),
                "unknown vessel flags are still surfaced by their own id");

        ApparatusActiveFilter.setOfficialFilterEnabledForTests(false);
        assertEquals(List.of("flask"), RouteEquipment.forStep(step),
                "turning the switch off restores the advice");
    }

    @Test
    void interactionSpecialCasesRequireAnActiveApparatusDefinition()
    {
        assertTrue(ApparatusInteractionRules.isAlcoholLamp("alcohol_lamp"));
        assertTrue(ApparatusInteractionRules.isMortar("mortar"));
        assertTrue(ApparatusInteractionRules.isBurette("burette"));
        assertTrue(ApparatusInteractionRules.isBurette("acid_burette"));
        assertTrue(ApparatusInteractionRules.isDosingFunnel("drop_funnel"));
        assertTrue(ApparatusInteractionRules.isDosingFunnel("pressure_equalizing_funnel"));
        assertTrue(ApparatusInteractionRules.isIndicator("litmus_paper"));
        assertTrue(ApparatusInteractionRules.isIndicator("phenolphthalein"));
        assertTrue(ApparatusInteractionRules.isDensityInstrument("hydrometer"));
        assertTrue(ApparatusInteractionRules.isDensityInstrument("saccharimeter"));
        assertFalse(ApparatusInteractionRules.isDensityInstrument("gauge"));
        assertFalse(ApparatusInteractionRules.isBurette("not_a_burette_id"));

        ApparatusActiveFilter.setOfficialFilterEnabledForTests(true);
        assertFalse(ApparatusInteractionRules.isAlcoholLamp("alcohol_lamp"));
        assertFalse(ApparatusInteractionRules.isMortar("mortar"));
        assertFalse(ApparatusInteractionRules.isBurette("burette"));
        assertFalse(ApparatusInteractionRules.isBurette("acid_burette"));
        assertFalse(ApparatusInteractionRules.isDosingFunnel("drop_funnel"));
        assertFalse(ApparatusInteractionRules.isDosingFunnel("pressure_equalizing_funnel"));
        assertFalse(ApparatusInteractionRules.isIndicator("litmus_paper"));
        assertFalse(ApparatusInteractionRules.isIndicator("phenolphthalein"));
        assertFalse(ApparatusInteractionRules.isDensityInstrument("hydrometer"));
        assertFalse(ApparatusInteractionRules.isDensityInstrument("saccharimeter"));
    }

    @Test
    void visibleEntryPointsUseTheSharedActiveRules() throws IOException
    {
        String tab = Files.readString(mainSource("com/chemical/apparatus/ApparatusCreativeTabFilter.java"),
                StandardCharsets.UTF_8);
        assertTrue(tab.contains("ApparatusVisibility.activeFamilyIds()"));
        assertTrue(tab.contains("ApparatusRegistry.registrationCatalog()"));
        assertTrue(tab.contains("ApparatusVisibility.isHiddenForListing("));
        assertFalse(tab.contains("if (familyIds.isEmpty()) return;"),
                "empty families must hide every apparatus stack, not early-return");

        String jei = Files.readString(mainSource("com/chemical/compat/jei/ChemicalJeiPlugin.java"),
                StandardCharsets.UTF_8);
        assertTrue(jei.contains("ApparatusVisibility.hiddenRegistrationIds()"));
        assertTrue(jei.contains("ApparatusRegistry.get(apparatusId).isEmpty()"),
                "JEI catalysts and diagnostics are gated on the active catalog");

        String commands = Files.readString(mainSource("com/chemical/command/ChemicalCommands.java"),
                StandardCharsets.UTF_8);
        assertTrue(commands.contains("ApparatusRegistry.get(\"reagent_bottle\").isEmpty()"),
                "give substance no longer hands out an inactive reagent bottle");
        assertTrue(commands.contains("ApparatusRegistry.get(id)"));

        String route = Files.readString(mainSource("com/chemical/reaction/route/RouteEquipment.java"),
                StandardCharsets.UTF_8);
        assertTrue(route.contains("hasRegistrationShell"));

        String interaction = Files.readString(mainSource("com/chemical/interaction/VesselInteractions.java"),
                StandardCharsets.UTF_8);
        assertTrue(interaction.contains("ApparatusInteractionRules.isDensityInstrument"));
        assertTrue(interaction.contains("ApparatusInteractionRules.isMortar"));
        assertTrue(interaction.contains("ApparatusInteractionRules.isIndicator"));
        assertTrue(interaction.contains("ApparatusInteractionRules.isBurette"));
        assertTrue(interaction.contains("ApparatusInteractionRules.isDosingFunnel"));

        String vessel = Files.readString(mainSource("com/chemical/blockentity/VesselBlockEntity.java"),
                StandardCharsets.UTF_8);
        assertTrue(vessel.contains("ApparatusInteractionRules.isAlcoholLamp"));
        assertTrue(vessel.contains("ApparatusInteractionRules.isDosingFunnel"));
        assertTrue(vessel.contains("ApparatusRegistry.get(\"valve\").isPresent()"));
        assertTrue(vessel.contains("ApparatusRegistry.get(apparatusId).isEmpty()"),
                "old mounted attachments require an active definition");
    }
}
