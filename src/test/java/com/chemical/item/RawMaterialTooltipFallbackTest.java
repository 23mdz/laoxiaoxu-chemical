package com.chemical.item;

import com.chemical.chemistry.FormulaParser;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-1 raw-material/polymer tooltip hardening: a missing substance definition
 * or blank formula is omitted instead of calling {@code getOrThrow}. Resolved
 * components keep the exact historical text and element calculation.
 */
class RawMaterialTooltipFallbackTest
{
    @Test
    void missingSubstanceDefinitionBecomesAnOmittedLineAndZeroMass()
    {
        RawMaterials.Content missing = RawMaterials.Content.of("p3b_missing_raw_material", 20.0);
        assertEquals("", missing.resolvedFormula(), "a missing definition yields no formula");
        assertEquals(0.0, missing.molarMass(), 0.0);
        assertEquals(0.0, missing.molesPerItem(), 0.0);
        assertTrue(RawMaterials.tooltipLines(missing).isEmpty(),
                "the missing component is omitted from the tooltip");

        Map<String, Double> elements = new TreeMap<>();
        RawMaterials.addElements(elements, missing.resolvedFormula(), 20.0);
        assertTrue(elements.isEmpty(), "a missing definition contributes no elements");
    }

    @Test
    void blankFormulaIsAlsoOmittedAndNeverThrows()
    {
        RawMaterials.Content blank = RawMaterials.Content.formula("", 10.0);
        assertEquals("", blank.resolvedFormula());
        assertEquals(0.0, blank.molarMass(), 0.0);
        assertEquals(0.0, blank.molesPerItem(), 0.0);
        assertTrue(RawMaterials.tooltipLines(blank).isEmpty());
    }

    @Test
    void resolvedComponentKeepsTheHistoricalTooltipTextAndCalculation()
    {
        RawMaterials.Content resolved = RawMaterials.Content.formula("CaCO3", 100.0);
        assertEquals("CaCO3", resolved.resolvedFormula());
        assertEquals(FormulaParser.parse("CaCO3").molarMass(), resolved.molarMass(), 1.0e-12);
        Component expected = Component.translatable("chemical.raw_material.content",
                "CaCO3", "100").withStyle(ChatFormatting.GRAY);
        assertEquals(List.of(expected), RawMaterials.tooltipLines(resolved));
    }

    @Test
    void polymerCompositionOmitsMissingComponentsAndKeepsResolvedOnes()
    {
        PolymerProducts.Product mixed = new PolymerProducts.Product(
                "p3b_mixed_product", PolymerProducts.Kind.PLASTIC,
                List.of(RawMaterials.Content.of("p3b_missing_polymer_feed", 100.0),
                        RawMaterials.Content.formula("C2H4", 50.0)),
                List.of("polyethylene"), 0, "chemical.polymer.hint.p3b_mixed_product");

        Component expected = Component.translatable("chemical.raw_material.content",
                "C2H4", "50").withStyle(ChatFormatting.DARK_GRAY);
        assertEquals(List.of(expected), PolymerProducts.compositionLines(mixed),
                "only the resolved composition line is shown");

        Map<String, Double> expectedElements = new TreeMap<>();
        RawMaterials.addElements(expectedElements, "C2H4", 50.0);
        assertEquals(expectedElements, mixed.elementMoles(1),
                "the missing component contributes nothing");
        assertFalse(mixed.elementMoles(1).isEmpty());

        PolymerProducts.Product onlyMissing = new PolymerProducts.Product(
                "p3b_missing_product", PolymerProducts.Kind.PLASTIC,
                List.of(RawMaterials.Content.of("p3b_missing_polymer_feed", 100.0)),
                List.of("polyethylene"), 0, "chemical.polymer.hint.p3b_missing_product");
        assertTrue(PolymerProducts.compositionLines(onlyMissing).isEmpty());
        assertTrue(onlyMissing.elementMoles(1).isEmpty());
    }
}
