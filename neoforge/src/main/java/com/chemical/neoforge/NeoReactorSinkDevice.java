package com.chemical.neoforge;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * V20 P4d: flowsheet sink that hands the pumped stream to the reactor's
 * existing water-input path. It consumes the water-input semantics used by
 * P2b (moles per tick) but keeps the reactor ODE and temperature model
 * untouched.
 *
 * <p>The whole stream is validated before any species is accepted. A stream
 * carrying a species the reactor feed does not support fails the solve with
 * {@code UNSUPPORTED_SPECIES} instead of silently dropping mass.</p>
 */
final class NeoReactorSinkDevice implements FlowDevice
{
    static final String ID = "reactor";
    static final String PORT_IN = "in";
    static final String UNSUPPORTED_SPECIES = "UNSUPPORTED_SPECIES";

    private final NeoFlowsheetLine.ReactorFeed feed;
    private double lastMoles;
    private double lastTotalFlow;
    private double lastTemperatureK = Double.NaN;
    private double lastPressurePa = Double.NaN;

    NeoReactorSinkDevice(NeoFlowsheetLine.ReactorFeed feed)
    {
        if (feed == null) throw new IllegalArgumentException("reactor feed is required");
        this.feed = feed;
    }

    @Override
    public String id()
    {
        return ID;
    }

    @Override
    public List<PortSpec> ports()
    {
        return List.of(new PortSpec(PORT_IN, PortType.LIQUID, PortDirection.IN, 0.0, false));
    }

    @Override
    public void evaluate(DeviceContext context) throws DeviceException
    {
        MaterialStream in = context.inputStreams().get(PORT_IN);
        if (in == null)
            throw failure(UnitOpDiagnostics.MISSING_INPUT, "reactor sink has no stream connected to port 'in'");
        if (in.phase() == null)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT, "reactor sink stream has no phase");
        if (!Double.isFinite(in.temperatureK()) || in.temperatureK() <= 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    "reactor sink temperature must be finite and > 0 K, got " + in.temperatureK());
        if (!Double.isFinite(in.pressurePa()) || in.pressurePa() < 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    "reactor sink pressure must be finite and >= 0 Pa, got " + in.pressurePa());

        Map<SpeciesId, Double> flows = new LinkedHashMap<>();
        double totalFlow = 0.0;
        for (SpeciesId species : in.components())
        {
            if (species == null)
                throw failure(UnitOpDiagnostics.NON_FINITE_INPUT, "reactor sink stream contains a null species");
            double flow = in.molarFlow(species);
            if (!Double.isFinite(flow) || flow < 0.0)
                throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                        "reactor sink flow of " + species + " must be finite and >= 0, got " + flow);
            if (flow == 0.0) continue;
            if (!feed.supports(species))
                throw failure(UNSUPPORTED_SPECIES,
                        "reactor sink does not accept species '" + species + "'");
            flows.put(species, flow);
            totalFlow += flow;
        }
        if (!Double.isFinite(totalFlow))
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT, "reactor sink total flow is not finite");

        double dt = context.dtSeconds();
        double accepted = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : flows.entrySet())
        {
            double moles = entry.getValue() * dt;
            if (!Double.isFinite(moles) || moles < 0.0)
                throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                        "reactor sink amount for " + entry.getKey() + " must be finite and >= 0, got " + moles);
            if (moles == 0.0) continue;
            feed.accept(entry.getKey(), moles, in.temperatureK());
            accepted += moles;
        }
        lastMoles = accepted;
        lastTotalFlow = totalFlow;
        lastTemperatureK = in.temperatureK();
        lastPressurePa = in.pressurePa();
    }

    /** Clears per-step observations before a solve; not part of the flowsheet contract. */
    void resetStep()
    {
        lastMoles = 0.0;
        lastTotalFlow = 0.0;
        lastTemperatureK = Double.NaN;
        lastPressurePa = Double.NaN;
    }

    double lastMoles()
    {
        return lastMoles;
    }

    double lastTotalFlow()
    {
        return lastTotalFlow;
    }

    double lastTemperatureK()
    {
        return lastTemperatureK;
    }

    double lastPressurePa()
    {
        return lastPressurePa;
    }

    private static DeviceException failure(String code, String message)
    {
        return new DeviceException(ID, code, message);
    }
}
