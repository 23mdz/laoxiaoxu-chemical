package com.chemical.testindustry.device;

import com.chemical.api.DeviceModelProvider;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.testindustry.TestIndustryIds;

import java.util.Map;

/** Registers the sink model used at the end of the test production line. */
public final class SinkModelProvider implements DeviceModelProvider
{
    @Override
    public String modelId()
    {
        return TestIndustryIds.MODEL_SINK;
    }

    @Override
    public FlowDevice create(String deviceId, Map<String, Double> parameters)
    {
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("deviceId must not be blank");
        return new SinkFlowDevice(deviceId);
    }
}
