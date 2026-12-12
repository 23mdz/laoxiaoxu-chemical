package com.chemical.chemistry;

import com.chemical.chemistry.hazard.ToxicClass;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V2.3 damage-type suite: the seven shipped datapack entries, their bilingual
 * death messages, and the pure id / class resolution that
 * {@link ChemicalDamage} applies before the registry lookup.
 *
 * <p>The static damage-type key resolves through {@code BuiltInRegistries},
 * which Forge guards behind {@code Bootstrap.isBootstrapped}; the suite runs
 * the shared test bootstrap first (see {@link com.chemical.TestBootstrap}) so
 * it is independent of test-class execution order. The live-registry fallback
 * is covered by {@code ChemicalDamageSelfTest} inside the real server data
 * pack.</p>
 */
class ChemicalDamageTest
{
    private static final String DAMAGE_TYPE_PATH = "data/chemical/damage_type/";
    private static final String EN_US = "assets/chemical/lang/en_us.json";
    private static final String ZH_CN = "assets/chemical/lang/zh_cn.json";
    /** Vanilla 1.20.1 DamageType.scaling values. */
    private static final List<String> SCALINGS =
            List.of("never", "when_caused_by_living_non_player", "always");

    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        com.chemical.TestBootstrap.bootstrapOnce();
    }

    @Test
    void allSevenDamageTypeResourcesExist()
    {
        assertEquals(7, ChemicalDamage.ALL_IDS.size());
        for (String id : ChemicalDamage.ALL_IDS)
            assertNotNull(resource(DAMAGE_TYPE_PATH + id + ".json"),
                    "missing damage type resource for " + id);
    }

    @Test
    void damageTypesFollowThe1201Schema()
    {
        for (String id : ChemicalDamage.ALL_IDS)
        {
            JsonObject json = JsonParser.parseString(
                    resource(DAMAGE_TYPE_PATH + id + ".json")).getAsJsonObject();
            assertEquals("chemical." + id, json.get("message_id").getAsString(),
                    id + " message_id");
            assertEquals("default", json.get("death_message_type").getAsString(),
                    id + " death_message_type");
            assertTrue(SCALINGS.contains(json.get("scaling").getAsString()),
                    id + " scaling");
            assertTrue(json.get("exhaustion").getAsDouble() >= 0.0,
                    id + " exhaustion");
            String effects = json.get("effects").getAsString();
            assertTrue("hurt".equals(effects) || "burning".equals(effects),
                    id + " effects");
        }
    }

    @Test
    void deathMessagesExistInBothLanguages()
    {
        for (String lang : List.of(EN_US, ZH_CN))
        {
            JsonObject json = JsonParser.parseString(resource(lang)).getAsJsonObject();
            for (String id : ChemicalDamage.ALL_IDS)
            {
                String key = "death.attack.chemical." + id;
                assertTrue(json.has(key), lang + " is missing " + key);
                String message = json.get(key).getAsString();
                assertFalse(message.isBlank(), key + " is blank");
                assertTrue(message.contains("%1$s"), key + " does not name the player");
            }
        }
    }

    @Test
    void toxicClassesMapToChemicalDamageTypes()
    {
        Map<ToxicClass, String> expected = Map.of(
                ToxicClass.CORROSIVE_GAS, ChemicalDamage.CHEMICAL_BURN,
                ToxicClass.ASPHYXIANT, ChemicalDamage.CHEMICAL_POISON,
                ToxicClass.NERVE_AGENT, ChemicalDamage.NERVE_AGENT,
                ToxicClass.FLUORIDE, ChemicalDamage.FLUORIDE,
                ToxicClass.PULMONARY_IRRITANT, ChemicalDamage.IRRITANT,
                ToxicClass.SYSTEMIC_POISON, ChemicalDamage.CHEMICAL_POISON,
                ToxicClass.UNKNOWN, ChemicalDamage.CHEMICAL_POISON);
        assertEquals(ToxicClass.values().length, expected.size());
        for (Map.Entry<ToxicClass, String> entry : expected.entrySet())
        {
            assertEquals(entry.getValue(), ChemicalDamage.idFor(entry.getKey()),
                    entry.getKey().key());
            assertTrue(ChemicalDamage.ALL_IDS.contains(entry.getValue()));
        }
        assertEquals(ChemicalDamage.CHEMICAL_POISON, ChemicalDamage.idFor(null),
                "a null class must not guess a mechanism");
    }

    @Test
    void knownIdsResolveToChemicalNamespaceKeys()
    {
        for (String id : ChemicalDamage.ALL_IDS)
        {
            ResourceKey<DamageType> key = ChemicalDamage.keyFor(id);
            assertEquals("chemical", key.location().getNamespace());
            assertEquals(id, key.location().getPath());
            assertEquals("minecraft:damage_type", key.registry().toString());
        }
        assertEquals("chemical:chemical_poison",
                ChemicalDamage.canonicalId(" chemical_poison "));
        assertEquals("chemical:nerve_agent",
                ChemicalDamage.canonicalId("chemical:nerve_agent"));
    }

    @Test
    void blankAndMalformedIdsFallBackToGeneric()
    {
        assertEquals("minecraft:generic", ChemicalDamage.canonicalId(null));
        assertEquals("minecraft:generic", ChemicalDamage.canonicalId(""));
        assertEquals("minecraft:generic", ChemicalDamage.canonicalId("   "));
        assertEquals("minecraft:generic", ChemicalDamage.canonicalId("not valid!"));
        assertEquals("minecraft:generic", ChemicalDamage.canonicalId("chemical:"));
        assertEquals(ChemicalDamage.GENERIC_KEY, ChemicalDamage.keyFor(null));
        assertEquals(ChemicalDamage.GENERIC_KEY, ChemicalDamage.keyFor(""));
        assertEquals(ChemicalDamage.GENERIC_KEY, ChemicalDamage.keyFor("not valid!"));
    }

    @Test
    void unregisteredIdsFallBackToGeneric()
    {
        ResourceKey<DamageType> requested = ChemicalDamage.keyFor("chemical_poison");
        assertEquals(requested, ChemicalDamage.registeredOrGeneric(requested, true));
        assertSame(ChemicalDamage.GENERIC_KEY,
                ChemicalDamage.registeredOrGeneric(requested, false));
        assertSame(ChemicalDamage.GENERIC_KEY,
                ChemicalDamage.registeredOrGeneric(null, true));
        assertSame(ChemicalDamage.GENERIC_KEY,
                ChemicalDamage.registeredOrGeneric(ChemicalDamage.keyFor("no_such_type"), false));
    }

    @Test
    void genericKeyIsMinecraftGeneric()
    {
        assertEquals("minecraft", ChemicalDamage.GENERIC_KEY.location().getNamespace());
        assertEquals("generic", ChemicalDamage.GENERIC_KEY.location().getPath());
        assertEquals("minecraft:generic", ChemicalDamage.GENERIC);
    }

    private static String resource(String path)
    {
        try (InputStream in = ChemicalDamageTest.class.getClassLoader()
                .getResourceAsStream(path))
        {
            if (in == null) return null;
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + path, e);
        }
    }
}
