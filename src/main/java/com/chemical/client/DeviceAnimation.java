package com.chemical.client;

import java.util.Locale;
import java.util.Map;

/**
 * V11-01: the ten device working animations.
 *
 * <p>Pure Java on purpose: no Minecraft types, so the timing rules run on the
 * client, on the server and in plain JUnit. Every animation is a fractional
 * cycle {@code 0..1} driven by {@code gameTime + partialTick}; the block
 * entity renderers turn the phase into rotation, a piston offset, a glow pulse
 * or bubbles. A stopped or faulted device returns {@code 0} (parked), so a
 * machine that does not work is visibly at rest.</p>
 */
public enum DeviceAnimation
{
    PUMP(300, 1, 40),
    STIRRER(300, 1, 60),
    HEATING_MANTLE(60, 1, 40),
    COOLING_JACKET(90, -1, 60),
    DISTILLATION(80, 1, 80),
    COMPRESSOR(300, 1, 20),
    ABSORBER(60, -1, 80),
    GAS_SEPARATOR(90, 1, 100),
    ELECTROLYZER(120, 1, 60),
    ROASTER(240, 1, 16);

    private final int nominalRpm;
    private final int direction;
    private final int cycleTicks;

    DeviceAnimation(int nominalRpm, int direction, int cycleTicks)
    {
        this.nominalRpm = nominalRpm;
        this.direction = direction;
        this.cycleTicks = cycleTicks;
    }

    /** Nominal visual speed; the pump passes its redstone-modulated RPM instead. */
    public int rpm()
    {
        return nominalRpm;
    }

    /** Visual direction: {@code 1} forward, {@code -1} counter-flow. */
    public int direction()
    {
        return direction;
    }

    /** Ticks for one visual cycle at {@link #rpm()}. */
    public int cycleTicks()
    {
        return cycleTicks;
    }

    /**
     * Phase in {@code [0, 1)} at the machine's nominal RPM. A stopped or
     * faulted device is parked at {@code 0}.
     */
    public float phase(boolean running, boolean fault, long gameTime, float partialTick)
    {
        return phase(running, fault, gameTime, partialTick, nominalRpm);
    }

    /**
     * Phase in {@code [0, 1)} at an explicit RPM (pump: effective speed,
     * stirrer: redstone-modulated RPM). Non-positive speed also parks at
     * {@code 0}; a non-finite time or partial tick returns {@code 0} instead
     * of leaking NaN into vertex positions.
     */
    public float phase(boolean running, boolean fault, long gameTime, float partialTick,
                       int speedRpm)
    {
        if (!running || fault || speedRpm <= 0) return 0f;
        double time = gameTime + (double) partialTick;
        if (!Double.isFinite(time)) return 0f;
        double speedScale = speedRpm / (double) nominalRpm;
        double cycles = time * speedScale / cycleTicks * direction;
        double wrapped = cycles - Math.floor(cycles);
        if (wrapped >= 1.0 || wrapped < 0.0) wrapped = 0.0;
        float result = (float) wrapped;
        // a double just below 1 can round up to 1.0f; keep the contract strict
        return result >= 1f ? 0f : result;
    }

    /**
     * Animation for an apparatus / block id, or {@code null} when the device
     * has no dedicated animation. Aliases that share a shape map to the same
     * animation (every flask/reactor family is a stirrer, every condenser or
     * column belongs to distillation).
     */
    public static DeviceAnimation forApparatus(String apparatusId)
    {
        if (apparatusId == null) return null;
        return BY_APPARATUS.get(apparatusId.toLowerCase(Locale.ROOT));
    }

    private static final Map<String, DeviceAnimation> BY_APPARATUS = Map.ofEntries(
            Map.entry("pump", PUMP),
            // reaction vessels and stirrers
            Map.entry("stir_rod", STIRRER),
            Map.entry("magnetic_stirrer", STIRRER),
            Map.entry("reactor", STIRRER),
            Map.entry("cstr_reactor", STIRRER),
            Map.entry("pfr_reactor", STIRRER),
            Map.entry("extractor", STIRRER),
            Map.entry("round_flask", STIRRER),
            Map.entry("multi_neck_flask", STIRRER),
            Map.entry("flat_flask", STIRRER),
            Map.entry("erlenmeyer", STIRRER),
            Map.entry("iodine_flask", STIRRER),
            Map.entry("kjeldahl_flask", STIRRER),
            Map.entry("pear_flask", STIRRER),
            Map.entry("beaker", STIRRER),
            Map.entry("tall_beaker", STIRRER),
            // heating / cooling
            Map.entry("heating_mantle", HEATING_MANTLE),
            Map.entry("process_heater", HEATING_MANTLE),
            Map.entry("cooling_jacket", COOLING_JACKET),
            // distillation family
            Map.entry("distillation_flask", DISTILLATION),
            Map.entry("distillation_column", DISTILLATION),
            Map.entry("retort", DISTILLATION),
            Map.entry("condenser", DISTILLATION),
            Map.entry("liebig_condenser", DISTILLATION),
            Map.entry("allihn_condenser", DISTILLATION),
            Map.entry("coil_condenser", DISTILLATION),
            Map.entry("air_condenser", DISTILLATION),
            Map.entry("fractionating_tube", DISTILLATION),
            Map.entry("fractionating_column", DISTILLATION),
            Map.entry("rectifying_column", DISTILLATION),
            Map.entry("distilling_head", DISTILLATION),
            Map.entry("fractionating_head", DISTILLATION),
            Map.entry("receiver_adapter", DISTILLATION),
            Map.entry("filter_flask", DISTILLATION),
            Map.entry("suction_flask", DISTILLATION),
            // continuous process line
            Map.entry("compressor", COMPRESSOR),
            Map.entry("process_compressor", COMPRESSOR),
            Map.entry("absorber", ABSORBER),
            Map.entry("process_absorber", ABSORBER),
            Map.entry("gas_separator", GAS_SEPARATOR),
            Map.entry("process_gas_separation", GAS_SEPARATOR),
            Map.entry("flash_drum", GAS_SEPARATOR),
            Map.entry("process_flash", GAS_SEPARATOR),
            Map.entry("electrolyzer", ELECTROLYZER),
            Map.entry("electrolysis_cell", ELECTROLYZER),
            Map.entry("process_electrolyzer", ELECTROLYZER),
            Map.entry("roaster", ROASTER),
            Map.entry("process_roaster", ROASTER));
}
