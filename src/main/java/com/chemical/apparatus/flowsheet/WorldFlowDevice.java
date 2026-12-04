package com.chemical.apparatus.flowsheet;

import com.chemical.apparatus.network.NodeKind;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One world block (vessel, pump, pipe or jacket) seen as a flowsheet device.
 *
 * <p>Every device owns a mol-based holdup. {@link #beginStep()} mirrors the
 * real container into that holdup, {@link #evaluate} moves material through the
 * connected edge streams, and {@link #commit()} writes the difference back into
 * the world container. That three-phase shape is what lets the scheduler run a
 * solve without touching the world: a failed solve never half-moves material.</p>
 *
 * <p>The device also keeps the batch-vessel ODE behaviour untouched: a vessel's
 * process container keeps being integrated by {@link
 * com.chemical.reaction.ReactionEngine}; this adapter only exchanges liquid
 * with the flowsheet edges. Its old public API is therefore fully preserved.</p>
 */
public final class WorldFlowDevice implements FlowDevice
{
    /** Prefix of the per-port design-flow parameter handed to the device. */
    static final String DESIGN_FLOW_PARAMETER = "out_ml_s.";

    private final String id;
    private final BlockPos pos;
    private final NodeKind kind;
    private final List<PortSpec> ports;
    private final Map<String, PortEdge> inputEdges;
    private final Map<String, PortEdge> outputEdges;
    private final ArrayInventory holdup;
    private final IChemicalContainer container;
    private final BlockEntity blockEntity;
    private final PumpBlockEntity pump;
    private final Runnable markChanged;
    /** Unit operation of a continuous process block; null for the generic storage behaviour. */
    private final ProcessUnit processUnit;

    private final Map<String, Double> startGrams = new LinkedHashMap<>();
    private double startFreeMl;
    private double temperatureK = 298.15;
    private double pressurePa = 101_325.0;
    private final List<String> stepDiagnostics = new ArrayList<>();
    /**
     * The world holdup as it was at {@link #beginStep()}. A sequential solver
     * with a recycle loop evaluates the same device several times per fixed
     * step; every evaluation has to start from this exact state, otherwise a
     * stateful unit (CSTR, storage tank, pump) would advance its inventory once
     * per solver iteration and create or destroy material.
     */
    private final ArrayInventory stepStart = new ArrayInventory();
    private double stepTemperatureK = 298.15;
    private double stepPressurePa = 101_325.0;
    private boolean stepActive;
    private int stepOrdinal;

    WorldFlowDevice(String id,
                    BlockPos pos,
                    NodeKind kind,
                    List<PortSpec> ports,
                    Map<String, PortEdge> inputEdges,
                    Map<String, PortEdge> outputEdges,
                    ArrayInventory holdup,
                    IChemicalContainer container,
                    BlockEntity blockEntity,
                    PumpBlockEntity pump,
                    Runnable markChanged)
    {
        this(id, pos, kind, ports, inputEdges, outputEdges, holdup, container, blockEntity,
                pump, markChanged, null);
    }

    WorldFlowDevice(String id,
                    BlockPos pos,
                    NodeKind kind,
                    List<PortSpec> ports,
                    Map<String, PortEdge> inputEdges,
                    Map<String, PortEdge> outputEdges,
                    ArrayInventory holdup,
                    IChemicalContainer container,
                    BlockEntity blockEntity,
                    PumpBlockEntity pump,
                    Runnable markChanged,
                    ProcessUnit processUnit)
    {
        this.id = id;
        this.pos = pos;
        this.kind = kind;
        this.ports = List.copyOf(ports);
        this.inputEdges = new LinkedHashMap<>(inputEdges);
        this.outputEdges = new LinkedHashMap<>(outputEdges);
        this.holdup = holdup;
        this.container = container;
        this.blockEntity = blockEntity;
        this.pump = pump;
        this.markChanged = markChanged;
        this.processUnit = processUnit;
    }

    // ------------------------------------------------------------ identity ----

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

    public BlockPos pos()
    {
        return pos;
    }

    public NodeKind kind()
    {
        return kind;
    }

    public boolean isPump()
    {
        return kind == NodeKind.PUMP;
    }

    public ArrayInventory holdup()
    {
        return holdup;
    }

    public IChemicalContainer container()
    {
        return container;
    }

    /** Input ports (port name -> incoming edge). */
    public Map<String, PortEdge> inputEdges()
    {
        return inputEdges;
    }

    /** Output ports (port name -> outgoing edge). */
    public Map<String, PortEdge> outputEdges()
    {
        return outputEdges;
    }

    public Collection<String> inputPortNames()
    {
        return inputEdges.keySet();
    }

    public Collection<String> outputPortNames()
    {
        return outputEdges.keySet();
    }

    /** Port spec by name (empty for an unknown port). */
    public PortSpec port(String name)
    {
        for (PortSpec spec : ports)
        {
            if (spec.name().equals(name)) return spec;
        }
        return null;
    }

    /** Diagnostics collected during the last step (player-visible). */
    public List<String> stepDiagnostics()
    {
        return List.copyOf(stepDiagnostics);
    }

    /** Unit operation of a continuous process block, or null for generic storage. */
    public ProcessUnit processUnit()
    {
        return processUnit;
    }

    public boolean isProcessDevice()
    {
        return processUnit != null;
    }

    // --------------------------------------------------------------- step ----

    /**
     * Mirrors the world container into the flowsheet holdup. Called once per
     * fixed step before any device is evaluated.
     */
    public void beginStep() throws DeviceException
    {
        stepDiagnostics.clear();
        if (container == null)
        {
            throw new DeviceException(id, "NO_CONTAINER", "device '" + id + "' has no fluid container");
        }
        startGrams.clear();
        startGrams.putAll(container.getContents());
        HoldupSync.read(container, holdup);
        startFreeMl = Math.max(0.0, container.getFreeVolume());
        temperatureK = Math.max(1.0, container.getTemperature() + 273.15);
        pressurePa = 101_325.0 + Math.max(0.0, container.getPressureBoostKpa()) * 1000.0;
        stepStart.copyFrom(holdup);
        stepTemperatureK = temperatureK;
        stepPressurePa = pressurePa;
        stepActive = true;
        stepOrdinal++;
    }

    /** Monotonic index of the current fixed simulation substep. */
    public int stepOrdinal()
    {
        return stepOrdinal;
    }

    @Override
    public void evaluate(DeviceContext context) throws DeviceException
    {
        if (container == null)
        {
            throw new DeviceException(id, "NO_CONTAINER", "device '" + id + "' has no fluid container");
        }
        if (!(context.dtSeconds() > 0.0) || !Double.isFinite(context.dtSeconds()))
        {
            throw new DeviceException(id, "BAD_DT", "device '" + id + "' received an invalid step");
        }
        // restart from the beginStep snapshot: a recycle solver may evaluate the
        // device several times for the same fixed step
        if (stepActive)
        {
            holdup.copyFrom(stepStart);
            temperatureK = stepTemperatureK;
            pressurePa = stepPressurePa;
        }
        // reject a missing port before any material is touched
        for (String port : inputEdges.keySet())
        {
            if (!context.inputStreams().containsKey(port))
            {
                throw new DeviceException(id, "MISSING_INPUT_STREAM",
                        "device '" + id + "' has no stream for input port '" + port + "'");
            }
        }
        // every output stream is reset to a well-defined zero state first, so a
        // device that later fails cannot leave a stale flow behind
        for (Map.Entry<String, PortEdge> entry : outputEdges.entrySet())
        {
            MutableMaterialStream stream = context.outputStreams().get(entry.getKey());
            if (stream == null)
            {
                throw new DeviceException(id, "MISSING_OUTPUT_STREAM",
                        "device '" + id + "' has no stream for output port '" + entry.getKey() + "'");
            }
            stream.clear();
            stream.setTemperatureK(temperatureK);
            stream.setPressurePa(pressurePa);
            stream.setPhase(holdup.phase());
        }
        if (processUnit != null)
        {
            // continuous unit operation: the core device owns the mass/energy
            // balance; the world container is only the persisted holdup
            try
            {
                processUnit.evaluate(this, context);
            }
            catch (RuntimeException exception)
            {
                com.chemical.ChemicalMod.LOGGER.error("process unit of '{}' threw", id, exception);
                throw exception;
            }
            return;
        }
        absorb(context);
        // the absorb step may have blended a hotter/colder feed into the holdup;
        // downstream pipes/devices must see the mixed temperature, not the stale
        // pre-absorb container temperature
        for (Map.Entry<String, PortEdge> entry : outputEdges.entrySet())
        {
            MutableMaterialStream stream = context.outputStreams().get(entry.getKey());
            if (stream != null) stream.setTemperatureK(temperatureK);
        }
        emit(context);
    }

    /** Absorbs every input stream into the holdup, capacity limited. */
    private void absorb(DeviceContext context) throws DeviceException
    {
        double freeMl = startFreeMl;
        double holdupBefore = holdup.totalAmount();
        double incomingMoles = 0.0;
        double incomingTemperatureMoles = 0.0;
        Phase incomingPhase = null;
        for (Map.Entry<String, PortEdge> entry : inputEdges.entrySet())
        {
            MaterialStream stream = context.inputStreams().get(entry.getKey());
            if (stream == null) continue;
            Map<SpeciesId, Double> moles = new LinkedHashMap<>();
            double inflowMl = 0.0;
            double streamMoles = 0.0;
            for (int index = 0; index < stream.componentCount(); index++)
            {
                SpeciesId species = stream.speciesAt(index);
                double flow = stream.molarFlow(species);
                if (!(flow > 0.0) || !Double.isFinite(flow)) continue;
                double mol = flow * context.dtSeconds();
                moles.put(species, mol);
                streamMoles += mol;
                inflowMl += HoldupSync.volumeMl(species, mol);
            }
            if (moles.isEmpty()) continue;
            if (inflowMl > freeMl + 1.0e-6)
            {
                throw new DeviceException(id, "CAPACITY_EXCEEDED",
                        String.format("device '%s' cannot hold %.2f mL (%.2f mL free)",
                                id, inflowMl, freeMl));
            }
            for (Map.Entry<SpeciesId, Double> entryMol : moles.entrySet())
            {
                holdup.add(entryMol.getKey(), entryMol.getValue());
            }
            incomingMoles += streamMoles;
            incomingTemperatureMoles += streamMoles * stream.temperatureK();
            if (incomingPhase == null) incomingPhase = stream.phase();
            freeMl -= inflowMl;
        }
        if (incomingMoles > 0.0)
        {
            double mixed = holdupBefore * temperatureK + incomingTemperatureMoles;
            temperatureK = mixed / Math.max(1.0e-12, holdupBefore + incomingMoles);
            if (holdupBefore <= 1.0e-12 && incomingPhase != null) holdup.setPhase(incomingPhase);
        }
    }

    /** Emits the scheduled design flow, proportional to the remaining holdup. */
    private void emit(DeviceContext context)
    {
        if (outputEdges.isEmpty()) return;
        double totalDesignMl = 0.0;
        Map<String, Double> portDesignMl = new LinkedHashMap<>();
        for (String port : outputEdges.keySet())
        {
            double design = context.parameters().getOrDefault(DESIGN_FLOW_PARAMETER + port, 0.0);
            if (!Double.isFinite(design) || design < 0.0) design = 0.0;
            portDesignMl.put(port, design);
            totalDesignMl += design;
        }
        double targetMl = totalDesignMl * context.dtSeconds();
        if (!(targetMl > 1.0e-12)) return;
        double availableMl = HoldupSync.totalVolumeMl(holdup);
        if (!(availableMl > 1.0e-12)) return;
        double moveMl = Math.min(targetMl, availableMl);
        double ratio = moveMl / availableMl;

        List<SpeciesId> speciesSnapshot = List.copyOf(HoldupSync.componentSnapshot(holdup));
        for (SpeciesId species : speciesSnapshot)
        {
            double amount = holdup.amount(species);
            if (!(amount > 0.0)) continue;
            double outMol = amount * ratio;
            if (!(outMol > 0.0) || !Double.isFinite(outMol)) continue;
            holdup.remove(species, outMol);
            for (Map.Entry<String, PortEdge> entry : outputEdges.entrySet())
            {
                double design = portDesignMl.getOrDefault(entry.getKey(), 0.0);
                double share = totalDesignMl <= 0.0 ? 0.0 : design / totalDesignMl;
                if (!(share > 0.0)) continue;
                MutableMaterialStream stream = context.outputStreams().get(entry.getKey());
                if (stream == null) continue;
                stream.addMolarFlow(species, outMol * share / context.dtSeconds());
            }
        }
    }

    /**
     * Writes the committed holdup difference back into the world container.
     *
     * @throws DeviceException when the world could not take the material back
     *         (state mismatch; the step is reported instead of losing mass)
     */
    public void commit() throws DeviceException
    {
        if (container == null) return;
        // the legacy pump tank is water-only by design; a process line can pump
        // any liquid. Water is persisted normally (legacy water loops keep their
        // exact behaviour); other species are transient through-flow in the
        // pump: they are absorbed and emitted in the same step, so not writing
        // them back into the water-only tank is what makes the pump a pump.
        boolean waterOnlyTank = pump != null;
        boolean changed;
        if (waterOnlyTank)
        {
            changed = commitWaterOnlyTank();
        }
        else
        {
            changed = HoldupSync.changed(startGrams, currentGrams(), 1.0e-9);
            if (changed)
            {
                double leftover = HoldupSync.applyDelta(container, startGrams, holdup);
                if (leftover > 1.0e-6)
                {
                    throw new DeviceException(id, "COMMIT_OVERFLOW",
                            String.format("device '%s' could not take %.3f g back", id, leftover));
                }
            }
        }
        if (processUnit != null)
        {
            // temperature/pressure and the diagnostics panel are unit state, not
            // part of the mol holdup diff
            try
            {
                processUnit.commit(this);
            }
            catch (RuntimeException exception)
            {
                throw new DeviceException(id, "COMMIT_FAILED",
                        "device '" + id + "' could not commit its unit state: " + exception);
            }
        }
        else if (!(blockEntity instanceof VesselBlockEntity))
        {
            // pipes, pumps and storage tanks must carry the temperature of the
            // material they just absorbed, otherwise a downstream unit sees the
            // stale container temperature (a pump tank started at 20 C would
            // cool a 90 C feed on its first step)
            container.setTemperature(Math.max(0.0, temperatureK - 273.15));
        }
        if (!changed && processUnit == null) return;
        if (markChanged != null) markChanged.run();
        if (blockEntity != null) blockEntity.setChanged();
        if (blockEntity instanceof VesselBlockEntity vessel) vessel.requestSync();
    }

    /**
     * Persists the water part of the holdup into the legacy water-only pump
     * tank; non-water species are through-flow and deliberately not written
     * back. Returns true when the water content changed.
     */
    private boolean commitWaterOnlyTank() throws DeviceException
    {
        SpeciesId water = new SpeciesId("water");
        double before = startGrams.getOrDefault("water", 0.0);
        double after = HoldupSync.molToGrams("water", holdup.amount(water));
        double diff = after - before;
        if (!Double.isFinite(diff) || Math.abs(diff) <= 1.0e-9) return false;
        if (diff > 0.0)
        {
            double leftover = container.insert("water", diff);
            if (leftover > 1.0e-6)
            {
                throw new DeviceException(id, "COMMIT_OVERFLOW",
                        String.format("device '%s' could not take %.3f g back", id, leftover));
            }
        }
        else
        {
            container.extract("water", -diff);
        }
        return true;
    }

    private Map<String, Double> currentGrams()    {
        Map<String, Double> grams = new LinkedHashMap<>();
        for (SpeciesId species : holdup.components())
        {
            grams.put(species.value(), HoldupSync.molToGrams(species.value(), holdup.amount(species)));
        }
        return grams;
    }

    // ------------------------------------------------------ pump parameters ----

    /** Redstone-aware RPM of a pump device (0 for every other kind). */
    public int pumpRpm()
    {
        return pump == null ? 0 : pump.effectiveSpeedRpm();
    }

    /**
     * Design flow of a pump in mL/s, derived from the same per-tick budget the
     * legacy network pass uses ({@link PumpBlockEntity#transferBudgetMl()}),
     * converted from 50 ms ticks to seconds.
     */
    public double pumpBudgetMlPerS()
    {
        if (pump == null) return 0.0;
        int rpm = pump.effectiveSpeedRpm();
        if (rpm <= 0) return 0.0;
        return pump.transferBudgetMl() * 20.0;
    }

    /** Pump head at the current RPM, pascals. */
    public double pumpHeadPa()
    {
        return EdgeHydraulics.pumpHeadPa(pumpRpm());
    }

    /**
     * Switches the legacy pump transport off/on for this device (P3.3 commit
     * mode); a no-op for non-pump devices.
     */
    public void setFlowsheetCommit(boolean commit)
    {
        if (pump != null) pump.setFlowsheetCommit(commit);
    }

    // --------------------------------------------------------------- debug ----

    /** Human-readable device line for {@code /chemical flowsheet}. */
    public String describe()
    {
        StringBuilder builder = new StringBuilder();
        builder.append(id).append(' ').append(kind.label()).append(" @")
                .append(pos.getX()).append(',').append(pos.getY()).append(',').append(pos.getZ());
        builder.append(" ports[");
        for (PortSpec spec : ports)
        {
            builder.append(spec.name()).append(spec.direction() == PortDirection.OUT ? "(out)" : "(in)").append(' ');
        }
        builder.append(']');
        if (pump != null)
        {
            builder.append(" rpm=").append(pumpRpm()).append(" mode=")
                    .append(pump.isExtractMode() ? "EXTRACT" : "INSERT");
        }
        if (processUnit != null)
        {
            String unitLine = processUnit.describe();
            if (unitLine != null && !unitLine.isBlank()) builder.append(" [").append(unitLine).append(']');
        }
        return builder.toString();
    }

    @Override
    public String toString()
    {
        return "WorldFlowDevice{" + id + ", " + kind + ", ports=" + ports.size() + '}';
    }
}
