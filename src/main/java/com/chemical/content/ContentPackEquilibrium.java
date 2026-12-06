package com.chemical.content;

import com.google.gson.JsonObject;

import java.util.Set;

/**
 * One acid/base equilibrium declaration of a schema 3 content pack.
 *
 * <p>JSON format ({@code {"schema":1,"equilibria":[...]}}), matching
 * {@code src/main/resources/schema/acid_base.schema.json}:</p>
 * <pre>{@code
 * {
 *   "id": "acetic_acid_dissociation",
 *   "acid": "acetic_acid",
 *   "conjugate_base": "acetate",
 *   "type": "acid",
 *   "strength": "weak",
 *   "pka": 4.756,
 *   "enthalpy_kj_mol": -0.4,
 *   "reference_temperature_k": 298.15,
 *   "valid_temperature_k": [273.15, 373.15],
 *   "source": "CRC Handbook/NIST (initial game data)",
 *   "note": "CH3COOH <=> CH3COO- + H+"
 * }
 * }</pre>
 *
 * <p>The record is a strict declaration only: the electrolyte solver input
 * ({@code AcidBaseSolver.Equilibrium}) needs a conjugate base and, for weak
 * equilibria, a pKa; the loader requires both so a declared equilibrium is
 * usable, records the count in {@link ContentPackLoadReport} and does not
 * publish anything yet.</p>
 *
 * @param id                    declaration id, unique inside the pack
 * @param acid                  acid (or base) species id
 * @param conjugateBase         conjugate species id, may be {@code null} for a strong entry
 * @param type                  acid or base dissociation
 * @param strength              strong or weak
 * @param pka                   thermodynamic pKa, required for weak entries
 * @param enthalpyKjMol         reaction enthalpy, may be {@code null}
 * @param referenceTemperatureK pKa reference temperature, may be {@code null}
 * @param minTemperatureK       data validity lower bound, K
 * @param maxTemperatureK       data validity upper bound, K
 * @param source                data provenance
 * @param note                  free-form note (documentation only)
 */
public record ContentPackEquilibrium(String id, String acid, String conjugateBase, Type type,
                                     Strength strength, Double pka, Double enthalpyKjMol,
                                     Double referenceTemperatureK, double minTemperatureK,
                                     double maxTemperatureK, String source, String note)
{
    /** Direction of the declared dissociation. */
    public enum Type
    {
        ACID,
        BASE
    }

    /** Strong (fully dissociated) or weak (pKa governed) equilibrium. */
    public enum Strength
    {
        STRONG,
        WEAK
    }

    public ContentPackEquilibrium
    {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("equilibrium id must not be blank");
        id = id.trim();
        if (acid == null || acid.isBlank())
            throw new IllegalArgumentException("equilibrium '" + id + "' needs an acid species");
        acid = acid.trim();
        if (conjugateBase != null)
        {
            conjugateBase = conjugateBase.trim();
            if (conjugateBase.isEmpty()) conjugateBase = null;
        }
        if (type == null) throw new IllegalArgumentException("equilibrium '" + id + "' needs a type");
        if (strength == null) throw new IllegalArgumentException("equilibrium '" + id + "' needs a strength");
        if (pka != null && !Double.isFinite(pka))
            throw new IllegalArgumentException("equilibrium '" + id + "' pKa must be finite");
        if (strength == Strength.WEAK && pka == null)
            throw new IllegalArgumentException("weak equilibrium '" + id + "' needs a finite pKa");
        if (enthalpyKjMol != null && !Double.isFinite(enthalpyKjMol))
            throw new IllegalArgumentException("equilibrium '" + id + "' enthalpy must be finite");
        if (referenceTemperatureK != null && !(referenceTemperatureK > 0.0))
            throw new IllegalArgumentException("equilibrium '" + id + "' reference temperature must be > 0 K");
        if (!Double.isFinite(minTemperatureK) || !Double.isFinite(maxTemperatureK)
                || minTemperatureK <= 0.0 || maxTemperatureK < minTemperatureK)
            throw new IllegalArgumentException("equilibrium '" + id + "' has an invalid temperature range");
        if (source == null || source.isBlank())
            throw new IllegalArgumentException("equilibrium '" + id + "' needs a source");
        source = source.trim();
        note = note == null ? "" : note;
    }

    private static final Set<String> FIELDS = Set.of("id", "acid", "conjugate_base", "type",
            "strength", "pka", "enthalpy_kj_mol", "reference_temperature_k",
            "valid_temperature_k", "source", "note");

    /**
     * Parses one entry.
     *
     * @param knownSpecies every species id an {@code acid}/{@code conjugate_base}
     *                     may reference (packed substances, packed electrolytes and
     *                     the global registries)
     */
    static ContentPackEquilibrium parse(JsonObject object, String where, Set<String> knownSpecies)
    {
        ContentPackJson.rejectUnknown(object, FIELDS, where);
        String id = ContentPackJson.requiredString(object, "id", where);
        String acid = ContentPackJson.requiredString(object, "acid", where);
        requireKnown(knownSpecies, acid, "acid", id, where);
        String conjugateBase = ContentPackJson.optionalString(object, "conjugate_base", null, where);
        if (conjugateBase != null)
            requireKnown(knownSpecies, conjugateBase, "conjugate base", id, where);
        Type type = parseType(ContentPackJson.requiredString(object, "type", where), where);
        Strength strength = parseStrength(ContentPackJson.requiredString(object, "strength", where), where);
        Double pka = ContentPackJson.optionalFinite(object, "pka", where);
        Double enthalpy = ContentPackJson.optionalFinite(object, "enthalpy_kj_mol", where);
        Double reference = ContentPackJson.optionalFinite(object, "reference_temperature_k", where);
        if (reference != null && !(reference > 0.0))
            throw new IllegalArgumentException(where + ".reference_temperature_k must be > 0");
        double[] range = ContentPackJson.requiredRange(object, "valid_temperature_k", where);
        String source = ContentPackJson.requiredString(object, "source", where);
        String note = ContentPackJson.optionalString(object, "note", "", where);
        try
        {
            return new ContentPackEquilibrium(id, acid, conjugateBase, type, strength, pka,
                    enthalpy, reference, range[0], range[1], source, note);
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }

    private static void requireKnown(Set<String> knownSpecies, String species, String role,
                                     String id, String where)
    {
        if (!knownSpecies.contains(species))
            throw new IllegalArgumentException(where + " equilibrium '" + id + "' references unknown "
                    + role + " species '" + species + "'");
    }

    private static Type parseType(String text, String where)
    {
        try
        {
            return Type.valueOf(text.trim().toUpperCase(java.util.Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ".type must be 'acid' or 'base', got '" + text + "'");
        }
    }

    private static Strength parseStrength(String text, String where)
    {
        try
        {
            return Strength.valueOf(text.trim().toUpperCase(java.util.Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ".strength must be 'strong' or 'weak', got '"
                    + text + "'");
        }
    }
}
