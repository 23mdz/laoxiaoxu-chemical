package com.chemical.core.thermo.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * P6b.2: standard Gibbs free-energy feasibility screen for reaction screening.
 *
 * <p>Problem: route generation and the three-state UI need to reject reactions
 * whose standard Gibbs energy of reaction is positive, while honestly reporting
 * "UNKNOWN" when a formation energy has not been verified. This class computes
 * {@code ΔG°r = Σ νi ΔG°f,i} (positive stoichiometric coefficient for products,
 * negative for reactants) from the bundled formation table and classifies the
 * result. No temperature correction is applied: the stored values are the
 * 298.15 K standard values, and an inventory entry marked UNKNOWN is never
 * treated as zero.</p>
 *
 * <p>Invariants: one UNKNOWN/missing formation entry makes the whole reaction
 * UNKNOWN; {@code |ΔG°r| <= 1 kJ/mol} is EQUILIBRIUM (the band is a modelling
 * choice, not data); negative is FEASIBLE; positive is INFEASIBLE unless the
 * caller declares the reaction electrolysis-driven, in which case external
 * electric work may drive it and it is reported FEASIBLE with the flag set.
 * {@code K = exp(-ΔG°/(RT))} uses J/mol internally, so the K returned here is
 * consistent with the kJ/mol input (underflow to 0 / overflow to +∞ for very
 * large magnitudes is allowed by IEEE 754).</p>
 *
 * <p>Callers: reaction/route feasibility checks, P6 three-state display (not
 * implemented yet), tests. The table deliberately contains only literature
 * values for a small set of common substances; every other entry is UNKNOWN.</p>
 */
public final class GibbsFeasibility
{
    /** CODATA 2018 gas constant, J/(mol K). */
    public static final double GAS_CONSTANT_J_PER_MOL_K = 8.31446261815324;

    /** Reactions with |ΔG°r| inside this band are reported as EQUILIBRIUM. */
    public static final double EQUILIBRIUM_BAND_KJ_PER_MOL = 1.0;

    /** Bundled formation table on the classpath (also visible to tests). */
    public static final String BUNDLED_RESOURCE = "/data/chemical/thermo/gibbs/builtin.json";

    /** Provenance grade of one formation value. */
    public enum Confidence
    {
        /** Verified value from a published thermochemical table. */
        LITERATURE,
        /** Group-contribution or otherwise estimated value; carry the source. */
        ESTIMATED,
        /** No usable value; the numeric field must be null. */
        UNKNOWN
    }

    /** Three-state screening result; UNKNOWN must never be displayed as INFEASIBLE. */
    public enum Feasibility
    {
        FEASIBLE,
        INFEASIBLE,
        EQUILIBRIUM,
        UNKNOWN
    }

    /**
     * One {@code ΔG°f} entry. {@code deltaGKJPerMol} is null exactly when
     * {@code confidence} is UNKNOWN; any known value must carry a source.
     */
    public record FormationData(String substance, Double deltaGKJPerMol, String source, Confidence confidence)
    {
        public FormationData
        {
            if (substance == null || substance.isBlank())
                throw new IllegalArgumentException("substance is required");
            substance = substance.trim();
            if (confidence == null) throw new IllegalArgumentException(substance + ": confidence is required");
            source = source == null ? "" : source.trim();
            if (deltaGKJPerMol != null)
            {
                if (!Double.isFinite(deltaGKJPerMol))
                    throw new IllegalArgumentException(substance + ": delta G must be finite, got " + deltaGKJPerMol);
                if (confidence == Confidence.UNKNOWN)
                    throw new IllegalArgumentException(substance + ": a numeric delta G cannot be UNKNOWN");
                if (source.isEmpty())
                    throw new IllegalArgumentException(substance + ": a known delta G needs a source");
            }
            else if (confidence != Confidence.UNKNOWN)
            {
                throw new IllegalArgumentException(substance + ": a missing delta G must be UNKNOWN");
            }
        }

        public boolean known()
        {
            return deltaGKJPerMol != null && confidence != Confidence.UNKNOWN;
        }
    }

    /**
     * Screening result. {@code deltaGKJPerMol} is null exactly for UNKNOWN;
     * {@code electrolysisDriven} records the caller flag (it never overrides UNKNOWN).
     */
    public record Assessment(Feasibility feasibility, Double deltaGKJPerMol, boolean electrolysisDriven)
    {
        public Assessment
        {
            if (feasibility == null) throw new IllegalArgumentException("feasibility is required");
            if ((feasibility == Feasibility.UNKNOWN) != (deltaGKJPerMol == null))
                throw new IllegalArgumentException("only UNKNOWN carries a null delta G");
            if (deltaGKJPerMol != null && !Double.isFinite(deltaGKJPerMol))
                throw new IllegalArgumentException("delta G must be finite, got " + deltaGKJPerMol);
        }

        public boolean known()
        {
            return feasibility != Feasibility.UNKNOWN;
        }
    }

    private final Map<String, FormationData> bySubstance;

    /** Builds a table, rejecting duplicates and invalid entries. */
    public GibbsFeasibility(Collection<FormationData> entries)
    {
        if (entries == null) throw new IllegalArgumentException("Gibbs formation entries are required");
        Map<String, FormationData> map = new LinkedHashMap<>();
        for (FormationData entry : entries)
        {
            if (entry == null) throw new IllegalArgumentException("Gibbs formation entry must not be null");
            FormationData previous = map.put(entry.substance(), entry);
            if (previous != null)
                throw new IllegalArgumentException("duplicate Gibbs formation data for '" + entry.substance() + "'");
        }
        if (map.isEmpty()) throw new IllegalArgumentException("Gibbs formation table must not be empty");
        this.bySubstance = Map.copyOf(map);
    }

    /** Loads the bundled table from {@link #BUNDLED_RESOURCE}. */
    public static GibbsFeasibility loadBundled()
    {
        try (InputStream stream = GibbsFeasibility.class.getResourceAsStream(BUNDLED_RESOURCE))
        {
            if (stream == null)
                throw new IllegalStateException("bundled Gibbs data not found on classpath: " + BUNDLED_RESOURCE);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
            {
                JsonElement root = JsonParser.parseReader(reader);
                return parse(root, BUNDLED_RESOURCE);
            }
        }
        catch (IOException e)
        {
            throw new IllegalStateException("cannot read bundled Gibbs data " + BUNDLED_RESOURCE, e);
        }
    }

    /** Parses a root object ({@code gibbs}) or a bare array; {@code sourceName} is for errors. */
    public static GibbsFeasibility parse(JsonElement root, String sourceName)
    {
        if (root == null) throw new IllegalArgumentException(sourceName + ": Gibbs data is required");
        JsonArray entries;
        if (root.isJsonArray())
        {
            entries = root.getAsJsonArray();
        }
        else if (root.isJsonObject() && root.getAsJsonObject().has("gibbs"))
        {
            JsonElement element = root.getAsJsonObject().get("gibbs");
            if (!element.isJsonArray())
                throw new IllegalArgumentException(sourceName + ": 'gibbs' must be an array");
            entries = element.getAsJsonArray();
        }
        else
        {
            throw new IllegalArgumentException(sourceName + ": expected a 'gibbs' array");
        }

        java.util.List<FormationData> parsed = new java.util.ArrayList<>();
        int index = 0;
        for (JsonElement element : entries)
        {
            String where = sourceName + ": gibbs[" + index + "]";
            if (!element.isJsonObject())
                throw new IllegalArgumentException(where + ": entry must be an object");
            JsonObject object = element.getAsJsonObject();
            try
            {
                parsed.add(parseEntry(object));
            }
            catch (IllegalArgumentException e)
            {
                throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
            }
            index++;
        }
        return new GibbsFeasibility(parsed);
    }

    private static FormationData parseEntry(JsonObject object)
    {
        if (!object.has("substance") || object.get("substance").isJsonNull())
            throw new IllegalArgumentException("'substance' is required");
        String substance = object.get("substance").getAsString();

        Double deltaG = null;
        JsonElement value = object.get("delta_g_kj_per_mol");
        if (value != null && !value.isJsonNull())
        {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException("'delta_g_kj_per_mol' must be a number or null");
            deltaG = value.getAsDouble();
        }

        String confidenceText = object.has("confidence") && !object.get("confidence").isJsonNull()
                ? object.get("confidence").getAsString() : null;
        if (confidenceText == null) throw new IllegalArgumentException("'confidence' is required");
        Confidence confidence;
        try
        {
            confidence = Confidence.valueOf(confidenceText.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException("unsupported confidence '" + confidenceText
                    + "' (expected LITERATURE, ESTIMATED or UNKNOWN)");
        }

        String source = "";
        JsonElement sourceElement = object.get("source");
        if (sourceElement != null && !sourceElement.isJsonNull())
        {
            if (!sourceElement.isJsonPrimitive() || !sourceElement.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("'source' must be a string");
            source = sourceElement.getAsString();
        }
        return new FormationData(substance, deltaG, source, confidence);
    }

    public Optional<FormationData> find(String substance)
    {
        if (substance == null || substance.isBlank()) return Optional.empty();
        return Optional.ofNullable(bySubstance.get(substance.trim()));
    }

    public Collection<FormationData> entries()
    {
        return bySubstance.values();
    }

    public int size()
    {
        return bySubstance.size();
    }

    public long count(Confidence confidence)
    {
        if (confidence == null) throw new IllegalArgumentException("confidence is required");
        return bySubstance.values().stream().filter(entry -> entry.confidence() == confidence).count();
    }

    /**
     * Standard Gibbs energy of reaction in kJ/mol, or empty when any term is
     * missing/UNKNOWN. Positive coefficients are products, negative reactants.
     */
    public OptionalDouble deltaGReactionKJPerMol(Map<String, Double> stoichiometry)
    {
        requireStoichiometry(stoichiometry);
        double total = 0.0;
        for (Map.Entry<String, Double> term : stoichiometry.entrySet())
        {
            FormationData data = bySubstance.get(term.getKey().trim());
            if (data == null || !data.known()) return OptionalDouble.empty();
            total += term.getValue() * data.deltaGKJPerMol();
        }
        return OptionalDouble.of(total);
    }

    /**
     * Classifies a reaction. {@code electrolysisDriven} only rescues a positive
     * ΔG°r; it never changes an UNKNOWN table lookup into a numeric result.
     */
    public Assessment assess(Map<String, Double> stoichiometry, boolean electrolysisDriven)
    {
        OptionalDouble deltaG = deltaGReactionKJPerMol(stoichiometry);
        if (deltaG.isEmpty()) return new Assessment(Feasibility.UNKNOWN, null, electrolysisDriven);
        double value = deltaG.getAsDouble();
        return new Assessment(classify(value, electrolysisDriven), value, electrolysisDriven);
    }

    /** Pure classification of a known ΔG°r; see the class invariants. */
    public static Feasibility classify(double deltaGKJPerMol, boolean electrolysisDriven)
    {
        if (!Double.isFinite(deltaGKJPerMol))
            throw new IllegalArgumentException("delta G must be finite, got " + deltaGKJPerMol);
        if (Math.abs(deltaGKJPerMol) <= EQUILIBRIUM_BAND_KJ_PER_MOL) return Feasibility.EQUILIBRIUM;
        if (deltaGKJPerMol < 0.0) return Feasibility.FEASIBLE;
        return electrolysisDriven ? Feasibility.FEASIBLE : Feasibility.INFEASIBLE;
    }

    /**
     * Equilibrium constant {@code K = exp(-ΔG°/(RT))} for a ΔG° in kJ/mol and
     * a temperature in kelvin.
     */
    public static double equilibriumK(double deltaGKJPerMol, double temperatureK)
    {
        if (!Double.isFinite(deltaGKJPerMol))
            throw new IllegalArgumentException("delta G must be finite, got " + deltaGKJPerMol);
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperatureK must be finite and positive, got " + temperatureK);
        return Math.exp(-deltaGKJPerMol * 1000.0 / (GAS_CONSTANT_J_PER_MOL_K * temperatureK));
    }

    private static void requireStoichiometry(Map<String, Double> stoichiometry)
    {
        if (stoichiometry == null || stoichiometry.isEmpty())
            throw new IllegalArgumentException("stoichiometry must not be empty");
        for (Map.Entry<String, Double> term : stoichiometry.entrySet())
        {
            if (term.getKey() == null || term.getKey().isBlank())
                throw new IllegalArgumentException("stoichiometry contains a blank substance id");
            if (term.getValue() == null || !Double.isFinite(term.getValue()) || term.getValue() == 0.0)
                throw new IllegalArgumentException("stoichiometric coefficient for '" + term.getKey()
                        + "' must be finite and non-zero");
        }
    }
}
