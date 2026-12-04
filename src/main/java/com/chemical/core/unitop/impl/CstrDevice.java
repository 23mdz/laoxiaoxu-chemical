package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.ThermoException;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Ideal continuous stirred-tank reactor (CSTR), liquid phase, constant molar
 * holdup with overflow.
 *
 * <p>Model:</p>
 * <ul>
 *   <li>the reactor holds the context {@link Inventory}; the caller pre-charges
 *       it before the first step ({@link UnitOpDiagnostics#CSTR_NO_HOLDUP});</li>
 *   <li>mole balance per species: {@code dN_i/dt = F_in,i - F_out*x_i + R_i};</li>
 *   <li>constant volume / overflow: {@code F_out,total = F_in,total + sum(R_i)},
 *       so the total molar holdup stays constant for equal-mole reactions
 *       ({@code overflow = 0} gives a closed batch reactor with
 *       {@code F_out = 0});</li>
 *   <li>the outlet composition equals the (well-mixed) holdup composition;</li>
 *   <li>energy: {@code Cv*dT/dt = sum_in F_in,i*(h_i(T_in)-h_i(T)) - sum R_i*h_i(T) + Q}
 *       with Cv from the injected {@link ThermoApi.EnergyBalanceModel} and
 *       species enthalpies from the injected {@link ThermoApi.EnthalpyService}.
 *       Reaction heat is therefore the formation-enthalpy change; it is never
 *       added twice;</li>
 *   <li>reaction rates come from the injected {@link CstrReactionModel} callback
 *       (mol/s), so no reaction logic is duplicated here.</li>
 * </ul>
 *
 * <p>Numerics: the solve step is divided into substeps sized from the fastest
 * relative rate change (max 10% per substep) and integrated with RK2 (midpoint).
 * A substep that would drive a holdup amount negative is halved and retried;
 * if the budget is exhausted the step fails with an explicit diagnostic. The
 * expected analytic behaviour (first-order A-&gt;B) is covered by the unit-op
 * tests.</p>
 *
 * <p>Parameters: {@code heat_duty_w} (Q, positive into the reactor),
 * {@code overflow} (0/1, default 1) and an optional {@code pressure_pa}.</p>
 */
public final class CstrDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_HEAT_DUTY = "heat_duty_w";
    public static final String PARAMETER_OVERFLOW = "overflow";
    public static final String PARAMETER_PRESSURE = "pressure_pa";

    /** Maximum number of integration substeps one solve step may use. */
    public static final int DEFAULT_MAX_SUBSTEPS = 2000;
    /** Target maximum relative amount change per substep. */
    public static final double DEFAULT_MAX_RELATIVE_CHANGE = 0.1;
    /** Substep halvings allowed before a negative-holdup failure is raised. */
    private static final int MAX_SUBSTEP_HALVINGS = 40;

    private final ThermoApi.EnthalpyService enthalpyService;
    private final ThermoApi.EnergyBalanceModel energyBalance;
    private final CstrReactionModel reactionModel;

    public CstrDevice(String id,
                      ThermoApi.EnthalpyService enthalpyService,
                      ThermoApi.EnergyBalanceModel energyBalance,
                      CstrReactionModel reactionModel)
    {
        super(id, List.<PortSpec>of(inlet("in"), outlet("out",
                com.chemical.core.flowsheet.FlowsheetApi.PortType.LIQUID)));
        this.enthalpyService = Objects.requireNonNull(enthalpyService, "enthalpy service");
        this.energyBalance = Objects.requireNonNull(energyBalance, "energy balance");
        this.reactionModel = Objects.requireNonNull(reactionModel, "reaction model");
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        Inventory inventory = context.inventory();
        verifyInventory(inventory, "CSTR holdup");
        Phase phase = inventory.phase();
        if (phase == null)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT, "CSTR holdup has no phase");
        if (phase == Phase.GAS || phase == Phase.SOLID)
        {
            throw failure(UnitOpDiagnostics.CSTR_UNSUPPORTED_PHASE,
                    "CSTR '" + id() + "' is a liquid-phase unit at tier 1; holdup phase is " + phase);
        }
        if (!(inventory.totalAmount() > 0.0))
        {
            throw failure(UnitOpDiagnostics.CSTR_NO_HOLDUP,
                    "CSTR '" + id() + "' has an empty holdup; pre-charge the inventory before solving");
        }

        MaterialStream in = input(context, "in");
        if (in != null) verifyStream(in, "CSTR feed");
        Map<SpeciesId, Double> feed = in == null ? Map.of() : flowsOf(in);
        double feedTotal = 0.0;
        for (double flow : feed.values()) feedTotal += flow;
        double feedTemperature = in == null ? inventory.temperatureK() : in.temperatureK();
        Phase feedPhase = in == null ? phase : in.phase();
        double feedPressure = in == null ? inventory.pressurePa() : in.pressurePa();

        double dt = context.dtSeconds();
        double duty = parameter(context, PARAMETER_HEAT_DUTY, 0.0);
        boolean overflow = flag(context, PARAMETER_OVERFLOW, true);
        double pressure = parameter(context, PARAMETER_PRESSURE, inventory.pressurePa());
        if (!Double.isFinite(pressure) || pressure < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "CSTR pressure must be finite and >= 0 Pa, got " + pressure);

        ArrayInventory work = new ArrayInventory(inventory);
        work.setPressurePa(pressure);
        work.setPhase(phase);
        work.setTemperatureK(inventory.temperatureK());

        new Integrator(feed, feedTotal, feedTemperature, feedPhase, feedPressure,
                duty, overflow, phase, pressure).integrate(work, dt);

        // Final outlet: well-mixed holdup composition, overflow at constant holdup.
        Map<SpeciesId, Double> finalRates = reactionRates(work, dt);
        double rateTotal = 0.0;
        for (double rate : finalRates.values()) rateTotal += rate;
        double holdup = work.totalAmount();
        if (!(holdup > 0.0))
            throw failure(UnitOpDiagnostics.CSTR_NO_HOLDUP,
                    "CSTR '" + id() + "' holdup collapsed to zero during the step");
        double outletTotal = overflow ? Math.max(0.0, feedTotal + rateTotal) : 0.0;
        LinkedHashMap<SpeciesId, Double> outletFlows = new LinkedHashMap<>();
        if (outletTotal > 0.0)
        {
            for (SpeciesId species : work.components())
            {
                double amount = work.amount(species);
                if (amount == 0.0) continue;
                double flow = outletTotal * amount / holdup;
                if (flow > 0.0) outletFlows.put(species, flow);
            }
        }

        inventory.clear();
        for (SpeciesId species : work.components())
            inventory.setAmount(species, work.amount(species));
        inventory.setTemperatureK(work.temperatureK());
        inventory.setPressurePa(pressure);
        inventory.setPhase(phase);

        MutableMaterialStream out = output(context, "out");
        if (out != null) writeStream(out, outletFlows, work.temperatureK(), pressure, phase);
    }

    // ------------------------------------------------------------------
    // integration
    // ------------------------------------------------------------------

    private record Derivative(Map<SpeciesId, Double> dAmounts, double temperatureRate)
    {
    }

    /** Raised inside a trial substep; the caller halves the step and retries. */
    private static final class NegativeHoldupException extends RuntimeException
    {
        private static final long serialVersionUID = 1L;

        NegativeHoldupException(String message)
        {
            super(message);
        }
    }

    private final class Integrator
    {
        private final Map<SpeciesId, Double> feed;
        private final double feedTotal;
        private final double feedTemperature;
        private final Phase feedPhase;
        private final double feedPressure;
        private final double duty;
        private final boolean overflow;
        private final Phase holdupPhase;
        private final double pressure;

        private final ArrayInventory scratch = new ArrayInventory();
        private final ArrayInventory next = new ArrayInventory();

        Integrator(Map<SpeciesId, Double> feed, double feedTotal, double feedTemperature, Phase feedPhase,
                   double feedPressure, double duty, boolean overflow, Phase holdupPhase, double pressure)
        {
            this.feed = feed;
            this.feedTotal = feedTotal;
            this.feedTemperature = feedTemperature;
            this.feedPhase = feedPhase;
            this.feedPressure = feedPressure;
            this.duty = duty;
            this.overflow = overflow;
            this.holdupPhase = holdupPhase;
            this.pressure = pressure;
        }

        void integrate(ArrayInventory work, double dt)
        {
            int requestedSubsteps = substepCount(work, dt);
            double baseStep = dt / requestedSubsteps;
            double remaining = dt;
            double minimumAcceptedStep = dt * 1.0e-9;
            int executed = 0;
            int maximumExecuted = Math.max(DEFAULT_MAX_SUBSTEPS, requestedSubsteps) * 4;

            while (remaining > dt * 1.0e-12)
            {
                double step = Math.min(baseStep, remaining);
                int halvings = 0;
                while (true)
                {
                    try
                    {
                        midpointStep(work, step);
                        break;
                    }
                    catch (NegativeHoldupException exception)
                    {
                        step *= 0.5;
                        halvings++;
                        if (halvings > MAX_SUBSTEP_HALVINGS || step < minimumAcceptedStep)
                        {
                            throw new UnitOpException(UnitOpDiagnostics.CSTR_NEGATIVE_HOLDUP,
                                    "CSTR substep could not keep the holdup non-negative: "
                                            + exception.getMessage());
                        }
                    }
                }
                commit(work);
                remaining -= step;
                executed++;
                if (executed > maximumExecuted)
                {
                    throw new UnitOpException(UnitOpDiagnostics.CSTR_STEP_TOO_LARGE,
                            "CSTR integration needed more than " + maximumExecuted
                                    + " substeps for dt = " + dt + " s");
                }
            }
        }

        private int substepCount(ArrayInventory work, double dt)
        {
            Map<SpeciesId, Double> rates = reactionRates(work, dt);
            double rateTotal = 0.0;
            for (double rate : rates.values()) rateTotal += rate;
            double limit = dt;
            double total = work.totalAmount();
            double outletTotal = overflow ? Math.max(0.0, feedTotal + rateTotal) : 0.0;
            for (Map.Entry<SpeciesId, Double> entry : rates.entrySet())
            {
                double rate = entry.getValue();
                if (!(rate < 0.0)) continue;
                double amount = work.amount(entry.getKey());
                if (!(amount > 0.0)) continue;
                limit = Math.min(limit, DEFAULT_MAX_RELATIVE_CHANGE * amount / -rate);
            }
            if (outletTotal > 0.0 && total > 0.0)
                limit = Math.min(limit, DEFAULT_MAX_RELATIVE_CHANGE * total / outletTotal);
            double minimumStep = dt / DEFAULT_MAX_SUBSTEPS;
            double step = Math.max(minimumStep, limit);
            int requested = (int) Math.ceil(dt / step);
            if (requested > DEFAULT_MAX_SUBSTEPS)
            {
                throw new UnitOpException(UnitOpDiagnostics.CSTR_STEP_TOO_LARGE,
                        "CSTR step dt = " + dt + " s needs " + requested + " substeps (limit "
                                + DEFAULT_MAX_SUBSTEPS + "); reduce dt or the reaction rate");
            }
            return Math.max(1, requested);
        }

        /** Computes 0.5/half/midpoint RK2 into {@link #next}; does not mutate {@code work}. */
        private void midpointStep(ArrayInventory work, double step)
        {
            Derivative first = derivative(work, step);
            applyIncrement(scratch, work, first, 0.5 * step, true);
            Derivative second = derivative(scratch, step);
            applyIncrement(next, work, second, step, false);
        }

        private void commit(ArrayInventory work)
        {
            work.clear();
            for (SpeciesId species : next.components())
                work.setAmount(species, next.amount(species));
            work.setTemperatureK(next.temperatureK());
            work.setPressurePa(next.pressurePa());
            work.setPhase(next.phase());
        }

        private void applyIncrement(ArrayInventory target, Inventory base, Derivative derivative,
                                    double step, boolean clampNegatives)
        {
            target.clear();
            target.setPressurePa(base.pressurePa());
            target.setPhase(base.phase());
            Set<SpeciesId> species = new LinkedHashSet<>();
            for (SpeciesId id : base.components()) species.add(id);
            species.addAll(derivative.dAmounts().keySet());
            double scale = Math.max(1.0, base.totalAmount());
            double negativeTolerance = 1.0e-12 * scale;
            for (SpeciesId id : species)
            {
                double value = base.amount(id) + step * derivative.dAmounts().getOrDefault(id, 0.0);
                if (!Double.isFinite(value))
                {
                    throw new UnitOpException(UnitOpDiagnostics.CSTR_NON_FINITE_HOLDUP,
                            "CSTR holdup of " + id + " became non-finite during the step");
                }
                if (value < -negativeTolerance)
                {
                    if (!clampNegatives)
                    {
                        throw new NegativeHoldupException("holdup of " + id + " would be " + value + " mol");
                    }
                    value = 0.0;
                }
                target.setAmount(id, Math.max(0.0, value));
            }
            double temperature = base.temperatureK() + step * derivative.temperatureRate();
            if (!Double.isFinite(temperature) || temperature <= 0.0)
            {
                throw new UnitOpException(UnitOpDiagnostics.CSTR_INVALID_TEMPERATURE,
                        "CSTR temperature became " + temperature + " K during the step");
            }
            target.setTemperatureK(temperature);
        }

        private Derivative derivative(Inventory state, double step)
        {
            double temperature = state.temperatureK();
            double total = state.totalAmount();
            if (!(total > 0.0))
            {
                throw new UnitOpException(UnitOpDiagnostics.CSTR_NO_HOLDUP,
                        "CSTR holdup became empty during integration");
            }
            Map<SpeciesId, Double> rates = reactionRates(state, step);
            double rateTotal = 0.0;
            double reactionEnthalpyW = 0.0;
            for (Map.Entry<SpeciesId, Double> entry : rates.entrySet())
            {
                double rate = entry.getValue();
                rateTotal += rate;
                reactionEnthalpyW += rate * molarEnthalpy(entry.getKey(), holdupPhase, temperature, pressure);
            }
            double outletTotal = overflow ? Math.max(0.0, feedTotal + rateTotal) : 0.0;

            LinkedHashMap<SpeciesId, Double> dAmounts = new LinkedHashMap<>();
            for (Map.Entry<SpeciesId, Double> entry : feed.entrySet())
                dAmounts.merge(entry.getKey(), entry.getValue(), Double::sum);
            for (SpeciesId id : state.components())
            {
                double amount = state.amount(id);
                if (amount == 0.0) continue;
                double flow = -outletTotal * amount / total;
                if (flow != 0.0) dAmounts.merge(id, flow, Double::sum);
            }
            for (Map.Entry<SpeciesId, Double> entry : rates.entrySet())
                dAmounts.merge(entry.getKey(), entry.getValue(), Double::sum);

            double feedSensibleW = 0.0;
            for (Map.Entry<SpeciesId, Double> entry : feed.entrySet())
            {
                double flow = entry.getValue();
                double inletEnthalpy = molarEnthalpy(entry.getKey(), feedPhase, feedTemperature, feedPressure);
                double holdupEnthalpy = molarEnthalpy(entry.getKey(), holdupPhase, temperature, pressure);
                feedSensibleW += flow * (inletEnthalpy - holdupEnthalpy);
            }

            double heatCapacity;
            try
            {
                heatCapacity = energyBalance.heatCapacityJPerK(state);
            }
            catch (ThermoException exception)
            {
                throw new UnitOpException(UnitOpDiagnostics.THERMO_UNAVAILABLE,
                        "CSTR heat capacity is unavailable: " + exception.getMessage(), exception);
            }
            if (!Double.isFinite(heatCapacity) || !(heatCapacity > 0.0))
            {
                throw new UnitOpException(UnitOpDiagnostics.CSTR_INVALID_HEAT_CAPACITY,
                        "CSTR holdup heat capacity must be finite and > 0 J/K, got " + heatCapacity);
            }
            double temperatureRate = (feedSensibleW - reactionEnthalpyW + duty) / heatCapacity;
            if (!Double.isFinite(temperatureRate))
            {
                throw new UnitOpException(UnitOpDiagnostics.CSTR_INVALID_TEMPERATURE,
                        "CSTR temperature rate is not finite");
            }
            return new Derivative(dAmounts, temperatureRate);
        }
    }

    // ------------------------------------------------------------------
    // shared lookups
    // ------------------------------------------------------------------

    private Map<SpeciesId, Double> reactionRates(Inventory state, double dtSeconds)
    {
        Map<SpeciesId, Double> raw;
        try
        {
            raw = reactionModel.react(state.temperatureK(), state, dtSeconds);
        }
        catch (UnitOpException exception)
        {
            throw exception;
        }
        catch (RuntimeException exception)
        {
            throw new UnitOpException(UnitOpDiagnostics.CSTR_REACTION_FAILURE,
                    "CSTR reaction model failed: " + exception, exception);
        }
        if (raw == null)
        {
            throw new UnitOpException(UnitOpDiagnostics.CSTR_REACTION_FAILURE,
                    "CSTR reaction model returned a null rate map");
        }
        LinkedHashMap<SpeciesId, Double> checked = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : raw.entrySet())
        {
            SpeciesId species = entry.getKey();
            Double rate = entry.getValue();
            if (species == null || rate == null || !Double.isFinite(rate))
            {
                throw new UnitOpException(UnitOpDiagnostics.CSTR_REACTION_FAILURE,
                        "CSTR reaction model returned an invalid rate for " + species + ": " + rate);
            }
            if (rate != 0.0) checked.put(species, rate);
        }
        return checked;
    }

    private double molarEnthalpy(SpeciesId species, Phase phase, double temperatureK, double pressurePa)
    {
        try
        {
            return enthalpyService.molarEnthalpyJPerMol(species, phase, temperatureK, pressurePa);
        }
        catch (ThermoException exception)
        {
            throw new UnitOpException(UnitOpDiagnostics.THERMO_UNAVAILABLE,
                    "CSTR enthalpy of " + species + " is unavailable at " + temperatureK + " K: "
                            + exception.getMessage(), exception);
        }
    }
}
