package com.chemical.core.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Shared pure-Java device fixtures for the flowsheet tests. */
final class TestDevices
{
    private TestDevices()
    {
    }

    @FunctionalInterface
    interface DeviceBody
    {
        void evaluate(DeviceContext context) throws DeviceException;
    }

    static final class TestDevice implements FlowDevice
    {
        private final String id;
        private final List<PortSpec> ports;
        private final DeviceBody body;

        TestDevice(String id, List<PortSpec> ports, DeviceBody body)
        {
            this.id = Objects.requireNonNull(id, "device id");
            this.ports = List.copyOf(ports);
            this.body = Objects.requireNonNull(body, "device body");
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return ports;
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            body.evaluate(context);
        }
    }

    static FlowDevice device(String id, List<PortSpec> ports, DeviceBody body)
    {
        return new TestDevice(id, ports, body);
    }

    static PortSpec in(String name)
    {
        return in(name, PortType.LIQUID);
    }

    static PortSpec in(String name, PortType type)
    {
        return new PortSpec(name, type, PortDirection.IN, 100.0, false);
    }

    static PortSpec out(String name)
    {
        return out(name, PortType.LIQUID);
    }

    static PortSpec out(String name, PortType type)
    {
        return new PortSpec(name, type, PortDirection.OUT, 100.0, false);
    }

    static SpeciesId species(String id)
    {
        return new SpeciesId(id);
    }

    /** Replaces one output stream composition and state. */
    static void write(DeviceContext context, String port, Map<SpeciesId, Double> composition,
                      double temperatureK, double pressurePa)
    {
        MutableMaterialStream stream = context.outputStreams().get(port);
        if (stream == null)
            throw new IllegalStateException("device '" + context.deviceId()
                    + "' has no connected output port '" + port + "'");
        stream.clear();
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
        {
            stream.setMolarFlow(entry.getKey(), entry.getValue());
        }
        stream.setTemperatureK(temperatureK);
        stream.setPressurePa(pressurePa);
    }

    static void write(DeviceContext context, String port, Map<SpeciesId, Double> composition)
    {
        write(context, port, composition, 298.15, 101_325.0);
    }

    static double read(DeviceContext context, String port, SpeciesId species)
    {
        return context.inputStreams().get(port).molarFlow(species);
    }
}
