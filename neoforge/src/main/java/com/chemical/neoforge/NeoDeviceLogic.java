package com.chemical.neoforge;

/**
 * V20 P2b: pure-Java math for the minimal tank -> pump -> reactor -> mantle
 * device line. Keeping these rules free of Minecraft types lets JUnit cover
 * transfer limits, tank capacity and temperature convergence without a server.
 */
public final class NeoDeviceLogic
{
    /** Pump rate: 0.25 mol/tick = 5 mol/s at the assumed 20 TPS. */
    public static final double PUMP_MOL_PER_TICK = 0.25;
    /** Storage tank capacity in mol of water. */
    public static final double TANK_CAPACITY_MOLES = 1000.0;
    /** Heating mantle target temperature in kelvin. */
    public static final double MANTLE_TARGET_K = 400.0;
    /** Fraction of the remaining gap closed by the mantle each server tick. */
    public static final double MANTLE_HEAT_FRACTION = 0.05;
    /** Existing P1 reactor cooling target and per-tick fraction (kept unchanged). */
    public static final double REACTOR_AMBIENT_K = 323.15;
    public static final double REACTOR_COOL_FRACTION = 0.002;

    private NeoDeviceLogic()
    {
    }

    /** Clamps stored water to the tank's [0, capacity] range. */
    public static double clampWater(double waterMoles, double capacityMoles)
    {
        if (!Double.isFinite(capacityMoles) || capacityMoles <= 0.0) return 0.0;
        if (!Double.isFinite(waterMoles) || waterMoles <= 0.0) return 0.0;
        return Math.min(capacityMoles, waterMoles);
    }

    /** Adds water to a tank and returns the new stored amount, capped at capacity. */
    public static double addTankWater(double currentMoles, double addedMoles, double capacityMoles)
    {
        if (!Double.isFinite(capacityMoles) || capacityMoles <= 0.0) return 0.0;
        double base = clampWater(currentMoles, capacityMoles);
        if (!Double.isFinite(addedMoles) || addedMoles <= 0.0) return base;
        return Math.min(capacityMoles, base + addedMoles);
    }

    /** Returns how much a pump may move: bounded by tank water and the request. */
    public static double pumpTransfer(double availableMoles, double requestMoles)
    {
        if (!Double.isFinite(availableMoles) || availableMoles <= 0.0
                || !Double.isFinite(requestMoles) || requestMoles <= 0.0)
            return 0.0;
        return Math.min(availableMoles, requestMoles);
    }

    /** Moves {@code current} toward {@code target} by a clamped fraction of the gap. */
    public static double approach(double current, double target, double fraction)
    {
        if (!Double.isFinite(current)) return Double.isFinite(target) ? target : 0.0;
        if (!Double.isFinite(target)) return current;
        if (!Double.isFinite(fraction) || fraction <= 0.0) return current;
        if (fraction >= 1.0) return target;
        return current + (target - current) * fraction;
    }

    /** Existing P1 reactor idle cooling toward 323.15 K. */
    public static double coolReactor(double currentK)
    {
        return approach(currentK, REACTOR_AMBIENT_K, REACTOR_COOL_FRACTION);
    }
}
