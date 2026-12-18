package com.chemical.testindustry.device;

import com.chemical.api.DeviceModelProvider;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.testindustry.TestIndustryIds;

import java.util.Map;

/**
 * Registers the retort's flowsheet model through the public
 * {@code ApiExtensions} mechanism. The model id is lower-case without a colon
 * because that is the id grammar of {@code DeviceModelProvider}; the
 * {@code DeviceSpi} id uses {@code namespace:path}. Both must be registered
 * separately.
 */
public final class RetortModelProvider implements DeviceModelProvider
{
    /** Parameter key of the water recovery fraction. */
    public static final String PARAM_RECOVERY = "recovery";

    @Override
    public String modelId()
    {
        return TestIndustryIds.MODEL_RETORT;
    }

    @Override
    public FlowDevice create(String deviceId, Map<String, Double> parameters)
    {
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("deviceId must not be blank");
        Map<String, Double> params = parameters == null ? Map.of() : parameters;
        double recovery = params.getOrDefault(PARAM_RECOVERY, RetortFlowDevice.DEFAULT_RECOVERY);
        return new RetortFlowDevice(deviceId, recovery);
    }
}
