package com.chemical.compat;

import com.chemical.ChemicalMod;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Optional Create integration (stage 6). The mod never hard-depends on Create:
 * the layer activates only when Create is loaded and maps its rotational speed
 * to stirring RPM / pump flow through a JSON mapping file. Binding to Create's
 * capability API is intentionally left to a version-pinned module so the base
 * jar keeps building without Create.
 *
 * <p>Mapping file: {@code config/chemical/compat/create.json}</p>
 * <pre>
 * {"rpm_per_rotation": 1.0, "pump_ml_per_tick_per_rpm": 0.01}
 * </pre>
 */
public final class CreateCompat
{
    public static final double DEFAULT_RPM_PER_ROTATION = 1.0;
    public static final double DEFAULT_PUMP_ML_PER_TICK_PER_RPM = 0.01;

    private static boolean initialised;
    private static double rpmPerRotation = DEFAULT_RPM_PER_ROTATION;
    private static double pumpMlPerTickPerRpm = DEFAULT_PUMP_ML_PER_TICK_PER_RPM;

    private CreateCompat()
    {
    }

    public static boolean present()
    {
        return ModList.get().isLoaded("create");
    }

    /** Called once at startup; loads the mapping when Create is present. */
    public static void init()
    {
        if (initialised) return;
        initialised = true;
        if (!present())
        {
            ChemicalMod.LOGGER.info("Create not loaded - compat layer disabled");
            return;
        }
        loadMapping();
        ChemicalMod.LOGGER.info("Create loaded - compat mapping active (rpm/rotation {}, pump {} mL/tick/rpm)",
                rpmPerRotation, pumpMlPerTickPerRpm);
    }

    private static void loadMapping()
    {
        Path path = FMLPaths.CONFIGDIR.get().resolve("chemical").resolve("compat").resolve("create.json");
        if (!Files.isRegularFile(path)) return;
        try
        {
            var root = com.google.gson.JsonParser.parseString(Files.readString(path));
            if (!root.isJsonObject()) return;
            var o = root.getAsJsonObject();
            if (o.has("rpm_per_rotation")) rpmPerRotation = o.get("rpm_per_rotation").getAsDouble();
            if (o.has("pump_ml_per_tick_per_rpm"))
                pumpMlPerTickPerRpm = o.get("pump_ml_per_tick_per_rpm").getAsDouble();
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.error("Bad Create mapping {}", path, e);
        }
    }

    /** Create rotation speed (RPM) -> our stirring RPM. */
    public static double stirringRpm(double rotationRpm)
    {
        return Math.max(0, Math.min(1200, rotationRpm * rpmPerRotation));
    }

    /** Create rotation speed (RPM) -> pump volume per tick (mL). */
    public static double pumpMlPerTick(double rotationRpm)
    {
        return Math.max(0, rotationRpm * pumpMlPerTickPerRpm);
    }

    public static double rpmPerRotation()
    {
        return rpmPerRotation;
    }

    public static double pumpMlPerTickPerRpm()
    {
        return pumpMlPerTickPerRpm;
    }
}
