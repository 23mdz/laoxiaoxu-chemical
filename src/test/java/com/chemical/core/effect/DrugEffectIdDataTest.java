package com.chemical.core.effect;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.3c: every mob-effect id authored in {@code data/chemical/effects/drugs.json}
 * must exist in the 1.20.1 vanilla registry.
 *
 * <p>The V1.3a table briefly used attribute-ish names ({@code damage_boost},
 * {@code dig_speed}, ...) instead of mob effects. Nothing failed until a player
 * drank a drug, because the JSON loader is deliberately tolerant. This test reads
 * the shipped file directly (not the classpath copy), bootstraps the vanilla
 * registries once, and lists every unknown id together with its JSON path.
 * A JSON {@code null} is the only allowed way to omit an effect.</p>
 */
class DrugEffectIdDataTest
{
    /** Authored references in the shipped table; guards the walker against a path/format change. */
    private static final int MIN_REFERENCES = 160;
    private static final int MIN_NON_NULL_REFERENCES = 150;

    private static final Path DRUGS_JSON = locateDrugsJson();

    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        // Forge patches Bootstrap.bootStrap() so that it ends with
        // NetworkHooks.init(); those network classes are not usable in a plain
        // test JVM (the remapped NetworkEvent has no no-arg constructor). Flip the
        // bootstrap guard MappedRegistry checks, then run the vanilla registry
        // population step that Bootstrap would have run before NetworkHooks.
        Field bootstrapped = Bootstrap.class.getDeclaredField("isBootstrapped");
        bootstrapped.setAccessible(true);
        bootstrapped.setBoolean(null, true);
        SharedConstants.tryDetectVersion();
        BuiltInRegistries.bootStrap();
    }

    @Test
    void everyAuthoredMobEffectIdExistsInTheVanillaRegistry() throws IOException
    {
        JsonElement root = JsonParser.parseString(Files.readString(DRUGS_JSON, StandardCharsets.UTF_8));
        List<EffectReference> references = collectEffectReferences(root);
        assertTrue(references.size() >= MIN_REFERENCES,
                "expected at least " + MIN_REFERENCES + " effect references in " + DRUGS_JSON
                        + " but parsed " + references.size() + "; the table schema or walker changed");

        long nonNull = references.stream().filter(reference -> !reference.isNull()).count();
        assertTrue(nonNull >= MIN_NON_NULL_REFERENCES,
                "expected at least " + MIN_NON_NULL_REFERENCES + " non-null effect ids but parsed " + nonNull);

        Map<String, List<String>> unknown = unknownEffectIds(references);
        assertTrue(unknown.isEmpty(), () -> describeUnknownIds(unknown));
    }

    @Test
    void unknownIdsAreReportedWithTheirJsonPath()
    {
        JsonElement root = JsonParser.parseString("""
                {
                  "dimensions": [
                    {"id": "probe", "withdrawal_effect": null,
                     "levels": [
                       {"level": 1,
                        "effect": "minecraft:speed",
                        "extra_effects": [{"effect": "minecraft:damage_boost", "amplifier": 0}],
                        "cures": ["minecraft:dig_speed"],
                        "side_effect": "minecraft:haste"},
                       {"level": 2,
                        "effect": null,
                        "extra_effects": [],
                        "cures": [],
                        "side_effect": null}
                     ]}
                  ]
                }
                """);
        List<EffectReference> references = collectEffectReferences(root);
        assertEquals(7, references.size(),
                "2 effect + 1 extra_effect + 1 cure + 2 side_effect + 1 withdrawal_effect");

        Map<String, List<String>> unknown = unknownEffectIds(references);
        assertEquals(Set.of("minecraft:damage_boost", "minecraft:dig_speed"), unknown.keySet());
        assertEquals(List.of("$.dimensions[0].levels[0].extra_effects[0].effect"),
                unknown.get("minecraft:damage_boost"));
        assertEquals(List.of("$.dimensions[0].levels[0].cures[0]"),
                unknown.get("minecraft:dig_speed"));
    }

    // ------------------------------------------------------------------
    // JSON walker
    // ------------------------------------------------------------------

    private static List<EffectReference> collectEffectReferences(JsonElement root)
    {
        List<EffectReference> references = new ArrayList<>();
        collectEffectReferences(root, "$", references);
        return references;
    }

    private static void collectEffectReferences(JsonElement element, String path,
            List<EffectReference> references)
    {
        if (element.isJsonObject())
        {
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
            {
                String key = entry.getKey();
                String childPath = path + "." + key;
                if (EFFECT_FIELDS.contains(key))
                {
                    addReference(childPath, entry.getValue(), references);
                    continue;
                }
                if ("cures".equals(key) && entry.getValue().isJsonArray())
                {
                    int index = 0;
                    for (JsonElement cure : entry.getValue().getAsJsonArray())
                    {
                        addReference(childPath + "[" + index + "]", cure, references);
                        index++;
                    }
                    continue;
                }
                collectEffectReferences(entry.getValue(), childPath, references);
            }
        }
        else if (element.isJsonArray())
        {
            int index = 0;
            for (JsonElement child : element.getAsJsonArray())
            {
                collectEffectReferences(child, path + "[" + index + "]", references);
                index++;
            }
        }
    }

    private static final Set<String> EFFECT_FIELDS =
            Set.of("effect", "side_effect", "withdrawal_effect");

    private static void addReference(String path, JsonElement value, List<EffectReference> references)
    {
        if (value.isJsonNull())
        {
            references.add(new EffectReference(path, null, true));
        }
        else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString())
        {
            references.add(new EffectReference(path, value.getAsString(), false));
        }
        else
        {
            // Not even a string: keep the raw JSON so it shows up as an unknown id.
            references.add(new EffectReference(path, value.toString(), false));
        }
    }

    // ------------------------------------------------------------------
    // registry validation
    // ------------------------------------------------------------------

    private static Map<String, List<String>> unknownEffectIds(List<EffectReference> references)
    {
        Map<String, List<String>> unknown = new TreeMap<>();
        for (EffectReference reference : references)
        {
            if (reference.isNull())
            {
                continue; // the only legal way to say "no effect"
            }
            if (!isRegisteredMobEffect(reference.id()))
            {
                unknown.computeIfAbsent(reference.id(), ignored -> new ArrayList<>())
                        .add(reference.path());
            }
        }
        return unknown;
    }

    @SuppressWarnings("deprecation") // Forge deprecates direct BuiltInRegistries access; this test is vanilla-only.
    private static boolean isRegisteredMobEffect(String id)
    {
        // Only vanilla ids can be verified without a mod registry; null is the
        // sole permitted alternative, so a foreign namespace is unknown here.
        if (id == null || !id.startsWith("minecraft:"))
        {
            return false;
        }
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location != null && BuiltInRegistries.MOB_EFFECT.get(location) != null;
    }

    private static String describeUnknownIds(Map<String, List<String>> unknown)
    {
        StringBuilder message = new StringBuilder("drugs.json references ")
                .append(unknown.values().stream().mapToInt(List::size).sum())
                .append(" mob-effect id(s) absent from BuiltInRegistries.MOB_EFFECT (1.20.1):");
        unknown.forEach((id, paths) -> paths.forEach(path -> message.append("\n  ")
                .append(id).append(" at ").append(path)));
        return message.append("\nOnly a JSON null may omit an effect; every non-null value must be ")
                .append("a registered minecraft:* mob effect. Fix the data, never this assertion.")
                .toString();
    }

    // ------------------------------------------------------------------
    // paths
    // ------------------------------------------------------------------

    private static Path locateDrugsJson()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical", "effects", "drugs.json");
        if (Files.isRegularFile(direct))
        {
            return direct;
        }
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve(
                    "src/main/resources/data/chemical/effects/drugs.json");
            if (Files.isRegularFile(nested))
            {
                return nested;
            }
        }
        throw new IllegalStateException(
                "cannot locate drugs.json from " + Path.of("").toAbsolutePath());
    }

    /** One JSON occurrence of a mob-effect id; {@code id} is null only for JSON null. */
    private record EffectReference(String path, String id, boolean isNull)
    {
    }
}
