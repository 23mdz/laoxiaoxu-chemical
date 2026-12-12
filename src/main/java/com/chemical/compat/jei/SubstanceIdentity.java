package com.chemical.compat.jei;

import com.chemical.api.Substance;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.hazard.HazardAssessment;
import com.chemical.core.effect.EffectRegistry;
import com.chemical.core.effect.SarEngine;
import com.chemical.core.species.impl.SpeciesExtras;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * V1.6 identity page content for one substance: chemical name, common
 * (trivial) name, hazard category/exposure route and the eight-dimension drug
 * effect summary.
 *
 * <p>Pure Java on purpose. The JEI page and any other UI read this record, so
 * the displayed strings can be asserted in a plain JUnit run without Minecraft
 * or JEI being present. The record deliberately has no production or
 * acquisition information: the identity page answers "what is this substance",
 * not "how do I make it".</p>
 *
 * <p>Unknown data is labelled instead of guessed: a missing common name shows
 * {@link #UNKNOWN}, an unregistered substance shows {@link #UNNAMED} for both
 * name fields, and an unclassified hazard or effect shows {@link #UNKNOWN}.</p>
 *
 * @param chemicalName English and Chinese chemical name, e.g. {@code "Water (水)"}
 * @param commonName   authored common/trivial name, or {@link #UNKNOWN}
 * @param category     hazard class and dominant exposure route, or {@link #UNKNOWN}
 * @param effects      hand-written drug dimensions or SAR-inferred eight-dimension
 *                     summary, or {@link #UNKNOWN}
 */
public record SubstanceIdentity(String chemicalName, String commonName,
                                String category, String effects)
{
    /** Shown when no chemical name is known at all (unregistered species). */
    public static final String UNNAMED = "未命名/UNKNOWN";
    /** Shown when this particular identity field is unknown. */
    public static final String UNKNOWN = "UNKNOWN";

    public SubstanceIdentity
    {
        chemicalName = text(chemicalName, UNKNOWN);
        commonName = text(commonName, UNKNOWN);
        category = text(category, UNKNOWN);
        effects = text(effects, UNKNOWN);
    }

    /**
     * Builds the identity view for one substance.
     *
     * @param substance substance metadata; {@code null} means an unregistered
     *                  species and produces {@link #UNNAMED} names
     * @param extras    optional species extras, source of {@code common_name}
     */
    public static SubstanceIdentity of(Substance substance, SpeciesExtras extras)
    {
        if (substance == null || isBlank(substance.id()))
            return new SubstanceIdentity(UNNAMED, UNNAMED, UNKNOWN, UNKNOWN);

        SpeciesExtras data = extras == null ? SpeciesExtras.EMPTY : extras;
        String commonName = data.hasCommonName() ? data.commonName() : UNKNOWN;
        return new SubstanceIdentity(chemicalName(substance), commonName,
                category(HazardRegistry.assessment(substance)), effects(substance.id(), data));
    }

    /** English {@code (Chinese)} when both are authored and different. */
    private static String chemicalName(Substance substance)
    {
        String en = substance.nameEn() == null ? "" : substance.nameEn().trim();
        String zh = substance.nameZh() == null ? "" : substance.nameZh().trim();
        if (en.isEmpty() && zh.isEmpty()) return UNNAMED;
        if (zh.isEmpty() || zh.equalsIgnoreCase(en)) return en.isEmpty() ? zh : en;
        if (en.isEmpty()) return zh;
        return en + " (" + zh + ")";
    }

    /** Hazard class / route; partial classifications keep the known half. */
    private static String category(HazardAssessment assessment)
    {
        if (assessment == null || assessment.isUnknown()) return UNKNOWN;
        String toxicClass = key(assessment.toxicClassKey());
        String route = key(assessment.routeKey());
        return toxicClass + " / " + route;
    }

    /**
     * Eight-dimension drug summary. A hand-written {@code drugs.json} entry wins
     * over SAR inference (the same precedence the game uses); its dimensions are
     * listed with the authored drug name. Otherwise the inferred levels are
     * listed in the registry's design order with their confidence.
     */
    private static String effects(String substanceId, SpeciesExtras extras)
    {
        SarEngine.Assessment assessment = SarEngine.infer(substanceId, extras);
        if (assessment.handwritten())
        {
            String drugId = assessment.handwrittenDrugId();
            Optional<EffectRegistry.Drug> drug = EffectRegistry.drug(drugId);
            if (drug.isPresent())
                return drug.get().name() + " [" + String.join(", ", drug.get().dimensions())
                        + "] (handwritten)";
            return drugId + " (handwritten)";
        }
        if (assessment.isUnknown()) return UNKNOWN;

        List<String> parts = new ArrayList<>();
        for (SarEngine.Effect effect : assessment.effects())
            parts.add(effect.dimension() + " " + effect.level() + " (" + effect.confidence().key() + ")");
        return String.join("; ", parts);
    }

    private static String key(String raw)
    {
        if (isBlank(raw) || "unknown".equalsIgnoreCase(raw.trim())) return UNKNOWN;
        return raw.trim();
    }

    private static String text(String value, String fallback)
    {
        return isBlank(value) ? fallback : value.trim();
    }

    private static boolean isBlank(String value)
    {
        return value == null || value.isBlank();
    }
}
