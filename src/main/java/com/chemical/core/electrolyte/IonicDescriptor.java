package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Map;

/**
 * Identity of one ionic species. The descriptor is the single authority for
 * the species' net charge; multi-atom ions must additionally agree with the
 * formal-charge sum of their molecular graph.
 *
 * @param id              stable species identity; never a formula
 * @param formula         element formula without charge decoration
 * @param displayFormula  player-facing formula, for example {@code SO4^2-}
 * @param formalCharge    net charge in elementary-charge units
 * @param kind            cation / anion / neutral
 * @param aqueousSupported whether the aqueous model applies to this species
 * @param elements        element composition of one formula unit
 * @param source          data provenance
 * @param minTemperatureK validity lower bound
 * @param maxTemperatureK validity upper bound
 * @param note            free-form provenance/limitation note
 */
public record IonicDescriptor(
        SpeciesId id,
        String formula,
        String displayFormula,
        int formalCharge,
        Kind kind,
        boolean aqueousSupported,
        Map<String, Integer> elements,
        String source,
        double minTemperatureK,
        double maxTemperatureK,
        String note)
{
    public enum Kind
    {
        CATION,
        ANION,
        NEUTRAL
    }

    public IonicDescriptor
    {
        if (id == null) throw new IllegalArgumentException("ionic species id is required");
        if (formula == null || formula.isBlank())
            throw new IllegalArgumentException("formula is required for " + id);
        if (displayFormula == null || displayFormula.isBlank())
            throw new IllegalArgumentException("display formula is required for " + id);
        if (kind == null) throw new IllegalArgumentException("kind is required for " + id);
        if (elements == null || elements.isEmpty())
            throw new IllegalArgumentException("element composition is required for " + id);
        elements = Map.copyOf(elements);
        for (Map.Entry<String, Integer> entry : elements.entrySet())
        {
            if (entry.getKey() == null || entry.getKey().isBlank())
                throw new IllegalArgumentException("blank element in " + id);
            if (entry.getValue() == null || entry.getValue() <= 0)
                throw new IllegalArgumentException("element count must be positive in " + id);
        }
        if (source == null || source.isBlank())
            throw new IllegalArgumentException("data source is required for " + id);
        if (!Double.isFinite(minTemperatureK) || !Double.isFinite(maxTemperatureK)
                || minTemperatureK <= 0 || maxTemperatureK < minTemperatureK)
            throw new IllegalArgumentException("invalid temperature range for " + id);
        if (kind == Kind.NEUTRAL && formalCharge != 0)
            throw new IllegalArgumentException("neutral species " + id + " has charge " + formalCharge);
        if (kind == Kind.CATION && formalCharge <= 0)
            throw new IllegalArgumentException("cation " + id + " needs a positive charge");
        if (kind == Kind.ANION && formalCharge >= 0)
            throw new IllegalArgumentException("anion " + id + " needs a negative charge");
        note = note == null ? "" : note;
    }

    public boolean isIon()
    {
        return formalCharge != 0;
    }
}
