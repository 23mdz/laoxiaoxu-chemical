package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.SinglePhaseFlashException;
import com.chemical.core.thermo.impl.ThermoException;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Isothermal flash drum with a vapour and a liquid outlet.
 *
 * <p>The drum uses the injected {@link ThermoApi.VleModel} at the feed
 * composition, temperature (or {@code temperature_k}) and pressure (or
 * {@code pressure_pa}). The frozen VLE contract returns the equilibrium
 * compositions but no vapour fraction, so the fraction is recovered from the
 * overall material balance</p>
 *
 * <pre>z_i = (1 - beta) * x_i + beta * y_i</pre>
 *
 * <p>by a composition-weighted least-squares fit, and the balance is then
 * verified for every component. The outlets are
 * {@code V = beta*F, L = (1-beta)*F} with compositions y and x, so material and
 * element conservation follow from the closed balance.</p>
 *
 * <p>Failures are explicit diagnostics, never a fabricated split:</p>
 * <ul>
 *   <li>a single-phase feed (subcooled liquid / superheated vapour) is routed
 *       entirely to its physical outlet (liquid / vapour) and reported as
 *       {@link UnitOpDiagnostics#FLASH_SINGLE_PHASE}; it is not a failure, so a
 *       plant stays converged and the material is conserved;</li>
 *   <li>missing/out-of-range property data or a non-converged VLE solve raises
 *       {@link UnitOpDiagnostics#FLASH_NOT_AVAILABLE};</li>
 *   <li>a model split outside {@code 0 < beta < 1} raises
 *       {@link UnitOpDiagnostics#FLASH_INVALID_SPLIT};</li>
 *   <li>an inconsistent x/y pair raises
 *       {@link UnitOpDiagnostics#FLASH_MATERIAL_BALANCE_FAILED}.</li>
 * </ul>
 *
 * <p>Ports: {@code feed} (in), {@code vapour} (out, gas), {@code liquid} (out).</p>
 */
public final class FlashDrumDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_TEMPERATURE = "temperature_k";
    public static final String PARAMETER_PRESSURE = "pressure_pa";

    private static final double COMPOSITION_TOLERANCE = 1.0e-6;
    private static final double SPLIT_TOLERANCE = 1.0e-12;

    private final ThermoApi.VleModel vleModel;
    /** Single-phase state of the last evaluation, or null after a two-phase flash. */
    private SinglePhaseFlashException.State lastSinglePhaseState;

    public FlashDrumDevice(String id, ThermoApi.VleModel vleModel)
    {
        super(id, List.<PortSpec>of(
                inlet("feed"),
                outlet("vapour", com.chemical.core.flowsheet.FlowsheetApi.PortType.GAS),
                outlet("liquid", com.chemical.core.flowsheet.FlowsheetApi.PortType.LIQUID)));
        this.vleModel = java.util.Objects.requireNonNull(vleModel, "VLE model");
    }

    public ThermoApi.VleModel vleModel()
    {
        return vleModel;
    }

    /**
     * Single-phase state of the last evaluation ({@link SinglePhaseFlashException.State}),
     * or {@code null} when the last flash produced a genuine two-phase split.
     */
    public SinglePhaseFlashException.State lastSinglePhaseState()
    {
        return lastSinglePhaseState;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        lastSinglePhaseState = null;
        MaterialStream feed = requireInput(context, "feed");
        verifyStream(feed, "flash drum feed");
        double feedFlow = feed.totalMolarFlow();
        if (!(feedFlow > 0.0))
        {
            throw failure(UnitOpDiagnostics.FLASH_NO_FEED,
                    "flash drum '" + id() + "' feed has zero molar flow");
        }

        double temperatureK = parameter(context, PARAMETER_TEMPERATURE, feed.temperatureK());
        double pressurePa = parameter(context, PARAMETER_PRESSURE, feed.pressurePa());
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "flash temperature must be finite and > 0 K, got " + temperatureK);
        if (!Double.isFinite(pressurePa) || pressurePa <= 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "flash pressure must be finite and > 0 Pa, got " + pressurePa);

        LinkedHashMap<SpeciesId, Double> feedFractions = new LinkedHashMap<>();
        for (SpeciesId species : feed.components())
        {
            double flow = feed.molarFlow(species);
            if (flow == 0.0) continue;
            feedFractions.put(species, flow / feedFlow);
        }

        ThermoApi.VleResult result;
        try
        {
            result = vleModel.flash(feedFractions, temperatureK, pressurePa);
        }
        catch (SinglePhaseFlashException exception)
        {
            // A single-phase feed has no vapour/liquid split; route the whole
            // material to its physical outlet instead of failing the plant.
            lastSinglePhaseState = exception.state();
            routeSinglePhase(context, feed, exception.state(), temperatureK, pressurePa);
            return;
        }
        catch (ThermoException exception)
        {
            throw failure(UnitOpDiagnostics.FLASH_NOT_AVAILABLE,
                    "VLE model could not evaluate the flash state: " + exception.getMessage());
        }

        Map<SpeciesId, Double> liquid = result.liquidMoleFractions();
        Map<SpeciesId, Double> vapour = result.vapourMoleFractions();
        double beta = recoverVapourFraction(feedFractions, liquid, vapour);
        verifyMaterialBalance(feedFractions, liquid, vapour, beta);

        double vapourFlow = beta * feedFlow;
        double liquidFlow = (1.0 - beta) * feedFlow;
        LinkedHashMap<SpeciesId, Double> vapourFlows = new LinkedHashMap<>();
        LinkedHashMap<SpeciesId, Double> liquidFlows = new LinkedHashMap<>();
        Set<SpeciesId> components = new LinkedHashSet<>(feedFractions.keySet());
        components.addAll(liquid.keySet());
        components.addAll(vapour.keySet());
        for (SpeciesId species : components)
        {
            double x = liquid.getOrDefault(species, 0.0);
            double y = vapour.getOrDefault(species, 0.0);
            if (vapourFlow * y > 0.0) vapourFlows.put(species, vapourFlow * y);
            if (liquidFlow * x > 0.0) liquidFlows.put(species, liquidFlow * x);
        }

        MutableMaterialStream vapourOut = output(context, "vapour");
        MutableMaterialStream liquidOut = output(context, "liquid");
        if (vapourOut != null)
            writeStream(vapourOut, vapourFlows, result.temperatureK(), result.pressurePa(), Phase.GAS);
        if (liquidOut != null)
            writeStream(liquidOut, liquidFlows, result.temperatureK(), result.pressurePa(), Phase.LIQUID);
    }

    private double recoverVapourFraction(Map<SpeciesId, Double> feed,
                                         Map<SpeciesId, Double> liquid,
                                         Map<SpeciesId, Double> vapour)
    {
        Set<SpeciesId> components = new LinkedHashSet<>(feed.keySet());
        components.addAll(liquid.keySet());
        components.addAll(vapour.keySet());
        double numerator = 0.0;
        double denominator = 0.0;
        for (SpeciesId species : components)
        {
            double z = feed.getOrDefault(species, 0.0);
            double x = liquid.getOrDefault(species, 0.0);
            double y = vapour.getOrDefault(species, 0.0);
            double difference = y - x;
            double weight = z > 0.0 ? z : 1.0;
            numerator += weight * (z - x) * difference;
            denominator += weight * difference * difference;
        }
        if (!(denominator > SPLIT_TOLERANCE))
        {
            throw new UnitOpException(UnitOpDiagnostics.FLASH_INVALID_SPLIT,
                    "VLE model returned identical vapour and liquid compositions; no two-phase split exists");
        }
        double beta = numerator / denominator;
        if (!Double.isFinite(beta) || !(beta > SPLIT_TOLERANCE) || !(beta < 1.0 - SPLIT_TOLERANCE))
        {
            throw new UnitOpException(UnitOpDiagnostics.FLASH_INVALID_SPLIT,
                    String.format(Locale.ROOT, "recovered vapour fraction %.12f is outside the open interval "
                            + "(0, 1); the VLE split is inconsistent with the feed", beta));
        }
        return beta;
    }

    /**
     * Routes an all-vapour or all-liquid feed to the matching outlet without
     * inventing a split. The vapour/liquid compositions are the feed itself, so
     * the material flow (and therefore its mass) is conserved exactly.
     */
    private void routeSinglePhase(DeviceContext context,
                                  MaterialStream feed,
                                  SinglePhaseFlashException.State state,
                                  double temperatureK,
                                  double pressurePa)
    {
        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
        for (SpeciesId species : feed.components())
        {
            double flow = feed.molarFlow(species);
            if (flow > 0.0 && Double.isFinite(flow)) flows.put(species, flow);
        }
        MutableMaterialStream vapourOut = output(context, "vapour");
        MutableMaterialStream liquidOut = output(context, "liquid");
        boolean vapour = state == SinglePhaseFlashException.State.SUPERHEATED_VAPOUR;
        if (vapourOut != null)
            writeStream(vapourOut, vapour ? flows : Map.of(), temperatureK, pressurePa, Phase.GAS);
        if (liquidOut != null)
            writeStream(liquidOut, vapour ? Map.of() : flows, temperatureK, pressurePa, Phase.LIQUID);
    }

    private void verifyMaterialBalance(Map<SpeciesId, Double> feed,
                                       Map<SpeciesId, Double> liquid,
                                       Map<SpeciesId, Double> vapour,
                                       double beta)
    {
        Set<SpeciesId> components = new LinkedHashSet<>(feed.keySet());
        components.addAll(liquid.keySet());
        components.addAll(vapour.keySet());
        double worst = 0.0;
        SpeciesId worstSpecies = null;
        for (SpeciesId species : components)
        {
            double z = feed.getOrDefault(species, 0.0);
            double x = liquid.getOrDefault(species, 0.0);
            double y = vapour.getOrDefault(species, 0.0);
            double residual = z - ((1.0 - beta) * x + beta * y);
            if (Math.abs(residual) > worst)
            {
                worst = Math.abs(residual);
                worstSpecies = species;
            }
        }
        if (worst > COMPOSITION_TOLERANCE)
        {
            throw new UnitOpException(UnitOpDiagnostics.FLASH_MATERIAL_BALANCE_FAILED,
                    String.format(Locale.ROOT, "flash material balance is not closed: worst component %s "
                            + "residual %.3e (limit %.1e)", worstSpecies, worst, COMPOSITION_TOLERANCE));
        }
    }
}
