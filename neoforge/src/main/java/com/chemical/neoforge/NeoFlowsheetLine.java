package com.chemical.neoforge;

import com.chemical.ChemConstants;
import com.chemical.core.flowsheet.FlowsheetApi;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.unitop.impl.HeaterDevice;
import com.chemical.core.unitop.impl.PumpDevice;
import com.chemical.core.unitop.impl.TankDevice;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;

/**
 * V20 P4d: pure-Java process line tank -> pump -> heater -> reactor sink.
 *
 * <p>Every server tick the pump block entity drives this line with the tank's
 * real {@link Inventory}; the ported sequential solver evaluates the ported
 * {@link TankDevice}, {@link PumpDevice} and {@link HeaterDevice} devices and
 * a small sink that hands the stream to the reactor's existing water input.
 * The line owns no Minecraft objects, so JUnit can cover topology, pumping,
 * conservation, heater duty and failure isolation without a server.</p>
 *
 * <p>The heater is omitted when tier-1 thermo data are unavailable, keeping
 * the P2b tank -> pump -> reactor path operational. The reactor's temperature
 * and ODE stay owned by {@code NeoReactorBlockEntity}; this line only replaces
 * the former direct {@code tank.extractWater -> reactor.addWaterInput} call.</p>
 */
public final class NeoFlowsheetLine
{
    public static final String TANK_ID = "tank";
    public static final String PUMP_ID = "pump";
    public static final String HEATER_ID = "heater";
    public static final String REACTOR_ID = NeoReactorSinkDevice.ID;

    /** Pump throughput in mol/s; 0.25 mol/tick at 20 TPS (the P2b rate). */
    public static final double FEED_MOL_PER_SECOND = 5.0;
    /** Pump head added to the suction pressure. */
    public static final double PUMP_HEAD_PA = 100_000.0;
    /** Heater duty used when the driving mantle is active, W. */
    public static final double HEATER_DUTY_W = 2_000.0;
    /** Tank capacity used by the world line, mol. */
    public static final double TANK_CAPACITY_MOLES = NeoDeviceLogic.TANK_CAPACITY_MOLES;
    /** Species accepted by the world tank/pump line. */
    public static final SpeciesId WATER = NeoDeviceNbt.WATER;

    /** Reactor inlet callback; the world implementation adds water to the ODE engine. */
    public interface ReactorFeed
    {
        boolean supports(SpeciesId species);

        void accept(SpeciesId species, double moles, double temperatureK);
    }

    /** Strict water-only reactor feed around the existing {@code addWaterInput} path. */
    public static ReactorFeed waterFeed(DoubleConsumer waterInput)
    {
        if (waterInput == null) throw new IllegalArgumentException("water input sink is required");
        return new ReactorFeed()
        {
            @Override
            public boolean supports(SpeciesId species)
            {
                return WATER.equals(species);
            }

            @Override
            public void accept(SpeciesId species, double moles, double temperatureK)
            {
                if (!WATER.equals(species))
                    throw new IllegalArgumentException("water reactor feed cannot accept species '" + species + "'");
                waterInput.accept(moles);
            }
        };
    }

    /** Heater duty policy: an active heating mantle supplies the 2000 W duty. */
    public static double heaterDutyW(boolean mantleActive)
    {
        return mantleActive ? HEATER_DUTY_W : 0.0;
    }

    /** The P2b pump rate in mol/tick; equals {@code NeoDeviceLogic.PUMP_MOL_PER_TICK}. */
    public static double feedMolPerTick()
    {
        return FEED_MOL_PER_SECOND * ChemConstants.TICK_SECONDS;
    }

    private final SequentialSolver solver = new SequentialSolver();
    private final Flowsheet flowsheet;
    private final HeaterDevice heater;
    private final NeoReactorSinkDevice sink;
    private final ThermoApi.EnthalpyService enthalpyService;
    private SolveReport lastReport;
    private double lastMovedMoles;
    private double lastStreamTemperatureK;
    private double lastStreamPressurePa;
    private double lastStreamTotalFlow;
    private double lastDutyW;

    /**
     * Builds the line once. A warm-up solve with the pump stopped makes the
     * solver create its tank inventory and edge streams without moving mass.
     *
     * @param feed            reactor sink; must support every species sent
     * @param enthalpyService tier-1 enthalpy service; {@code null} omits the heater
     * @param tankCapacityMol tank capacity, mol
     */
    public NeoFlowsheetLine(ReactorFeed feed,
                            ThermoApi.EnthalpyService enthalpyService,
                            double tankCapacityMol)
    {
        if (feed == null) throw new IllegalArgumentException("reactor feed is required");
        if (!Double.isFinite(tankCapacityMol) || !(tankCapacityMol > 0.0))
            throw new IllegalArgumentException("tank capacity must be finite and > 0 mol, got " + tankCapacityMol);
        this.enthalpyService = enthalpyService;
        TankDevice tank = new TankDevice(TANK_ID, tankCapacityMol, 0.0);
        PumpDevice pump = new PumpDevice(PUMP_ID, PUMP_HEAD_PA);
        this.sink = new NeoReactorSinkDevice(feed);
        List<PortEdge> edges = new ArrayList<>();
        edges.add(new PortEdge("tank-pump", TANK_ID, "out", PUMP_ID, "in"));
        if (enthalpyService != null)
        {
            this.heater = new HeaterDevice(HEATER_ID, enthalpyService, 0.0);
            edges.add(new PortEdge("pump-heater", PUMP_ID, "out", HEATER_ID, "in"));
            edges.add(new PortEdge("heater-reactor", HEATER_ID, "out", REACTOR_ID, NeoReactorSinkDevice.PORT_IN));
            this.flowsheet = FlowsheetApi.compile(List.of(tank, pump, heater, sink), edges);
        }
        else
        {
            this.heater = null;
            edges.add(new PortEdge("pump-reactor", PUMP_ID, "out", REACTOR_ID, NeoReactorSinkDevice.PORT_IN));
            this.flowsheet = FlowsheetApi.compile(List.of(tank, pump, sink), edges);
        }

        solver.setParameter(TANK_ID, TankDevice.PARAMETER_OUTLET_FLOW, 0.0);
        solver.setParameter(PUMP_ID, PumpDevice.PARAMETER_RUNNING, 0.0);
        SolveReport warmUp = solver.solve(flowsheet, ChemConstants.TICK_SECONDS);
        if (!warmUp.converged())
            throw new IllegalStateException("flowsheet warm-up failed: " + warmUp);
        this.lastReport = warmUp;
        this.lastStreamTemperatureK = 298.15;
        this.lastStreamPressurePa = 101_325.0;
    }

    /**
     * Runs one flow step with the tank's actual holdup.
     *
     * <p>The solver-owned tank inventory is synchronised from {@code tankHoldup}
     * before the solve and copied back only when the solve converges. A failed
     * solve (for example a heater temperature outside the data range or an
     * unsupported species) therefore never loses tank contents or partially
     * feeds the reactor.</p>
     */
    public SolveReport step(Inventory tankHoldup, double dtSeconds, boolean pumpOn, double heaterDutyW)
    {
        if (tankHoldup == null) throw new IllegalArgumentException("tank holdup is required");
        if (!(dtSeconds > 0.0) || !Double.isFinite(dtSeconds))
            throw new IllegalArgumentException("dtSeconds must be finite and > 0, got " + dtSeconds);
        Inventory solverTank = solver.inventory(flowsheet, TANK_ID)
                .orElseThrow(() -> new IllegalStateException("flowsheet tank inventory is missing"));
        copyInventory(tankHoldup, solverTank);
        boolean running = pumpOn && solverTank.totalAmount() > 0.0;

        solver.clearParameters();
        solver.setParameter(TANK_ID, TankDevice.PARAMETER_OUTLET_FLOW,
                running ? FEED_MOL_PER_SECOND : 0.0);
        solver.setParameter(PUMP_ID, PumpDevice.PARAMETER_RUNNING, running ? 1.0 : 0.0);
        if (heater != null) solver.setParameter(HEATER_ID, HeaterDevice.PARAMETER_DUTY, heaterDutyW);

        sink.resetStep();
        SolveReport report = solver.solve(flowsheet, dtSeconds);
        this.lastReport = report;
        if (report.converged())
        {
            copyInventory(solverTank, tankHoldup);
            this.lastMovedMoles = sink.lastMoles();
            this.lastStreamTemperatureK = sink.lastTemperatureK();
            this.lastStreamPressurePa = sink.lastPressurePa();
            this.lastStreamTotalFlow = sink.lastTotalFlow();
            this.lastDutyW = heater == null ? 0.0 : heaterDutyW;
        }
        else
        {
            this.lastMovedMoles = 0.0;
            this.lastStreamTemperatureK = tankHoldup.temperatureK();
            this.lastStreamPressurePa = tankHoldup.pressurePa();
            this.lastStreamTotalFlow = 0.0;
            this.lastDutyW = 0.0;
        }
        return report;
    }

    public Flowsheet flowsheet()
    {
        return flowsheet;
    }

    public SolveReport lastReport()
    {
        return lastReport;
    }

    public double lastMovedMoles()
    {
        return lastMovedMoles;
    }

    public double lastStreamTemperatureK()
    {
        return lastStreamTemperatureK;
    }

    public double lastStreamPressurePa()
    {
        return lastStreamPressurePa;
    }

    public double lastStreamTotalFlow()
    {
        return lastStreamTotalFlow;
    }

    public double lastDutyW()
    {
        return lastDutyW;
    }

    public boolean heaterEnabled()
    {
        return heater != null;
    }

    public ThermoApi.EnthalpyService enthalpyService()
    {
        return enthalpyService;
    }

    private static void copyInventory(Inventory source, Inventory target)
    {
        target.clear();
        for (SpeciesId species : source.components())
        {
            double amount = source.amount(species);
            if (amount > 0.0) target.setAmount(species, amount);
        }
        target.setTemperatureK(source.temperatureK());
        target.setPressurePa(source.pressurePa());
        target.setPhase(source.phase() == null ? Phase.LIQUID : source.phase());
    }
}
