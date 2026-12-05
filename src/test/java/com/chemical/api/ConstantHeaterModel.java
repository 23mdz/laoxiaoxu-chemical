package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.List;
import java.util.Map;

/**
 * Test extension: a constant-temperature heater model registered through
 * {@code META-INF/services/com.chemical.api.DeviceModelProvider}.
 *
 * <p>The model has one liquid IN port ({@code "in"}) and one liquid OUT port
 * ({@code "out"}). It copies the inlet composition and pressure to the outlet
 * and forces the outlet to {@value #PARAM_TARGET_TEMPERATURE} (default
 * {@value #DEFAULT_TARGET_TEMPERATURE_K} K), which makes it easy to observe in
 * a solver test that the provider-created device really ran.</p>
 */
public final class ConstantHeaterModel implements DeviceModelProvider
{
    /** Stable model id used by the ServiceLoader test configuration. */
    public static final String MODEL_ID = "test.constant_heater";

    /** Model parameter: outlet temperature in kelvin. */
    public static final String PARAM_TARGET_TEMPERATURE = "targetTemperatureK";

    /** Default outlet temperature when the parameter is absent. */
    public static final double DEFAULT_TARGET_TEMPERATURE_K = 340.0;

    private static final List<PortSpec> PORTS = List.of(
            new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false),
            new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false));

    /** Required by ServiceLoader. */
    public ConstantHeaterModel()
    {
    }

    @Override
    public String modelId()
    {
        return MODEL_ID;
    }

    @Override
    public FlowDevice create(String deviceId, Map<String, Double> parameters)
    {
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("device id must not be blank");
        if (parameters == null)
            throw new IllegalArgumentException("parameters must not be null");
        Map<String, Double> copy = Map.copyOf(parameters);
        double target = copy.getOrDefault(PARAM_TARGET_TEMPERATURE, DEFAULT_TARGET_TEMPERATURE_K);
        if (!Double.isFinite(target) || target <= 0.0)
            throw new IllegalArgumentException(
                    PARAM_TARGET_TEMPERATURE + " must be finite and > 0: " + target);
        return new HeaterDevice(deviceId, target);
    }

    private static final class HeaterDevice implements FlowDevice
    {
        private final String id;
        private final double targetTemperatureK;

        private HeaterDevice(String id, double targetTemperatureK)
        {
            this.id = id;
            this.targetTemperatureK = targetTemperatureK;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return PORTS;
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            MaterialStream in = context.inputStreams().get("in");
            MutableMaterialStream out = context.outputStreams().get("out");
            if (in == null || out == null)
                throw new DeviceException(context.deviceId(), "MISSING_PORT",
                        "constant heater needs one connected 'in' and 'out' port");
            out.clear();
            for (SpeciesId species : in.components())
            {
                out.setMolarFlow(species, in.molarFlow(species));
            }
            out.setTemperatureK(targetTemperatureK);
            out.setPressurePa(in.pressurePa());
            out.setPhase(in.phase());
        }
    }
}
