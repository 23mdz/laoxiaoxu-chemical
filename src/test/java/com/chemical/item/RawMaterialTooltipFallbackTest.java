package com.chemical.item;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.FormulaParser;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.content.SubstanceActiveFilter;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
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

    @Test
    void internalOfficialFilterHidesTooltipDefinitionsAndRestoresThem()
    {
        SubstanceManager.Snapshot before = SubstanceManager.snapshot();
        try
        {
            SubstanceManager.register(new Substance("sodium_chloride", "NaCl",
                    "Sodium Chloride", "氯化钠", SubstanceState.SOLID, 0xFFFFFFFF,
                    2.16, 58.44, 801.0, 1465.0, Set.of()));
            SubstanceManager.register(new Substance("polyethylene", "C2H4",
                    "Polyethylene", "聚乙烯", SubstanceState.SOLID, 0xFFFFFFFF,
                    0.95, 28.05, 115.0, 130.0, Set.of()));
            RawMaterials.Content salt = RawMaterials.Content.of("sodium_chloride", 20.0);
            RawMaterials.Content polymer = RawMaterials.Content.of("polyethylene", 100.0);
            assertEquals("NaCl", salt.resolvedFormula());
            assertEquals("C2H4", polymer.resolvedFormula());

            SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);
            assertTrue(SubstanceManager.get("sodium_chloride").isEmpty(),
                    "the official definition is hidden from the active view");
            assertEquals("", salt.resolvedFormula(),
                    "the raw-material tooltip omits a hidden definition instead of throwing");
            assertTrue(RawMaterials.tooltipLines(salt).isEmpty());
            assertEquals(0.0, salt.molarMass(), 0.0);
            assertEquals(0.0, salt.molesPerItem(), 0.0);

            PolymerProducts.Product product = new PolymerProducts.Product(
                    "p3b4_filtered_product", PolymerProducts.Kind.PLASTIC,
                    List.of(RawMaterials.Content.of("sodium_chloride", 100.0),
                            RawMaterials.Content.formula("C2H4", 50.0)),
                    List.of("polyethylene"), 0, "chemical.polymer.hint.p3b4_filtered_product");
            Component expected = Component.translatable("chemical.raw_material.content",
                    "C2H4", "50").withStyle(ChatFormatting.DARK_GRAY);
            assertEquals(List.of(expected), PolymerProducts.compositionLines(product),
                    "only the explicitly formula-bearing component keeps its tooltip line");
            assertEquals("polyethylene", PolymerProducts.feedstockName(product),
                    "a hidden polymer feedstock falls back to the placeholder name, not a throw");

            SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
            assertEquals("NaCl", salt.resolvedFormula());
            assertFalse(RawMaterials.tooltipLines(salt).isEmpty());
            assertEquals(58.44, salt.molarMass(), 1.0e-9);
            assertFalse(polymer.resolvedFormula().isEmpty());
        }
        finally
        {
            SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
            SubstanceManager.restore(before);
        }
    }
}
