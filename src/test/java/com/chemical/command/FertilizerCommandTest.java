package com.chemical.command;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.2: {@code /chemical fertilizer <substance>} text output.
 *
 * <p>The command itself needs a live server, but its pure line builder is
 * package-private and checked here: the grade, strength, crop and provenance
 * fields must be present, and the output must stay read-only information (no
 * synthesis/crafting guidance).</p>
 */
class FertilizerCommandTest
{
    @Test
    void ureaOutputShowsGradeStrengthAndCrops()
    {
        List<String> lines = ChemicalCommands.fertilizerLines(fertilizer("urea", "CH4N2O"));
        String text = String.join("\n", lines);
        assertTrue(text.contains("fertilizer urea formula=CH4N2O"), text);
        assertTrue(text.contains("grade=N_DOMINANT strength=5/5"), text);
        assertTrue(text.contains("total=46.65 wt%"), text);
        assertTrue(text.contains("crops=leafy vegetables"), text);
        assertTrue(text.contains("provenance=ESTIMATED"), text);
    }

    @Test
    void unknownSubstanceOutputIsExplicitlyUnknown()
    {
        List<String> lines = ChemicalCommands.fertilizerLines(fertilizer("v72_command_inert", "NaCl"));
        String text = String.join("\n", lines);
        assertTrue(text.contains("grade=NONE strength=0/5"), text);
        assertTrue(text.contains("crops=none"), text);
        assertTrue(text.contains("provenance=UNKNOWN"), text);
    }

    @Test
    void outputCarriesNoSynthesisGuidance()
    {
        String text = String.join("\n",
                ChemicalCommands.fertilizerLines(fertilizer("ammonium_nitrate", "NH4NO3")));
        assertTrue(text.contains("read-only, no synthesis guidance"), text);
        for (String forbidden : List.of("recipe", "craft", "reaction:"))
            assertFalse(text.toLowerCase().contains(forbidden),
                    "the fertilizer command must not print guidance: " + forbidden + " in " + text);
    }

    private static Substance fertilizer(String id, String formula)
    {
        return new Substance(id, formula, id, id, SubstanceState.SOLID, 0xFFFFFFFF,
                1.0, 100.0, 0.0, 100.0, Set.of());
    }
}
