package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.chemistry.ChemicalDamage;
import com.chemical.chemistry.hazard.ToxicClass;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.monster.Zombie;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * V2.3 SELFTEST guard for the chemical damage types. The JUnit
 * {@code ChemicalDamageTest} checks the shipped JSON, the translations and the
 * pure id/class rules in a plain JVM; this suite runs inside the real server
 * data pack, so it proves the seven damage types actually loaded into the
 * level's registry and that {@link ChemicalDamage#source} resolves them and
 * falls back to {@code minecraft:generic} for unknown ids.
 */
public final class ChemicalDamageSelfTest
{
    private static final String EN_US = "assets/chemical/lang/en_us.json";
    private static final String ZH_CN = "assets/chemical/lang/zh_cn.json";

    private ChemicalDamageSelfTest()
    {
    }

    private static int failures;

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            failures++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run(ServerLevel level)
    {
        failures = 0;
        registered(level);
        sources(level);
        classMapping();
        language();
        return failures;
    }

    private static void registered(ServerLevel level)
    {
        var registry = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE);
        for (String id : ChemicalDamage.ALL_IDS)
        {
            check("damage type chemical:" + id + " is registered in the server data pack",
                    registry.getHolder(ChemicalDamage.keyFor(id)).isPresent());
        }
    }

    private static void sources(ServerLevel level)
    {
        for (String id : ChemicalDamage.ALL_IDS)
        {
            DamageSource source = ChemicalDamage.source(level, id, null);
            check("chemical:" + id + " source reports the chemical." + id + " death message",
                    ("chemical." + id).equals(source.getMsgId()));
        }
        check("unknown damage type falls back to minecraft:generic",
                "generic".equals(ChemicalDamage.source(
                        level, "chemical:not_a_damage_type", null).getMsgId()));
        check("blank damage type falls back to minecraft:generic",
                "generic".equals(ChemicalDamage.source(level, "", null).getMsgId()));
        check("malformed damage type falls back to minecraft:generic",
                "generic".equals(ChemicalDamage.source(level, "not valid!", null).getMsgId()));
        Zombie cause = new Zombie(level);
        check("a known source keeps its credited cause entity",
                ChemicalDamage.source(level, ChemicalDamage.NERVE_AGENT, cause).getEntity() == cause);
    }

    private static void classMapping()
    {
        check("corrosive_gas maps to chemical_burn",
                ChemicalDamage.CHEMICAL_BURN.equals(ChemicalDamage.idFor(ToxicClass.CORROSIVE_GAS)));
        check("asphyxiant maps to chemical_poison",
                ChemicalDamage.CHEMICAL_POISON.equals(ChemicalDamage.idFor(ToxicClass.ASPHYXIANT)));
        check("nerve_agent maps to nerve_agent",
                ChemicalDamage.NERVE_AGENT.equals(ChemicalDamage.idFor(ToxicClass.NERVE_AGENT)));
        check("fluoride maps to fluoride",
                ChemicalDamage.FLUORIDE.equals(ChemicalDamage.idFor(ToxicClass.FLUORIDE)));
        check("pulmonary_irritant maps to irritant",
                ChemicalDamage.IRRITANT.equals(
                        ChemicalDamage.idFor(ToxicClass.PULMONARY_IRRITANT)));
        check("systemic_poison maps to chemical_poison",
                ChemicalDamage.CHEMICAL_POISON.equals(
                        ChemicalDamage.idFor(ToxicClass.SYSTEMIC_POISON)));
        check("unknown class falls back to chemical_poison",
                ChemicalDamage.CHEMICAL_POISON.equals(ChemicalDamage.idFor(ToxicClass.UNKNOWN)));
    }

    private static void language()
    {
        check("en_us carries all seven chemical death messages",
                deathMessagesResolvable(EN_US) == ChemicalDamage.ALL_IDS.size());
        check("zh_cn carries all seven chemical death messages",
                deathMessagesResolvable(ZH_CN) == ChemicalDamage.ALL_IDS.size());
    }

    private static int deathMessagesResolvable(String path)
    {
        try (InputStream in = ChemicalDamageSelfTest.class.getClassLoader()
                .getResourceAsStream(path))
        {
            if (in == null) return 0;
            JsonObject lang = JsonParser.parseString(
                    new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            int found = 0;
            for (String id : ChemicalDamage.ALL_IDS)
                if (lang.has("death.attack.chemical." + id)) found++;
            return found;
        }
        catch (IOException | RuntimeException e)
        {
            ChemicalMod.LOGGER.error("cannot read language file {}", path, e);
            return 0;
        }
    }
}
