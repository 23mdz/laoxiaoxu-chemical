package examplepack.line;

import com.chemical.api.DeviceModelProvider;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The three device computation models of the headless cross-mod line:
 * a built-in {@code water} feed, a +10 K heater, and a sink.
 *
 * <p>Every model implements only the public {@code FlowDevice} interface and
 * is created by a public {@code DeviceModelProvider}. The model ids use the
 * provider grammar {@code [a-z][a-z0-9_.-]{0,63}} (no colon); a separate
 * {@code DeviceSpi} id would use {@code namespace:path}.</p>
 */
public final class ExampleDevices
{
    /** Model id of the water feed (no colon). */
    public static final String FEED_MODEL_ID = "examplepack.line_feed";
    /** Model id of the heater (no colon). */
    public static final String HEATER_MODEL_ID = "examplepack.line_heater";
    /** Model id of the sink (no colon). */
    public static final String SINK_MODEL_ID = "examplepack.line_sink";
    /** Runtime species id of Chemical's built-in water (no namespace). */
    public static final String WATER_SPECIES_ID = "water";
    /** Output port name of the feed. */
    public static final String FEED_OUT = "liquid_out";
    /** Input port name of the heater. */
    public static final String HEATER_IN = "in";
    /** Output port name of the heater. */
    public static final String HEATER_OUT = "out";
    /** Input port name of the sink. */
    public static final String SINK_IN = "in";

    private ExampleDevices()
    {
    }

    /** Ports of the feed: one LIQUID OUT. */
    public static List<PortSpec> feedPorts()
    {
        return List.of(new PortSpec(FEED_OUT, PortType.LIQUID, PortDirection.OUT, 100.0, false));
    }

    /** Ports of the heater: LIQUID IN -> LIQUID OUT. */
    public static List<PortSpec> heaterPorts()
    {
        return List.of(
                new PortSpec(HEATER_IN, PortType.LIQUID, PortDirection.IN, 100.0, false),
                new PortSpec(HEATER_OUT, PortType.LIQUID, PortDirection.OUT, 100.0, false));
    }

    /** Ports of the sink: one LIQUID IN. */
    public static List<PortSpec> sinkPorts()
    {
        return List.of(new PortSpec(SINK_IN, PortType.LIQUID, PortDirection.IN, 100.0, false));
    }

    /** Constant liquid-water source; emits the built-in runtime species {@code water}. */
    public static final class Feed implements FlowDevice
    {
        private final String id;
        private final double flowMolPerS;
        private final double temperatureK;
        private final double pressurePa;

        /**
         * @param id          flowsheet device id
         * @param flowMolPerS water molar flow, finite and > 0
         * @param temperatureK feed temperature, finite and > 0
         * @param pressurePa  feed pressure, finite and >= 0
         */
        public Feed(String id, double flowMolPerS, double temperatureK, double pressurePa)
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("id must not be blank");
            if (!Double.isFinite(flowMolPerS) || !(flowMolPerS > 0.0))
                throw new IllegalArgumentException("flowMolPerS must be finite and > 0, got " + flowMolPerS);
            if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
                throw new IllegalArgumentException("temperatureK must be finite and > 0, got " + temperatureK);
            if (!Double.isFinite(pressurePa) || pressurePa < 0.0)
                throw new IllegalArgumentException("pressurePa must be finite and >= 0, got " + pressurePa);
            this.id = id;
            this.flowMolPerS = flowMolPerS;
            this.temperatureK = temperatureK;
            this.pressurePa = pressurePa;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return feedPorts();
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            MutableMaterialStream out = context.outputStreams().get(FEED_OUT);
            if (out == null)
                throw new DeviceException(context.deviceId(), "MISSING_PORT",
                        "water feed needs a connected '" + FEED_OUT + "' port");
            out.clear();
            out.setMolarFlow(new SpeciesId(WATER_SPECIES_ID), flowMolPerS);
            out.setTemperatureK(temperatureK);
            out.setPressurePa(pressurePa);
            out.setPhase(Phase.LIQUID);
        }
    }

    /** Creates {@link Feed} instances from {@code flowMolPerS}, {@code temperatureK} and {@code pressurePa}. */
    public static final class FeedProvider implements DeviceModelProvider
    {
        /** Default water feed, mol/s. */
        public static final double DEFAULT_FLOW = 0.1;
        /** Default feed temperature, K. */
        public static final double DEFAULT_TEMPERATURE_K = 298.15;
        /** Default feed pressure, Pa. */
        public static final double DEFAULT_PRESSURE_PA = 101_325.0;

        @Override
        public String modelId()
        {
            return FEED_MODEL_ID;
        }

        @Override
        public FlowDevice create(String deviceId, Map<String, Double> parameters)
        {
            if (deviceId == null || deviceId.isBlank())
                throw new IllegalArgumentException("deviceId must not be blank");
            Map<String, Double> params = parameters == null ? Map.of() : parameters;
            return new Feed(deviceId,
                    params.getOrDefault("flowMolPerS", DEFAULT_FLOW),
                    params.getOrDefault("temperatureK", DEFAULT_TEMPERATURE_K),
                    params.getOrDefault("pressurePa", DEFAULT_PRESSURE_PA));
        }
    }

    /** Copies every component from {@code in} to {@code out} and adds {@code deltaK} kelvin. */
    public static final class Heater implements FlowDevice
    {
        private final String id;
        private final double deltaK;

        /**
         * @param id     flowsheet device id
         * @param deltaK temperature increase, finite
         */
        public Heater(String id, double deltaK)
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("id must not be blank");
            if (!Double.isFinite(deltaK)) throw new IllegalArgumentException("deltaK must be finite");
            this.id = id;
            this.deltaK = deltaK;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return heaterPorts();
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            MaterialStream in = context.inputStreams().get(HEATER_IN);
            MutableMaterialStream out = context.outputStreams().get(HEATER_OUT);
            if (in == null || out == null)
                throw new DeviceException(context.deviceId(), "MISSING_PORT",
                        "heater needs connected '" + HEATER_IN + "' and '" + HEATER_OUT + "' ports");
            out.clear();
            for (SpeciesId species : in.components())
            {
                double flow = in.molarFlow(species);
                if (flow > 0.0) out.addMolarFlow(species, flow);
            }
            out.setTemperatureK(in.temperatureK() + deltaK);
            out.setPressurePa(in.pressurePa());
            out.setPhase(in.phase());
        }
    }

    /** Creates {@link Heater} instances from {@code deltaK} (default 10 K). */
    public static final class HeaterProvider implements DeviceModelProvider
    {
        /** Default temperature increase, K. */
        public static final double DEFAULT_DELTA_K = 10.0;

        @Override
        public String modelId()
        {
            return HEATER_MODEL_ID;
        }

        @Override
        public FlowDevice create(String deviceId, Map<String, Double> parameters)
        {
            if (deviceId == null || deviceId.isBlank())
                throw new IllegalArgumentException("deviceId must not be blank");
            Map<String, Double> params = parameters == null ? Map.of() : parameters;
            return new Heater(deviceId, params.getOrDefault("deltaK", DEFAULT_DELTA_K));
        }
    }

    /** Records an immutable snapshot of the last input stream; no state is retained in the solver. */
    public static final class Sink implements FlowDevice
    {
        /** Immutable snapshot of the last input stream seen by the sink. */
        public record Snapshot(Map<String, Double> flows, double temperatureK,
                               double pressurePa, String phase)
        {
            public Snapshot
            {
                flows = Map.copyOf(flows);
            }
        }

        private final String id;
        private volatile Snapshot lastInput;

        public Sink(String id)
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("id must not be blank");
            this.id = id;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return sinkPorts();
        }

        @Override
        public void evaluate(DeviceContext context)
        {
            MaterialStream in = context.inputStreams().get(SINK_IN);
            if (in == null)
            {
                lastInput = new Snapshot(Map.of(), 0.0, 0.0, "");
                return;
            }
            Map<String, Double> flows = new LinkedHashMap<>();
            for (SpeciesId species : in.components())
            {
                double flow = in.molarFlow(species);
                if (flow > 0.0) flows.put(species.value(), flow);
            }
            lastInput = new Snapshot(flows, in.temperatureK(), in.pressurePa(), in.phase().name());
        }

        /** Snapshot of the last evaluated input, or {@code null} before the first solve. */
        public Snapshot lastInput()
        {
            return lastInput;
        }
    }

    /** Creates {@link Sink} instances. */
    public static final class SinkProvider implements DeviceModelProvider
    {
        @Override
        public String modelId()
        {
            return SINK_MODEL_ID;
        }

        @Override
        public FlowDevice create(String deviceId, Map<String, Double> parameters)
        {
            if (deviceId == null || deviceId.isBlank())
                throw new IllegalArgumentException("deviceId must not be blank");
            return new Sink(deviceId);
        }
    }
}
