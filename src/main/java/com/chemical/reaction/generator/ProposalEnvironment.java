package com.chemical.reaction.generator;

import com.chemical.ChemConstants;
import com.chemical.chemistry.PressureModel;
import com.chemical.chemistry.template.TemplateConditions;
import com.chemical.chemistry.template.TemplateConditions.Axis;
import com.chemical.container.IChemicalContainer;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * V15.1: reads the live reactor environment that feeds the condition gate.
 *
 * <p>The class is plain Java so the command, the JUnit tests and the report
 * share one reader. Temperature, pressure and catalyst presence are read from
 * the live container (for a vessel the container temperature already reflects
 * the heating mantle / cooling jacket around it, and the pressure model already
 * includes the compressor boost). The runtime has no UV light source
 * capability yet, so UV is always marked unreadable and stays
 * {@link TemplateConditions.Execution#UNKNOWN} instead of being guessed false.
 * When no container can be read at all, every axis is unreadable and every
 * authored gate stays UNKNOWN.</p>
 */
public final class ProposalEnvironment
{
    /** Reason recorded for the UV axis: no readable source exists in the runtime. */
    public static final String UV_UNKNOWN_REASON =
            "no UV light source capability is registered in this runtime; UV stays unknown";

    /** Default reason when the caller read no environment at all. */
    public static final String NO_SOURCE_REASON = "no vessel or chemical container was read";

    /**
     * One environment reading plus its provenance.
     *
     * @param environment condition environment handed to the dual-axis evaluator
     * @param source      human-readable origin of the values
     * @param unknowns    axis names that could not be read, with reasons
     */
    public record Reading(TemplateConditions.Environment environment, String source, List<String> unknowns)
    {
        public Reading
        {
            if (environment == null) throw new IllegalArgumentException("environment is required");
            source = source == null || source.isBlank() ? "none" : source;
            unknowns = unknowns == null ? List.of() : List.copyOf(unknowns);
        }

        /**
         * Command-facing description: where the values came from and which axes
         * stayed unknown. UNKNOWN is never printed as a satisfied value.
         */
        public List<String> describe()
        {
            TemplateConditions.Environment env = environment;
            List<String> out = new ArrayList<>();
            out.add("environment source: " + source);
            out.add("  temperature: " + (env.unknown(Axis.TEMPERATURE) ? "UNKNOWN"
                    : String.format(Locale.ROOT, "%.2f K (%.1f C)", env.tempK(),
                    env.tempK() - ChemConstants.KELVIN_OFFSET)));
            out.add("  pressure: " + (env.unknown(Axis.PRESSURE) ? "UNKNOWN"
                    : String.format(Locale.ROOT, "%.2f kPa", env.pressureKpa())));
            out.add("  catalysts: " + (env.unknown(Axis.CATALYSTS) ? "UNKNOWN" : env.catalysts().toString()));
            out.add("  UV: " + (env.unknown(Axis.UV) ? "UNKNOWN" : (env.uv() ? "present" : "absent")));
            for (String unknown : unknowns) out.add("  unknown: " + unknown);
            return List.copyOf(out);
        }
    }

    private ProposalEnvironment()
    {
    }

    /**
     * No environment data: every axis is marked unknown, so a condition gate
     * evaluates to UNKNOWN (not CONDITIONAL and never EXECUTABLE).
     */
    public static Reading none(String reason)
    {
        String why = reason == null || reason.isBlank() ? NO_SOURCE_REASON : reason.trim();
        TemplateConditions.Environment environment = new TemplateConditions.Environment(
                null, null, List.of(), false, EnumSet.allOf(Axis.class));
        return new Reading(environment, "none (" + why + ")",
                List.of("temperature, pressure, catalysts, UV: no environment data (" + why
                        + "); execution stays UNKNOWN"));
    }

    /** Reads one live container: temperature/pressure/catalysts; UV stays unknown. */
    public static Reading fromContainer(IChemicalContainer container, String sourceLabel)
    {
        return fromContainer(container, null, sourceLabel, null);
    }

    /** Reads a vessel container together with its dosing buffer contents. */
    public static Reading fromContainer(IChemicalContainer container, IChemicalContainer dosingBuffer,
                                        String sourceLabel)
    {
        return fromContainer(container, dosingBuffer, sourceLabel, null);
    }

    /**
     * Reads a container; {@code pressureOverrideKpa} lets a device whose own
     * model clamps pressure (for example a gas tank) supply that value.
     */
    public static Reading fromContainer(IChemicalContainer container, IChemicalContainer dosingBuffer,
                                        String sourceLabel, Double pressureOverrideKpa)
    {
        if (container == null)
            return none(sourceLabel == null || sourceLabel.isBlank()
                    ? NO_SOURCE_REASON : sourceLabel + ": no container");

        EnumSet<Axis> unknown = EnumSet.noneOf(Axis.class);
        List<String> unknowns = new ArrayList<>();

        double celsius = container.getTemperature();
        Double tempK = null;
        if (Double.isFinite(celsius) && celsius + ChemConstants.KELVIN_OFFSET > 0.0)
            tempK = celsius + ChemConstants.KELVIN_OFFSET;
        else
        {
            unknown.add(Axis.TEMPERATURE);
            unknowns.add("temperature: live container temperature is not readable (" + celsius + " C)");
        }

        double pressure = pressureOverrideKpa != null ? pressureOverrideKpa : PressureModel.pressureKpa(container);
        Double pressureKpa = null;
        if (Double.isFinite(pressure) && pressure >= 0.0)
            pressureKpa = pressure;
        else
        {
            unknown.add(Axis.PRESSURE);
            unknowns.add("pressure: live pressure is not readable (" + pressure + " kPa)");
        }

        Set<String> catalysts = new LinkedHashSet<>(container.getContents().keySet());
        if (dosingBuffer != null) catalysts.addAll(dosingBuffer.getContents().keySet());

        // No UV light source capability exists in this runtime: keep it unknown,
        // never guess "absent" (which would turn a missing capability into a
        // definitive CONDITIONAL for UV-requiring templates).
        unknown.add(Axis.UV);
        unknowns.add("UV: " + UV_UNKNOWN_REASON);

        TemplateConditions.Environment environment = new TemplateConditions.Environment(
                tempK, pressureKpa, List.copyOf(catalysts), false, unknown);
        String label = sourceLabel == null || sourceLabel.isBlank() ? "live container" : sourceLabel.trim();
        return new Reading(environment, label, unknowns);
    }
}
