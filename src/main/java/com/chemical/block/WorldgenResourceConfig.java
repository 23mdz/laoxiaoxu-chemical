package com.chemical.block;

import net.minecraftforge.common.ForgeConfigSpec;

import java.util.Locale;

/**
 * Common config of the P3.7 survival resources. The numbers are vein counts
 * per chunk (the {@code count} step of the placed feature), so the generated
 * density is configurable without editing the data pack:
 *
 * <pre>
 * [worldgen_resources]
 *     enabled = true
 *     density_multiplier = 1.0
 *     salt_ore_veins_per_chunk = 8
 *     limestone_veins_per_chunk = 5
 *     sulfur_ore_veins_per_chunk = 4
 *     peat_veins_per_chunk = 4
 * </pre>
 *
 * <p>{@link ResourceDensityPlacement} reads {@link #veinCount(String)} at
 * generation time. When the config has not been loaded yet (data generation,
 * early resource reload) the built-in defaults are used so the placed features
 * still resolve.</p>
 */
public final class WorldgenResourceConfig
{
    private static final int SALT_ORE_DEFAULT = 8;
    private static final int LIMESTONE_DEFAULT = 5;
    private static final int SULFUR_ORE_DEFAULT = 4;
    private static final int PEAT_DEFAULT = 4;
    /** Upper clamp shared by every resource so a typo cannot flood the world. */
    public static final int MAX_VEINS = 64;

    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue ENABLED;
    public static final ForgeConfigSpec.DoubleValue DENSITY_MULTIPLIER;
    public static final ForgeConfigSpec.IntValue SALT_ORE_VEINS;
    public static final ForgeConfigSpec.IntValue LIMESTONE_VEINS;
    public static final ForgeConfigSpec.IntValue SULFUR_ORE_VEINS;
    public static final ForgeConfigSpec.IntValue PEAT_VEINS;

    static
    {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.comment("P3.7 natural resources (salt / limestone / sulfur / peat).")
                .push("worldgen_resources");
        ENABLED = builder
                .comment("Master switch: false generates no chemical resource blocks at all.")
                .define("enabled", true);
        DENSITY_MULTIPLIER = builder
                .comment("Multiplies every per-chunk vein count (0 disables, 2 doubles).")
                .defineInRange("density_multiplier", 1.0, 0.0, 8.0);
        SALT_ORE_VEINS = builder
                .comment("Salt (halite) veins per chunk, y = -16..72.")
                .defineInRange("salt_ore_veins_per_chunk", SALT_ORE_DEFAULT, 0, MAX_VEINS);
        LIMESTONE_VEINS = builder
                .comment("Limestone veins per chunk, y = -48..48.")
                .defineInRange("limestone_veins_per_chunk", LIMESTONE_DEFAULT, 0, MAX_VEINS);
        SULFUR_ORE_VEINS = builder
                .comment("Sulfur veins per chunk, y = -56..24.")
                .defineInRange("sulfur_ore_veins_per_chunk", SULFUR_ORE_DEFAULT, 0, MAX_VEINS);
        PEAT_VEINS = builder
                .comment("Peat lenses per chunk in forest / taiga / swamp biomes.")
                .defineInRange("peat_veins_per_chunk", PEAT_DEFAULT, 0, MAX_VEINS);
        builder.pop();
        SPEC = builder.build();
    }

    private WorldgenResourceConfig()
    {
    }

    /** Vein count to place for one resource in one chunk (0 disables it). */
    public static int veinCount(String resource)
    {
        if (!SPEC.isLoaded())
        {
            // Before the config is attached (data gen) keep the defaults: the
            // placed feature must still resolve, and a value of 0 would make
            // the registries look broken in previews.
            return defaultVeins(resource);
        }
        if (!ENABLED.get()) return 0;
        int base = switch (normalise(resource))
        {
            case "salt_ore" -> SALT_ORE_VEINS.get();
            case "limestone" -> LIMESTONE_VEINS.get();
            case "sulfur_ore" -> SULFUR_ORE_VEINS.get();
            case "peat_block" -> PEAT_VEINS.get();
            default -> 0;
        };
        if (base <= 0) return 0;
        double multiplier = DENSITY_MULTIPLIER.get();
        if (!Double.isFinite(multiplier) || multiplier <= 0.0) return 0;
        long scaled = Math.round(base * multiplier);
        return (int) Math.max(0L, Math.min(MAX_VEINS, scaled));
    }

    /** True when the resource id is one of the four P3.7 resources. */
    public static boolean isKnownResource(String resource)
    {
        return defaultVeins(resource) > 0;
    }

    private static String normalise(String resource)
    {
        if (resource == null) return "";
        String trimmed = resource.trim().toLowerCase(Locale.ROOT);
        return trimmed.startsWith("chemical:") ? trimmed.substring("chemical:".length()) : trimmed;
    }

    private static int defaultVeins(String resource)
    {
        return switch (normalise(resource))
        {
            case "salt_ore" -> SALT_ORE_DEFAULT;
            case "limestone" -> LIMESTONE_DEFAULT;
            case "sulfur_ore" -> SULFUR_ORE_DEFAULT;
            case "peat_block" -> PEAT_DEFAULT;
            default -> 0;
        };
    }
}
