package com.chemical.core.unitop;

import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.unitop.impl.CompressorDevice;
import com.chemical.core.unitop.impl.MixerDevice;
import com.chemical.core.unitop.impl.PumpDevice;
import com.chemical.core.unitop.impl.SplitterDevice;
import com.chemical.core.unitop.impl.TankDevice;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Public, Minecraft-free factory for Chemical's built-in unit-operation
 * flowsheet devices (V17.1).
 *
 * <p>These devices were always public classes in
 * {@code com.chemical.core.unitop.impl}, but the public API had no stable,
 * documented way to obtain them (acceptance report R-I3). This holder exposes
 * a small set of service-free model ids that the base mod registers as
 * built-in {@code chemical.*} device models in
 * {@code com.chemical.api.ApiExtensions}:
 * {@link #BUILTIN_MODEL_IDS}. Add-ons look them up with
 * {@code ApiExtensions.deviceModel("chemical.mixer")} etc. and can connect the
 * created {@link FlowDevice} with their own devices.</p>
 *
 * <p>Model ids follow the {@code <owner>.<model>} convention of the
 * {@code DeviceModelProvider} SPI (not the {@code namespace:path} form of
 * {@code DeviceSpi}); {@code chemical.mixer} is the built-in counterpart of a
 * device type whose owner is {@code chemical}.</p>
 *
 * <p>Supported creation parameters (all optional, unknown keys are ignored so
 * the same map can be shared with solver runtime parameters):</p>
 * <ul>
 *   <li>{@code chemical.mixer}: {@code inlet_count} (integer &gt;= 1, default 2)</li>
 *   <li>{@code chemical.splitter}: {@code outlet_count} (integer &gt;= 1, default 2)</li>
 *   <li>{@code chemical.pump}: {@code head_pa} (finite &gt;= 0, default 100000)</li>
 *   <li>{@code chemical.tank}: {@code capacity_mol} (finite &gt; 0, default 100),
 *       {@code outlet_flow_mol_per_s} (finite &gt;= 0, default 0)</li>
 *   <li>{@code chemical.compressor}: no creation parameters</li>
 * </ul>
 *
 * <p>Heater, heat exchanger, flash, reactor and separation models need
 * thermodynamic or reaction services and are not part of the service-free
 * built-in set in API v1; a third party supplies them as
 * {@code DeviceModelProvider} services.</p>
 */
public final class UnitOpApi
{
    /** Owner namespace of all built-in models. */
    public static final String OWNER = "chemical";
    /** Built-in ideal mixer model id. */
    public static final String MODEL_MIXER = "chemical.mixer";
    /** Built-in flow splitter model id. */
    public static final String MODEL_SPLITTER = "chemical.splitter";
    /** Built-in pump model id. */
    public static final String MODEL_PUMP = "chemical.pump";
    /** Built-in tank model id. */
    public static final String MODEL_TANK = "chemical.tank";
    /** Built-in gas compressor model id. */
    public static final String MODEL_COMPRESSOR = "chemical.compressor";

    private static final List<String> BUILTIN_MODEL_IDS = List.of(
            MODEL_MIXER, MODEL_SPLITTER, MODEL_PUMP, MODEL_TANK, MODEL_COMPRESSOR);

    private UnitOpApi()
    {
    }

    /** Built-in device-model ids in registration order; immutable. */
    public static List<String> builtinModelIds()
    {
        return BUILTIN_MODEL_IDS;
    }

    /** Parameter name of the mixer inlet count. */
    public static final String PARAM_MIXER_INLET_COUNT = "inlet_count";
    /** Parameter name of the splitter outlet count. */
    public static final String PARAM_SPLITTER_OUTLET_COUNT = "outlet_count";
    /** Parameter name of the pump head in Pa. */
    public static final String PARAM_PUMP_HEAD_PA = "head_pa";
    /** Parameter name of the tank capacity in mol. */
    public static final String PARAM_TANK_CAPACITY_MOL = "capacity_mol";
    /** Parameter name of the tank default outlet flow in mol/s. */
    public static final String PARAM_TANK_OUTLET_FLOW = "outlet_flow_mol_per_s";

    /**
     * Creates one built-in device.
     *
     * @param modelId    one of {@link #builtinModelIds()}
     * @param deviceId   unique device id inside the flowsheet
     * @param parameters creation parameters; may be empty, never {@code null}
     * @return a fresh pure-Java device
     * @throws IllegalArgumentException for a blank device id, an unknown
     *                                  model id or an invalid parameter value
     */
    public static FlowDevice createDevice(String modelId, String deviceId,
                                          Map<String, Double> parameters)
    {
        Objects.requireNonNull(modelId, "modelId");
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("deviceId must not be blank");
        Map<String, Double> params = parameters == null ? Map.of() : parameters;
        return switch (modelId)
        {
            case MODEL_MIXER -> new MixerDevice(deviceId,
                    intParameter(params, PARAM_MIXER_INLET_COUNT, 2, 1, 64));
            case MODEL_SPLITTER -> new SplitterDevice(deviceId,
                    intParameter(params, PARAM_SPLITTER_OUTLET_COUNT, 2, 1, 64));
            case MODEL_PUMP -> new PumpDevice(deviceId,
                    finiteParameter(params, PARAM_PUMP_HEAD_PA, 100_000.0, 0.0));
            case MODEL_TANK -> new TankDevice(deviceId,
                    positiveParameter(params, PARAM_TANK_CAPACITY_MOL, 100.0),
                    finiteParameter(params, PARAM_TANK_OUTLET_FLOW, 0.0, 0.0));
            case MODEL_COMPRESSOR -> new CompressorDevice(deviceId);
            default -> throw new IllegalArgumentException(
                    "unknown built-in unit-operation model id '" + modelId + "'; supported: "
                            + BUILTIN_MODEL_IDS);
        };
    }

    /** True when {@code modelId} is one of the service-free built-in models. */
    public static boolean isBuiltinModelId(String modelId)
    {
        return modelId != null && BUILTIN_MODEL_IDS.contains(modelId);
    }

    private static int intParameter(Map<String, Double> params, String key, int defaultValue,
                                    int minimum, int maximum)
    {
        Double value = params.get(key);
        if (value == null) return defaultValue;
        if (!Double.isFinite(value) || value != Math.rint(value)
                || value < minimum || value > maximum)
            throw new IllegalArgumentException(key + " must be an integer in [" + minimum + ", "
                    + maximum + "], got " + value);
        return (int) (double) value;
    }

    private static double finiteParameter(Map<String, Double> params, String key,
                                          double defaultValue, double minimum)
    {
        Double value = params.get(key);
        if (value == null) return defaultValue;
        if (!Double.isFinite(value) || value < minimum)
            throw new IllegalArgumentException(key + " must be finite and >= " + minimum
                    + ", got " + value);
        return value;
    }

    private static double positiveParameter(Map<String, Double> params, String key,
                                            double defaultValue)
    {
        Double value = params.get(key);
        if (value == null) return defaultValue;
        if (!Double.isFinite(value) || !(value > 0.0))
            throw new IllegalArgumentException(key + " must be finite and > 0, got " + value);
        return value;
    }
}
