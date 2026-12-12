package com.chemical.chemistry.template;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * V3.1: one authored reaction-family template, loaded from
 * {@code data/chemical/reactions/templates/<family>.json}.
 *
 * <p>A template is a documented family shape (esterification, combustion, ...)
 * with stoichiometric coefficients and one <em>game estimate</em> of the
 * standard Gibbs energy change. It is not a screened route and it is not
 * literature thermochemistry: {@code confidence} must be
 * {@value #CONFIDENCE_ESTIMATED} and {@code source} must be
 * {@value #SOURCE_GROUP_CONTRIBUTION}, so the report can always label the
 * value as ESTIMATED.</p>
 *
 * <p>The record validates its own fields (ids, family, non-empty sides,
 * positive coefficients, duplicate species, confidence/source discipline).
 * Mass/element/charge balance is checked by
 * {@link ReactionTemplateRegistry#validateConservation} through
 * {@code ConservationValidator}, because that needs the substance table.</p>
 *
 * @param schema                   document schema version, {@value #SCHEMA_VERSION}
 * @param id                       unique template id, {@code [a-z0-9_]+}
 * @param nameEn                   English family name
 * @param nameZh                   Chinese family name
 * @param family                   one of the sixteen authored families
 * @param reactants                reactant substances with molar coefficients
 * @param products                 product substances with molar coefficients
 * @param estimatedDeltaGKjPerMol  authored game estimate of the standard Gibbs energy change
 * @param confidence               must be {@value #CONFIDENCE_ESTIMATED}
 * @param source                   must be {@value #SOURCE_GROUP_CONTRIBUTION}
 * @param notes                    author note; starts with the estimate disclaimer
 */
public record ReactionFamilyTemplate(
        int schema,
        String id,
        String nameEn,
        String nameZh,
        Family family,
        List<Amount> reactants,
        List<Amount> products,
        double estimatedDeltaGKjPerMol,
        String confidence,
        String source,
        String notes)
{
    /** Supported document schema version. */
    public static final int SCHEMA_VERSION = 1;

    /** The only confidence a template estimate may carry. */
    public static final String CONFIDENCE_ESTIMATED = "ESTIMATED";

    /** The only provenance a template estimate may carry. */
    public static final String SOURCE_GROUP_CONTRIBUTION = "group-contribution";

    /** Id syntax shared with the substance and reaction data. */
    public static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_]+");

    /**
     * The sixteen reaction families authored for V3.1. The enum token is also
     * the bundled file name ({@code <token>.json}), so exactly sixteen files
     * make up the shipped template set.
     */
    public enum Family
    {
        ESTERIFICATION("esterification"),
        SAPONIFICATION("saponification"),
        NITRATION("nitration"),
        SULFONATION("sulfonation"),
        HALOGENATION("halogenation"),
        HYDROLYSIS("hydrolysis"),
        HYDROGENATION("hydrogenation"),
        DEHYDRATION("dehydration"),
        OXIDATION("oxidation"),
        REDUCTION("reduction"),
        NEUTRALIZATION("neutralization"),
        PRECIPITATION("precipitation"),
        POLYMERIZATION("polymerization"),
        CRACKING("cracking"),
        COMPLEXATION("complexation"),
        COMBUSTION("combustion");

        private final String token;

        Family(String token)
        {
            this.token = token;
        }

        /** Stable lower-case token used in JSON, file names and reports. */
        public String token()
        {
            return token;
        }

        /** Resolves a family token (case/space/dash insensitive); null when unknown. */
        public static Family byToken(String value)
        {
            String token = normalizeToken(value);
            if (token.isEmpty()) return null;
            for (Family family : values())
                if (family.token.equals(token)) return family;
            return null;
        }

        /** All tokens in declaration order, for error messages and reports. */
        public static List<String> tokens()
        {
            List<String> out = new ArrayList<>(values().length);
            for (Family family : values()) out.add(family.token);
            return List.copyOf(out);
        }
    }

    /** One stoichiometric participant: a substance id and its molar coefficient. */
    public record Amount(String id, double coefficient)
    {
        public Amount
        {
            if (id == null) throw new IllegalArgumentException("template participant id is required");
            id = id.trim().toLowerCase(Locale.ROOT);
            if (!ID_PATTERN.matcher(id).matches())
                throw new IllegalArgumentException("template participant id must match [a-z0-9_]+: " + id);
            if (!Double.isFinite(coefficient) || coefficient <= 0.0)
                throw new IllegalArgumentException("template participant " + id
                        + " coefficient must be finite and > 0: " + coefficient);
        }
    }

    public ReactionFamilyTemplate
    {
        id = requireId(id);
        if (schema != SCHEMA_VERSION)
            throw new IllegalArgumentException("template " + id + ": unsupported schema " + schema
                    + " (supported: " + SCHEMA_VERSION + ")");
        nameEn = requireText(nameEn, "name_en", id);
        nameZh = requireText(nameZh, "name_zh", id);
        if (family == null)
            throw new IllegalArgumentException("template " + id + ": family is required");
        reactants = requireSide(reactants, "reactants", id);
        products = requireSide(products, "products", id);
        if (!Double.isFinite(estimatedDeltaGKjPerMol))
            throw new IllegalArgumentException("template " + id
                    + ": estimated_delta_g_kj_per_mol must be finite");
        confidence = requireText(confidence, "confidence", id).toUpperCase(Locale.ROOT);
        if (!CONFIDENCE_ESTIMATED.equals(confidence))
            throw new IllegalArgumentException("template " + id + ": confidence must be "
                    + CONFIDENCE_ESTIMATED + ", got '" + confidence + "'");
        source = requireText(source, "source", id).toLowerCase(Locale.ROOT);
        if (!SOURCE_GROUP_CONTRIBUTION.equals(source))
            throw new IllegalArgumentException("template " + id + ": source must be "
                    + SOURCE_GROUP_CONTRIBUTION + ", got '" + source + "'");
        notes = requireText(notes, "notes", id);
    }

    /** True when the given substance id is one of the authored products. */
    public boolean produces(String substanceId)
    {
        String wanted = normalizeToken(substanceId);
        if (wanted.isEmpty()) return false;
        for (Amount amount : products)
            if (amount.id().equals(wanted)) return true;
        return false;
    }

    /** True when the given substance id is one of the authored reactants. */
    public boolean consumes(String substanceId)
    {
        String wanted = normalizeToken(substanceId);
        if (wanted.isEmpty()) return false;
        for (Amount amount : reactants)
            if (amount.id().equals(wanted)) return true;
        return false;
    }

    /** Report label for the authored game estimate; never a literature claim. */
    public String estimatedDeltaGText()
    {
        return String.format(Locale.ROOT, "ESTIMATED ΔG=%.1f kJ/mol (game estimate, not literature)",
                estimatedDeltaGKjPerMol);
    }

    /** Normalises a token: trimmed, lower case, spaces/dashes folded to underscores. */
    public static String normalizeToken(String value)
    {
        if (value == null) return "";
        return value.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    private static String requireId(String value)
    {
        if (value == null) throw new IllegalArgumentException("template id is required");
        String id = value.trim().toLowerCase(Locale.ROOT);
        if (!ID_PATTERN.matcher(id).matches())
            throw new IllegalArgumentException("template id must match [a-z0-9_]+: '" + value + "'");
        return id;
    }

    private static String requireText(String value, String field, String templateId)
    {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("template " + templateId + ": " + field + " must not be blank");
        return value.trim();
    }

    private static List<Amount> requireSide(List<Amount> side, String field, String templateId)
    {
        if (side == null || side.isEmpty())
            throw new IllegalArgumentException("template " + templateId + ": " + field + " must not be empty");
        Set<String> seen = new LinkedHashSet<>();
        List<Amount> copy = new ArrayList<>(side.size());
        for (Amount amount : side)
        {
            if (amount == null)
                throw new IllegalArgumentException("template " + templateId + ": null " + field + " amount");
            if (!seen.add(amount.id()))
                throw new IllegalArgumentException("template " + templateId + ": duplicate " + field
                        + " species " + amount.id());
            copy.add(amount);
        }
        return List.copyOf(copy);
    }
}
