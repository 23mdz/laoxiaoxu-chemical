package com.chemical.chemistry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * V6 minimal challenge mode: one switch that makes accidents crueller without
 * touching the normal balance.
 *
 * <p>The flags live in {@code data/chemical/safety/challenge.json} and ship
 * disabled, so a standard world (and every existing test) behaves exactly like
 * before. Enabling it multiplies the accident blast radius by
 * {@value #DEFAULT_EXPLOSION_MULTIPLIER} and applies a
 * {@value #DEFAULT_YIELD_PENALTY} (10%) production penalty to the plant
 * indicators' product stream (factor 0.9).</p>
 *
 * <p>The class reads the bundled JSON from the classpath (no Forge bootstrap),
 * so JUnit can assert the shipped defaults and the enabled multipliers. The
 * server can toggle it at runtime with {@code /chemical challenge [on|off]};
 * the JSON is only read once per load, use {@link #reload()} after editing it.</p>
 */
public final class ChallengeMode
{
    /** Bundled resource, read from the classpath so tests need no ModList. */
    public static final String RESOURCE_PATH = "/data/chemical/safety/challenge.json";
    /** Shipped blast-radius multiplier when the mode is enabled. */
    public static final double DEFAULT_EXPLOSION_MULTIPLIER = 1.5;
    /** Shipped production penalty when the mode is enabled (0.1 = 10%). */
    public static final double DEFAULT_YIELD_PENALTY = 0.1;
    /** A challenge may never shrink an accident blast. */
    public static final double MIN_EXPLOSION_MULTIPLIER = 1.0;
    /** Sanity cap so a bad data pack cannot flatten the world. */
    public static final double MAX_EXPLOSION_MULTIPLIER = 4.0;
    public static final double MIN_YIELD_PENALTY = 0.0;
    /** Never remove more than 90% of the yield. */
    public static final double MAX_YIELD_PENALTY = 0.9;

    private static final Logger LOGGER = LoggerFactory.getLogger("chemical-challenge");

    private static volatile boolean enabled;
    private static volatile double explosionMultiplier = DEFAULT_EXPLOSION_MULTIPLIER;
    private static volatile double yieldPenalty = DEFAULT_YIELD_PENALTY;
    private static volatile boolean loaded;

    private ChallengeMode()
    {
    }

    /** True when the challenge mode is active; false by default. */
    public static boolean isEnabled()
    {
        load();
        return enabled;
    }

    /** Effective blast multiplier: 1.0 while the challenge mode is off. */
    public static double explosionMultiplier()
    {
        load();
        return enabled ? explosionMultiplier : 1.0;
    }

    /**
     * Effective production factor: {@code 1 - yield_penalty} (0.9 at the
     * shipped 0.1) while enabled, 1.0 while off.
     */
    public static double yieldFactor()
    {
        load();
        return enabled ? 1.0 - yieldPenalty : 1.0;
    }

    /** Configured blast multiplier regardless of the switch (diagnostics). */
    public static double configuredExplosionMultiplier()
    {
        load();
        return explosionMultiplier;
    }

    /** Configured production penalty regardless of the switch (diagnostics). */
    public static double configuredYieldPenalty()
    {
        load();
        return yieldPenalty;
    }

    /** Runtime switch (command/tests); the shipped default stays disabled. */
    public static synchronized void setEnabled(boolean value)
    {
        load();
        enabled = value;
    }

    /** Restores the shipped defaults and re-reads the bundled JSON. */
    public static synchronized void reload()
    {
        loaded = false;
        enabled = false;
        explosionMultiplier = DEFAULT_EXPLOSION_MULTIPLIER;
        yieldPenalty = DEFAULT_YIELD_PENALTY;
        load();
    }

    /** Test hook: back to the bundled (disabled) defaults. */
    public static synchronized void resetForTests()
    {
        reload();
    }

    private static synchronized void load()
    {
        if (loaded) return;
        loaded = true;
        try (InputStream stream = ChallengeMode.class.getResourceAsStream(RESOURCE_PATH))
        {
            if (stream == null)
            {
                LOGGER.warn("challenge.json is missing from the classpath, keeping the disabled defaults");
                return;
            }
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
            {
                JsonElement parsed = JsonParser.parseReader(reader);
                if (parsed != null && parsed.isJsonObject()) apply(parsed.getAsJsonObject());
            }
        }
        catch (Exception e)
        {
            LOGGER.error("Bad challenge data {}, keeping the disabled defaults", RESOURCE_PATH, e);
        }
    }

    /**
     * Applies one JSON object. Missing keys keep their value, so a data pack may
     * override only the multiplier. Values are clamped into their safe range.
     */
    public static synchronized void apply(JsonObject object)
    {
        if (object == null) return;
        if (object.has("enabled")) enabled = object.get("enabled").getAsBoolean();
        if (object.has("explosion_multiplier"))
            explosionMultiplier = clampExplosionMultiplier(
                    object.get("explosion_multiplier").getAsDouble());
        if (object.has("yield_penalty"))
            yieldPenalty = clampYieldPenalty(object.get("yield_penalty").getAsDouble());
    }

    /** Clamps a configured blast multiplier to 1.0..4.0; NaN keeps the default. */
    public static double clampExplosionMultiplier(double value)
    {
        if (!Double.isFinite(value)) return DEFAULT_EXPLOSION_MULTIPLIER;
        return Math.max(MIN_EXPLOSION_MULTIPLIER, Math.min(MAX_EXPLOSION_MULTIPLIER, value));
    }

    /** Clamps a configured yield penalty to 0.0..0.9; NaN keeps the default. */
    public static double clampYieldPenalty(double value)
    {
        if (!Double.isFinite(value)) return DEFAULT_YIELD_PENALTY;
        return Math.max(MIN_YIELD_PENALTY, Math.min(MAX_YIELD_PENALTY, value));
    }
}
