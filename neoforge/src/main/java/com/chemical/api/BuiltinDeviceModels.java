package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.unitop.UnitOpApi;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Adapter that exposes the base mod's service-free unit-operation devices
 * ({@link UnitOpApi#builtinModelIds()}) as built-in
 * {@link DeviceModelProvider}s of {@link ApiExtensions}.
 *
 * <p>Built-in models are always available; {@link ApiExtensions#reset()} and
 * {@link ApiExtensions#reload()} only replace the add-on/discovered part of
 * the model table. Provider instances are stateless wrappers around
 * {@link UnitOpApi#createDevice(String, String, Map)}.</p>
 */
final class BuiltinDeviceModels
{
    private BuiltinDeviceModels()
    {
    }

    /** Built-in providers keyed by model id, in declared order; immutable. */
    static Map<String, DeviceModelProvider> providers()
    {
        Map<String, DeviceModelProvider> result = new LinkedHashMap<>();
        for (String modelId : UnitOpApi.builtinModelIds())
            result.put(modelId, new BuiltinModelProvider(modelId));
        return java.util.Collections.unmodifiableMap(result);
    }

    private record BuiltinModelProvider(String modelId) implements DeviceModelProvider
    {
        @Override
        public FlowDevice create(String deviceId, Map<String, Double> parameters)
        {
            return UnitOpApi.createDevice(modelId, deviceId, parameters);
        }
    }
}
