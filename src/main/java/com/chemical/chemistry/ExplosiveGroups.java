package com.chemical.chemistry;

import com.chemical.ChemicalMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.ModList;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Combustion enthalpies of the flammable gases, converted to the TNT
 * equivalent mass that {@link ExplosionSafety} uses. A gas contributes
 * {@code tnt_kg_per_mol} kilograms of TNT per mole burned; with TNT at
 * 4184 kJ/kg (4.184 MJ/kg) that is simply the molar combustion enthalpy
 * divided by 4184.
 *
 * <p>JSON (data/chemical/explosive_groups.json):
 * {@code [{"substance":"methane","combustion_enthalpy_kj_per_mol":890,
 * "tnt_kg_per_mol":0.2127,"source":"NIST/CRC (approximate)",
 * "confidence":"ESTIMATED"}]}</p>
 *
 * <p>The table is loaded lazily from the mod resources and is deliberately
 * tolerant: a missing or corrupt file leaves the table empty and every lookup
 * falls back to 0 kg (no blast), so a broken data pack can never crash the
 * server or turn a vent into an explosion.</p>
 */
public final class ExplosiveGroups
{
    /** TNT detonation energy, kJ per kg (4.184 MJ/kg). */
    public static final double TNT_KJ_PER_KG = 4184.0;

    public record Group(String substance, double combustionEnthalpyKjPerMol,
                        double tntKgPerMol, String source, String confidence)
    {
    }

    private static final Map<String, Group> GROUPS = new HashMap<>();
    private static volatile boolean loaded = false;

    private ExplosiveGroups()
    {
    }

    /** TNT-equivalent kilograms per mole of {@code substanceId}; 0 when unknown. */
    public static double tntKgPerMol(String substanceId)
    {
        if (substanceId == null) return 0.0;
        ensureLoaded();
        Group group = GROUPS.get(substanceId);
        return group == null ? 0.0 : group.tntKgPerMol();
    }

    public static Optional<Group> get(String substanceId)
    {
        ensureLoaded();
        return Optional.ofNullable(GROUPS.get(substanceId));
    }

    public static Collection<Group> all()
    {
        ensureLoaded();
        return java.util.List.copyOf(GROUPS.values());
    }

    public static boolean isEmpty()
    {
        ensureLoaded();
        return GROUPS.isEmpty();
    }

    public static void register(Group group)
    {
        if (group == null || group.substance() == null || group.substance().isBlank()) return;
        if (!Double.isFinite(group.combustionEnthalpyKjPerMol())
                || group.combustionEnthalpyKjPerMol() <= 0) return;
        if (!Double.isFinite(group.tntKgPerMol()) || group.tntKgPerMol() <= 0) return;
        GROUPS.put(group.substance(), group);
    }

    private static void ensureLoaded()
    {
        if (!loaded) loadBuiltin();
    }

    public static synchronized void loadBuiltin()
    {
        if (loaded) return;
        loaded = true;

        Path file = null;
        try
        {
            file = ModList.get().getModFileById(ChemicalMod.MODID).getFile()
                    .findResource("data", "chemical", "explosive_groups.json");
        }
        catch (RuntimeException e)
        {
            ChemicalMod.LOGGER.warn("Cannot resolve explosive groups from the mod file: {}", e.toString());
        }
        if (file != null && Files.isRegularFile(file))
        {
            loadFile(file);
            return;
        }
        loadClasspathResource();
    }

    private static void loadFile(Path path)
    {
        try
        {
            loadJson(Files.readString(path), path.toString());
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad explosive groups file {}", path, e);
        }
    }

    private static void loadClasspathResource()
    {
        try (var in = ExplosiveGroups.class.getResourceAsStream("/data/chemical/explosive_groups.json"))
        {
            if (in == null)
            {
                ChemicalMod.LOGGER.warn("Explosive groups data is missing; over-pressure explosions fall back to venting");
                return;
            }
            loadJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), "classpath resource");
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Failed to load explosive groups from the classpath", e);
        }
    }

    private static void loadJson(String json, String where)
    {
        var root = JsonParser.parseString(json);
        JsonArray arr;
        if (root.isJsonArray())
            arr = root.getAsJsonArray();
        else
        {
            JsonObject object = root.getAsJsonObject();
            JsonElement groups = object.has("explosive_groups")
                    ? object.get("explosive_groups") : object.get("groups");
            arr = groups == null ? null : groups.getAsJsonArray();
        }
        if (arr == null) throw new IllegalArgumentException("missing explosive_groups array");

        int count = 0;
        for (JsonElement element : arr)
        {
            try
            {
                JsonObject o = element.getAsJsonObject();
                if (!o.has("substance") || !o.has("combustion_enthalpy_kj_per_mol"))
                {
                    ChemicalMod.LOGGER.warn("Ignoring explosive group without substance/enthalpy in {}", where);
                    continue;
                }
                String substance = o.get("substance").getAsString();
                double enthalpy = o.get("combustion_enthalpy_kj_per_mol").getAsDouble();
                double tnt = o.has("tnt_kg_per_mol")
                        ? o.get("tnt_kg_per_mol").getAsDouble()
                        : enthalpy / TNT_KJ_PER_KG;
                String source = o.has("source") ? o.get("source").getAsString() : "";
                String confidence = o.has("confidence") ? o.get("confidence").getAsString() : "ESTIMATED";
                if (substance.isBlank() || !Double.isFinite(enthalpy) || enthalpy <= 0
                        || !Double.isFinite(tnt) || tnt <= 0)
                {
                    ChemicalMod.LOGGER.warn("Ignoring explosive group entry with bad values in {}", where);
                    continue;
                }
                register(new Group(substance, enthalpy, tnt, source, confidence));
                count++;
            }
            catch (RuntimeException e)
            {
                ChemicalMod.LOGGER.warn("Ignoring malformed explosive group entry in {}", where, e);
            }
        }
        ChemicalMod.LOGGER.info("Loaded {} explosive groups from {}", count, where);
    }

    /** Clears cached data and reloads the builtin table (for /chemistry reload). */
    public static synchronized void reload()
    {
        GROUPS.clear();
        loaded = false;
        loadBuiltin();
    }
}
