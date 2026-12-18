package com.chemical.sim;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * External boundary conditions fed into the ODE right-hand side. Everything
 * the game (or a test) can manipulate outside the chemistry itself lives here:
 * heater power, ambient loss, coolant flow/temperature and reagent injection
 * (dropping funnel). Immutable.
 */
public record BoundaryConditions(
        double heaterPowerW,
        double ambientTemperatureK,
        double heatLossWPerK,
        double coolantInletTemperatureK,
        double coolantFlowLPerS,
        double coolantDensityKgPerL,
        double coolantHeatCapacityJPerKgK,
        double heatExchangerMaxW,
        Map<String, Double> injectionMolPerS,
        double pressureBoostKpa
)
{
    /** Legacy shape: no external pressure boost. */
    public BoundaryConditions(double heaterPowerW, double ambientTemperatureK, double heatLossWPerK,
                              double coolantInletTemperatureK, double coolantFlowLPerS,
                              double coolantDensityKgPerL, double coolantHeatCapacityJPerKgK,
                              double heatExchangerMaxW, Map<String, Double> injectionMolPerS)
    {
        this(heaterPowerW, ambientTemperatureK, heatLossWPerK, coolantInletTemperatureK,
                coolantFlowLPerS, coolantDensityKgPerL, coolantHeatCapacityJPerKgK,
                heatExchangerMaxW, injectionMolPerS, 0.0);
    }

    public static BoundaryConditions idle(double ambientTemperatureK)
    {
        return new BoundaryConditions(0, ambientTemperatureK, 0, ambientTemperatureK, 0,
                1.0, 4180.0, 0.0, Map.of(), 0.0);
    }

    public BoundaryConditions
    {
        if (heatLossWPerK < 0) throw new IllegalArgumentException("negative heat loss");
        if (coolantFlowLPerS < 0) throw new IllegalArgumentException("negative flow");
        if (coolantDensityKgPerL <= 0) throw new IllegalArgumentException("coolant density");
        if (coolantHeatCapacityJPerKgK <= 0) throw new IllegalArgumentException("coolant cp");
        injectionMolPerS = injectionMolPerS == null
                ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(injectionMolPerS));
    }

    /** Converts the setup-time (map based) conditions into the array runtime input. */
    public SimulationInput toInput(ReactionNetwork network)
    {
        SimulationInput input = new SimulationInput(network.speciesCount());
        input.setHeaterPowerW(heaterPowerW);
        input.setAmbientTemperatureK(ambientTemperatureK);
        input.setHeatLossWPerK(heatLossWPerK);
        input.setCoolantInletTemperatureK(coolantInletTemperatureK);
        input.setCoolantFlowLPerS(coolantFlowLPerS);
        input.setCoolantDensityKgPerL(coolantDensityKgPerL);
        input.setCoolantHeatCapacityJPerKgK(coolantHeatCapacityJPerKgK);
        input.setHeatExchangerUAWPerK(heatExchangerMaxW);
        input.setPressureBoostKpa(Math.max(0.0, pressureBoostKpa));
        for (var entry : injectionMolPerS.entrySet())
            if (network.contains(entry.getKey()))
                input.setInjection(network.indexOf(entry.getKey()), entry.getValue());
        return input;
    }

    /** Heat removed by the coolant at the given reactor temperature (W). */
    public double coolingPower(double reactorTemperatureK)
    {
        if (coolantFlowLPerS <= 0) return 0.0;
        double delta = Math.max(0.0, reactorTemperatureK - coolantInletTemperatureK);
        double flowLimited = coolantFlowLPerS * coolantDensityKgPerL
                * coolantHeatCapacityJPerKgK * delta;
        double exchangerLimited = heatExchangerMaxW * delta;
        return Math.min(flowLimited, exchangerLimited);
    }

    public static Builder builder()
    {
        return new Builder();
    }

    public static final class Builder
    {
        private double heaterPowerW;
        private double ambientTemperatureK = 298.15;
        private double heatLossWPerK;
        private double coolantInletTemperatureK = 293.15;
        private double coolantFlowLPerS;
        private double coolantDensityKgPerL = 1.0;
        private double coolantHeatCapacityJPerKgK = 4180.0;
        private double heatExchangerMaxW;
        private double pressureBoostKpa;
        private final Map<String, Double> injection = new LinkedHashMap<>();

        public Builder heaterPowerW(double value) { heaterPowerW = value; return this; }
        public Builder ambientTemperatureK(double value) { ambientTemperatureK = value; return this; }
        public Builder heatLossWPerK(double value) { heatLossWPerK = value; return this; }
        public Builder coolantInletTemperatureK(double value) { coolantInletTemperatureK = value; return this; }
        public Builder coolantFlowLPerS(double value) { coolantFlowLPerS = value; return this; }
        public Builder coolantDensityKgPerL(double value) { coolantDensityKgPerL = value; return this; }
        public Builder coolantHeatCapacityJPerKgK(double value) { coolantHeatCapacityJPerKgK = value; return this; }
        public Builder heatExchangerMaxW(double value) { heatExchangerMaxW = value; return this; }
        /** Extra pressure on top of the gas pressure itself, kPa (compressor / sealed vessel). */
        public Builder pressureBoostKpa(double value) { pressureBoostKpa = value; return this; }

        /** Reagent injection rate (dropping funnel), mol/s. */
        public Builder inject(String speciesId, double molPerSecond)
        {
            injection.merge(speciesId, molPerSecond, Double::sum);
            return this;
        }

        public BoundaryConditions build()
        {
            return new BoundaryConditions(heaterPowerW, ambientTemperatureK, heatLossWPerK,
                    coolantInletTemperatureK, coolantFlowLPerS, coolantDensityKgPerL,
                    coolantHeatCapacityJPerKgK, heatExchangerMaxW, injection, pressureBoostKpa);
        }
    }
}
