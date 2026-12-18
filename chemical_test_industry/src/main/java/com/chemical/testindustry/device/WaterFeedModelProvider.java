package com.chemical.testindustry.device;

import com.chemical.api.DeviceModelProvider;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.testindustry.TestIndustryIds;

import java.util.Map;

/**
 * Feed model for the cross-mod production line: emits Chemical's built-in
 * {@code water} species. Parameters are SI: mol/s, K and Pa.
 */
public final class WaterFeedModelProvider implements DeviceModelProvider
{
    /** Default water feed rate, mol/s. */
    public static final double DEFAULT_FLOW = 2.0;
    /** Default feed temperature, K. */
    public static final double DEFAULT_TEMPERATURE_K = 320.0;
    /** Default feed pressure, Pa. */
    public static final double DEFAULT_PRESSURE_PA = 200_000.0;

    @Override
    public String modelId()
    {
        return TestIndustryIds.MODEL_WATER_FEED;
    }

    @Override
    public FlowDevice create(String deviceId, Map<String, Double> parameters)
    {
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("deviceId must not be blank");
        Map<String, Double> params = parameters == null ? Map.of() : parameters;
        return new WaterFeedFlowDevice(deviceId,
                params.getOrDefault("flowMolPerS", DEFAULT_FLOW),
                params.getOrDefault("temperatureK", DEFAULT_TEMPERATURE_K),
                params.getOrDefault("pressurePa", DEFAULT_PRESSURE_PA));
    }
}
