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

    private final Map<String, Double> startGrams = new LinkedHashMap<>();
    private double startFreeMl;
    private double temperatureK = 298.15;
    private double pressurePa = 101_325.0;
    private final List<String> stepDiagnostics = new ArrayList<>();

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
        absorb(context);
        emit(context);
    }

    /** Absorbs every input stream into the holdup, capacity limited. */
    private void absorb(DeviceContext context) throws DeviceException
    {
        double freeMl = startFreeMl;
        for (Map.Entry<String, PortEdge> entry : inputEdges.entrySet())
        {
            MaterialStream stream = context.inputStreams().get(entry.getKey());
            if (stream == null) continue;
            Map<SpeciesId, Double> moles = new LinkedHashMap<>();
            double inflowMl = 0.0;
            for (int index = 0; index < stream.componentCount(); index++)
            {
                SpeciesId species = stream.speciesAt(index);
                double flow = stream.molarFlow(species);
                if (!(flow > 0.0) || !Double.isFinite(flow)) continue;
                double mol = flow * context.dtSeconds();
                moles.put(species, mol);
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
            freeMl -= inflowMl;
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
        if (!HoldupSync.changed(startGrams, currentGrams(), 1.0e-9)) return;
        double leftover = HoldupSync.applyDelta(container, startGrams, holdup);
        if (leftover > 1.0e-6)
        {
            throw new DeviceException(id, "COMMIT_OVERFLOW",
                    String.format("device '%s' could not take %.3f g back", id, leftover));
        }
        if (markChanged != null) markChanged.run();
        if (blockEntity != null) blockEntity.setChanged();
        if (blockEntity instanceof VesselBlockEntity vessel) vessel.requestSync();
    }

    private Map<String, Double> currentGrams()
    {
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
        return builder.toString();
    }

    @Override
    public String toString()
    {
        return "WorldFlowDevice{" + id + ", " + kind + ", ports=" + ports.size() + '}';
    }
}
