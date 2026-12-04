package com.chemical.core.unitop.impl;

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
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.ThermoException;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Common base for the P3.4 unit operations.
 *
 * <p>Responsibilities kept here, once:</p>
 * <ul>
 *   <li>immutable id/port list with duplicate-port rejection;</li>
 *   <li>safe port lookup (a missing input is a {@link UnitOpDiagnostics#MISSING_INPUT}
 *       failure, a missing output is simply not connected);</li>
 *   <li>validation of stream numbers, so a device never propagates NaN/negative
 *       flow into the solver;</li>
 *   <li>parameter lookup with finite-value enforcement;</li>
 *   <li>translation of package-internal {@link UnitOpException}s into the frozen
 *       {@link DeviceException} contract (concrete devices implement
 *       {@link #evaluateDevice(DeviceContext)}).</li>
 * </ul>
 *
 * <p>Port capacity is advisory at tier 1: devices enforce their own capacity and
 * the graphs are compiled from world blocks, so every device port advertises an
 * unbounded capacity ({@code 0}).</p>
 */
public abstract class AbstractFlowDevice implements FlowDevice
{
    /** Tier-1 port capacity is advisory; devices enforce their own limits. */
    protected static final double ADVISORY_PORT_CAPACITY = 0.0;

    private final String id;
    private final List<PortSpec> ports;

    protected AbstractFlowDevice(String id, List<PortSpec> ports)
    {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("device id must not be blank");
        Objects.requireNonNull(ports, "ports");
        Set<String> names = new LinkedHashSet<>();
        for (PortSpec port : ports)
        {
            Objects.requireNonNull(port, "port");
            if (!names.add(port.name()))
                throw new IllegalArgumentException("device '" + id + "' declares duplicate port '" + port.name() + "'");
        }
        this.id = id;
        this.ports = List.copyOf(ports);
    }

    @Override
    public final String id()
    {
        return id;
    }

    @Override
    public final List<PortSpec> ports()
    {
        return ports;
    }

    /**
     * Evaluates one solve step. Runtime failures are converted to a
     * {@link DeviceException} with a stable diagnostic code; the solver then
     * reports them instead of crashing.
     */
    @Override
    public final void evaluate(DeviceContext context) throws DeviceException
    {
        Objects.requireNonNull(context, "context");
        if (!id.equals(context.deviceId()))
            throw failure(UnitOpDiagnostics.DEVICE_ID_MISMATCH, "context device id '" + context.deviceId()
                    + "' does not match device '" + id + "'");
        try
        {
            evaluateDevice(context);
        }
        catch (UnitOpException exception)
        {
            throw failure(exception.diagnosticCode(), exception.getMessage());
        }
    }

    /** Device-specific evaluation; implement with port reads/writes and validation. */
    protected abstract void evaluateDevice(DeviceContext context) throws DeviceException;

    // ------------------------------------------------------------------
    // ports
    // ------------------------------------------------------------------

    protected static PortSpec inlet(String name)
    {
        return inlet(name, PortType.LIQUID);
    }

    protected static PortSpec inlet(String name, PortType type)
    {
        return new PortSpec(name, type, PortDirection.IN, ADVISORY_PORT_CAPACITY, false);
    }

    protected static PortSpec outlet(String name, PortType type)
    {
        return new PortSpec(name, type, PortDirection.OUT, ADVISORY_PORT_CAPACITY, false);
    }

    /** Port type used by a device that operates on one phase. */
    protected static PortType portTypeFor(Phase phase)
    {
        Objects.requireNonNull(phase, "phase");
        return switch (phase)
        {
            case GAS -> PortType.GAS;
            case SOLID -> PortType.SOLID;
            case LIQUID, AQUEOUS -> PortType.LIQUID;
        };
    }

    /** Connected input stream or {@code null}; callers decide whether it is required. */
    protected final MaterialStream input(DeviceContext context, String port)
    {
        return context.inputStreams().get(port);
    }

    /** Connected output stream or {@code null} when the port is left open. */
    protected final MutableMaterialStream output(DeviceContext context, String port)
    {
        return context.outputStreams().get(port);
    }

    /** Required input stream. */
    protected final MaterialStream requireInput(DeviceContext context, String port) throws DeviceException
    {
        MaterialStream stream = context.inputStreams().get(port);
        if (stream == null)
            throw failure(UnitOpDiagnostics.MISSING_INPUT,
                    "device '" + id + "' has no stream connected to input port '" + port + "'");
        return stream;
    }

    // ------------------------------------------------------------------
    // validation
    // ------------------------------------------------------------------

    /**
     * Rejects non-finite/negative component flows and non-positive temperature or
     * negative pressure. Unknown species are not rejected here: the device's
     * thermo model reports missing data explicitly.
     */
    protected final void verifyStream(MaterialStream stream, String what) throws DeviceException
    {
        Objects.requireNonNull(stream, what);
        Phase phase = stream.phase();
        if (phase == null)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT, what + " has no phase");
        if (!Double.isFinite(stream.temperatureK()) || stream.temperatureK() <= 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    what + " temperature must be finite and > 0 K, got " + stream.temperatureK());
        if (!Double.isFinite(stream.pressurePa()) || stream.pressurePa() < 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    what + " pressure must be finite and >= 0 Pa, got " + stream.pressurePa());
        for (SpeciesId species : stream.components())
        {
            if (species == null)
                throw failure(UnitOpDiagnostics.NON_FINITE_INPUT, what + " contains a null species");
            double flow = stream.molarFlow(species);
            if (!Double.isFinite(flow) || flow < 0.0)
                throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                        what + " flow of " + species + " must be finite and >= 0, got " + flow);
        }
    }

    /** Validates an inventory amount vector (non-negative, finite). */
    protected final void verifyInventory(com.chemical.core.stream.StreamApi.Inventory inventory,
                                         String what) throws DeviceException
    {
        Objects.requireNonNull(inventory, what);
        if (!Double.isFinite(inventory.temperatureK()) || inventory.temperatureK() <= 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    what + " temperature must be finite and > 0 K, got " + inventory.temperatureK());
        double total = inventory.totalAmount();
        if (!Double.isFinite(total) || total < 0.0)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                    what + " total amount must be finite and >= 0, got " + total);
        for (SpeciesId species : inventory.components())
        {
            double amount = inventory.amount(species);
            if (!Double.isFinite(amount) || amount < 0.0)
                throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                        what + " amount of " + species + " must be finite and >= 0, got " + amount);
        }
    }

    // ------------------------------------------------------------------
    // parameters
    // ------------------------------------------------------------------

    /** Runtime parameter, falling back to the constructor default; must be finite. */
    protected final double parameter(DeviceContext context, String name, double fallback) throws DeviceException
    {
        Double value = context.parameters().get(name);
        if (value == null) return fallback;
        if (!Double.isFinite(value))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + name + "' must be finite, got " + value);
        return value;
    }

    /** Non-negative runtime parameter. */
    protected final double nonNegativeParameter(DeviceContext context, String name, double fallback)
            throws DeviceException
    {
        double value = parameter(context, name, fallback);
        if (value < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + name + "' must be >= 0, got " + value);
        return value;
    }

    /** Strictly positive runtime parameter. */
    protected final double positiveParameter(DeviceContext context, String name, double fallback)
            throws DeviceException
    {
        double value = parameter(context, name, fallback);
        if (!(value > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + name + "' must be > 0, got " + value);
        return value;
    }

    /** Boolean-as-0/1 runtime flag; values other than exactly 0/1 are rejected. */
    protected final boolean flag(DeviceContext context, String name, boolean fallback) throws DeviceException
    {
        double value = parameter(context, name, fallback ? 1.0 : 0.0);
        if (value == 1.0) return true;
        if (value == 0.0) return false;
        throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                "parameter '" + name + "' must be 0 or 1, got " + value);
    }

    // ------------------------------------------------------------------
    // stream helpers
    // ------------------------------------------------------------------

    /** Non-zero molar flows of a stream, in component order. */
    protected static Map<SpeciesId, Double> flowsOf(MaterialStream stream)
    {
        Objects.requireNonNull(stream, "stream");
        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
        for (SpeciesId species : stream.components())
        {
            double flow = stream.molarFlow(species);
            if (flow != 0.0) flows.put(species, flow);
        }
        return flows;
    }

    /** Adds every non-zero component flow of {@code source} into {@code target}. */
    protected static void accumulateFlows(Map<SpeciesId, Double> target, MaterialStream source)
    {
        for (SpeciesId species : source.components())
        {
            double flow = source.molarFlow(species);
            if (flow == 0.0) continue;
            target.merge(species, flow, Double::sum);
        }
    }

    /** Replaces an output stream's composition and state. */
    protected static void writeStream(MutableMaterialStream stream,
                                      Map<SpeciesId, Double> flows,
                                      double temperatureK,
                                      double pressurePa,
                                      Phase phase)
    {
        Objects.requireNonNull(stream, "stream");
        stream.clear();
        for (Map.Entry<SpeciesId, Double> entry : flows.entrySet())
        {
            double flow = entry.getValue();
            if (!Double.isFinite(flow) || flow < 0.0)
                throw new IllegalArgumentException("output flow for " + entry.getKey()
                        + " must be finite and >= 0, got " + flow);
            if (flow > 0.0) stream.setMolarFlow(entry.getKey(), flow);
        }
        stream.setTemperatureK(temperatureK);
        stream.setPressurePa(pressurePa);
        stream.setPhase(phase);
    }

    /** Enthalpy flow with tier-1 failures translated into the unit-op diagnostic channel. */
    protected static double enthalpyFlow(ThermoApi.EnthalpyService enthalpyService, MaterialStream stream)
    {
        try
        {
            return enthalpyService.enthalpyFlowW(stream);
        }
        catch (ThermoException exception)
        {
            throw new UnitOpException(UnitOpDiagnostics.THERMO_UNAVAILABLE,
                    "tier-1 enthalpy is not available for this stream: " + exception.getMessage(), exception);
        }
    }

    /** Builds the device failure with this device's id. */
    protected final DeviceException failure(String code, String message)
    {
        return new DeviceException(id, code, message);
    }
}
