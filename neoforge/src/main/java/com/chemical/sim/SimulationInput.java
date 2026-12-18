package com.chemical.sim;

/**
 * Runtime boundary conditions in array form (zero allocation on the hot path).
 * One instance is owned by the caller (e.g. a reactor context) and mutated in
 * place; the integrator only reads it.
 */
public final class SimulationInput
{
    private double heaterPowerW;
    private double ambientTemperatureK = 298.15;
    private double heatLossWPerK;
    private double coolantInletTemperatureK = 293.15;
    private double coolantFlowLPerS;
    private double coolantDensityKgPerL = 1.0;
    private double coolantHeatCapacityJPerKgK = 4180.0;
    private double heatExchangerUAWPerK;
    private double pressureBoostKpa;
    private final double[] injectionMolPerS;
    private final double[] injectionTemperatureK;

    public SimulationInput(int speciesCount)
    {
        if (speciesCount < 1) throw new IllegalArgumentException("species count");
        this.injectionMolPerS = new double[speciesCount];
        this.injectionTemperatureK = new double[speciesCount];
        java.util.Arrays.fill(this.injectionTemperatureK, 293.15);
    }

    public void clear()
    {
        heaterPowerW = 0;
        ambientTemperatureK = 298.15;
        heatLossWPerK = 0;
        coolantInletTemperatureK = 293.15;
        coolantFlowLPerS = 0;
        coolantDensityKgPerL = 1.0;
        coolantHeatCapacityJPerKgK = 4180.0;
        heatExchangerUAWPerK = 0;
        pressureBoostKpa = 0;
        java.util.Arrays.fill(injectionMolPerS, 0.0);
        java.util.Arrays.fill(injectionTemperatureK, 293.15);
    }

    public double heaterPowerW()
    {
        return heaterPowerW;
    }

    public void setHeaterPowerW(double value)
    {
        heaterPowerW = value;
    }

    public double ambientTemperatureK()
    {
        return ambientTemperatureK;
    }

    public void setAmbientTemperatureK(double value)
    {
        ambientTemperatureK = value;
    }

    public double heatLossWPerK()
    {
        return heatLossWPerK;
    }

    public void setHeatLossWPerK(double value)
    {
        heatLossWPerK = value;
    }

    public double coolantInletTemperatureK()
    {
        return coolantInletTemperatureK;
    }

    public void setCoolantInletTemperatureK(double value)
    {
        coolantInletTemperatureK = value;
    }

    public double coolantFlowLPerS()
    {
        return coolantFlowLPerS;
    }

    public void setCoolantFlowLPerS(double value)
    {
        coolantFlowLPerS = value;
    }

    public double coolantDensityKgPerL()
    {
        return coolantDensityKgPerL;
    }

    public void setCoolantDensityKgPerL(double value)
    {
        coolantDensityKgPerL = value;
    }

    public double coolantHeatCapacityJPerKgK()
    {
        return coolantHeatCapacityJPerKgK;
    }

    public void setCoolantHeatCapacityJPerKgK(double value)
    {
        coolantHeatCapacityJPerKgK = value;
    }

    public double heatExchangerUAWPerK()
    {
        return heatExchangerUAWPerK;
    }

    public void setHeatExchangerUAWPerK(double value)
    {
        heatExchangerUAWPerK = value;
    }

    /** Extra pressure applied on top of the gas pressure itself (kPa, e.g. compressor). */
    public double pressureBoostKpa()
    {
        return pressureBoostKpa;
    }

    public void setPressureBoostKpa(double value)
    {
        pressureBoostKpa = value;
    }

    public double[] injectionMolPerS()
    {
        return injectionMolPerS;
    }

    public void setInjection(int species, double molPerSecond)
    {
        injectionMolPerS[species] = molPerSecond;
    }

    public void setInjection(int species, double molPerSecond, double temperatureK)
    {
        injectionMolPerS[species] = molPerSecond;
        injectionTemperatureK[species] = temperatureK;
    }

    public double[] injectionTemperatureK()
    {
        return injectionTemperatureK;
    }

    /** Heat removed by the coolant at the reactor temperature (W). */
    public double coolingPower(double reactorTemperatureK)
    {
        if (coolantFlowLPerS <= 0) return 0.0;
        double delta = Math.max(0.0, reactorTemperatureK - coolantInletTemperatureK);
        double flowLimited = coolantFlowLPerS * coolantDensityKgPerL
                * coolantHeatCapacityJPerKgK * delta;
        double exchangerLimited = heatExchangerUAWPerK * delta;
        return Math.min(flowLimited, exchangerLimited);
    }
}
