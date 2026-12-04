package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Holdup tank with a finite molar capacity.
 *
 * <p>The device owns the context {@link Inventory}: inlet material is accumulated
 * over {@code dt}, the requested outlet flow is drawn from the current holdup and
 * split according to the current composition. The balance is computed into a
 * candidate vector first and committed only if every constraint passes, so a
 * failed step never leaves a half-updated inventory.</p>
 *
 * <p>Rules:</p>
 * <ul>
 *   <li>capacity is in mol ({@code capacity_mol}, default from the constructor);
 *       a step that would exceed it fails with
 *       {@link UnitOpDiagnostics#TANK_OVERFLOW} and leaves the holdup unchanged;</li>
 *   <li>{@code outlet_flow_mol_per_s} requests a draw; the draw is limited to
 *       what the current holdup can supply in one step. With
 *       {@code strict_outlet = 1} a request above that limit fails with
 *       {@link UnitOpDiagnostics#TANK_INSUFFICIENT_HOLDUP} instead of being
 *       limited;</li>
 *   <li>mixing is mole-weighted (tier-1 approximation, no enthalpy model is
 *       applied to the tank): a positive holdup mixes with the incoming moles,
 *       an empty tank adopts the inlet temperature and phase;</li>
 *   <li>pressure is {@code pressure_pa} when given, otherwise the inlet pressure
 *       when the tank starts empty, otherwise the previous holdup pressure;</li>
 *   <li>no inlet stream means a batch/emptying tank (zero inflow).</li>
 * </ul>
 */
public final class TankDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_CAPACITY = "capacity_mol";
    public static final String PARAMETER_OUTLET_FLOW = "outlet_flow_mol_per_s";
    public static final String PARAMETER_STRICT_OUTLET = "strict_outlet";
    public static final String PARAMETER_PRESSURE = "pressure_pa";
    public static final String PARAMETER_TEMPERATURE = "temperature_k";

    private final double defaultCapacityMol;
    private final double defaultOutletFlowMolPerS;

    public TankDevice(String id, double capacityMol)
    {
        this(id, capacityMol, 0.0);
    }

    public TankDevice(String id, double capacityMol, double defaultOutletFlowMolPerS)
    {
        super(id, List.<PortSpec>of(inlet("in"), outlet("out", com.chemical.core.flowsheet.FlowsheetApi
                .PortType.LIQUID)));
        if (!Double.isFinite(capacityMol) || !(capacityMol > 0.0))
            throw new IllegalArgumentException("tank capacity must be finite and > 0 mol, got " + capacityMol);
        if (!Double.isFinite(defaultOutletFlowMolPerS) || defaultOutletFlowMolPerS < 0.0)
            throw new IllegalArgumentException("tank default outlet flow must be finite and >= 0, got "
                    + defaultOutletFlowMolPerS);
        this.defaultCapacityMol = capacityMol;
        this.defaultOutletFlowMolPerS = defaultOutletFlowMolPerS;
    }

    public double capacityMol()
    {
        return defaultCapacityMol;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        Inventory inventory = context.inventory();
        verifyInventory(inventory, "tank holdup");
        if (inventory.phase() == null)
            throw failure(UnitOpDiagnostics.NON_FINITE_INPUT, "tank holdup has no phase");
        MutableMaterialStream out = output(context, "out");
        MaterialStream in = input(context, "in");
        if (in != null) verifyStream(in, "tank inlet");

        double dt = context.dtSeconds();
        double capacity = positiveParameter(context, PARAMETER_CAPACITY, defaultCapacityMol);
        double requestedOutlet = nonNegativeParameter(context, PARAMETER_OUTLET_FLOW, defaultOutletFlowMolPerS);
        boolean strictOutlet = flag(context, PARAMETER_STRICT_OUTLET, false);

        double holdup = inventory.totalAmount();
        double maximumDraw = holdup / dt;
        if (strictOutlet && requestedOutlet > maximumDraw)
        {
            throw failure(UnitOpDiagnostics.TANK_INSUFFICIENT_HOLDUP,
                    "tank '" + id() + "' requested outlet " + requestedOutlet + " mol/s but the holdup "
                            + holdup + " mol can supply at most " + maximumDraw + " mol/s for dt " + dt + " s");
        }
        double outletFlow = Math.min(requestedOutlet, maximumDraw);

        double inletFlow = in == null ? 0.0 : in.totalMolarFlow();
        double projectedHoldup = holdup + (inletFlow - outletFlow) * dt;
        if (projectedHoldup > capacity + capacityTolerance(capacity))
        {
            throw failure(UnitOpDiagnostics.TANK_OVERFLOW,
                    "tank '" + id() + "' would hold " + projectedHoldup + " mol after this step, above its "
                            + "capacity of " + capacity + " mol");
        }

        // Current composition (old holdup) determines the draw composition.
        LinkedHashMap<SpeciesId, Double> candidate = new LinkedHashMap<>();
        List<SpeciesId> currentSpecies = new ArrayList<>();
        for (SpeciesId species : inventory.components())
        {
            if (inventory.amount(species) == 0.0) continue;
            currentSpecies.add(species);
            candidate.put(species, inventory.amount(species));
        }
        if (in != null)
        {
            for (SpeciesId species : in.components())
            {
                double flow = in.molarFlow(species);
                if (flow == 0.0) continue;
                candidate.merge(species, flow * dt, Double::sum);
            }
        }
        LinkedHashMap<SpeciesId, Double> outletFlows = new LinkedHashMap<>();
        if (holdup > 0.0 && outletFlow > 0.0)
        {
            for (SpeciesId species : currentSpecies)
            {
                double draw = outletFlow * (inventory.amount(species) / holdup);
                outletFlows.put(species, draw);
                if (draw != 0.0) candidate.merge(species, -draw * dt, Double::sum);
            }
        }
        double tolerance = 1.0e-12 * Math.max(1.0, capacity);
        for (Map.Entry<SpeciesId, Double> entry : candidate.entrySet())
        {
            if (entry.getValue() < -tolerance)
                throw failure(UnitOpDiagnostics.NON_FINITE_INPUT,
                        "tank balance produced a negative holdup for " + entry.getKey() + ": " + entry.getValue());
            if (entry.getValue() < 0.0) entry.setValue(0.0);
        }

        // Temperature: mole-weighted mixing with the current holdup.
        double previousTemperature = inventory.temperatureK();
        double temperatureK;
        if (holdup > 0.0 && inletFlow > 0.0)
        {
            double inletTemperature = in.temperatureK();
            double mixedMoles = holdup + inletFlow * dt;
            temperatureK = (holdup * previousTemperature + inletFlow * dt * inletTemperature) / mixedMoles;
        }
        else if (holdup > 0.0)
        {
            temperatureK = previousTemperature;
        }
        else if (in != null)
        {
            temperatureK = in.temperatureK();
        }
        else
        {
            temperatureK = parameter(context, PARAMETER_TEMPERATURE, previousTemperature);
        }
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "tank outlet temperature must be finite and > 0 K, got " + temperatureK);

        double pressurePa;
        Double pressureParameter = context.parameters().get(PARAMETER_PRESSURE);
        if (pressureParameter != null)
        {
            pressurePa = parameter(context, PARAMETER_PRESSURE, inventory.pressurePa());
            if (!Double.isFinite(pressurePa) || pressurePa < 0.0)
                throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                        "tank pressure must be finite and >= 0 Pa, got " + pressurePa);
        }
        else if (holdup <= 0.0 && in != null)
        {
            pressurePa = in.pressurePa();
        }
        else
        {
            pressurePa = inventory.pressurePa();
        }

        Phase phase = inventory.phase();
        if (holdup <= 0.0 && in != null) phase = in.phase();

        // Commit the candidate balance.
        inventory.clear();
        for (Map.Entry<SpeciesId, Double> entry : candidate.entrySet())
            inventory.setAmount(entry.getKey(), Math.max(0.0, entry.getValue()));
        inventory.setTemperatureK(temperatureK);
        inventory.setPressurePa(pressurePa);
        inventory.setPhase(phase);

        if (out != null) writeStream(out, outletFlows, temperatureK, pressurePa, phase);
    }

    private static double capacityTolerance(double capacity)
    {
        return 1.0e-12 * Math.max(1.0, capacity);
    }
}
