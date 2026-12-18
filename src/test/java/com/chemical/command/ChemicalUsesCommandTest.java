package com.chemical.command;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.usecase.UseInference;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-04/V14-05 runtime end-to-end: the shipped substance catalog is loaded
 * into {@code SubstanceManager}, the real {@code /chemical uses} command and
 * its pure line builder call {@link UseInference}, and the new data-driven
 * categories plus the abstract fluoride rules are visible in the output.
 *
 * <p>The shipped fixture entries are read straight from the classpath
 * resources, so no Forge bootstrap is needed. The fluoride cases use small
 * registered test fixtures because the shipped substance data contains no
 * fluorine-bearing substance and this slice adds none.</p>
 */
class ChemicalUsesCommandTest
{
    private static final List<String> MESSAGES = new ArrayList<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;
    private final List<String> registered = new ArrayList<>();

    @BeforeAll
    static void loadShippedUseTableAndCommandTree()
    {
        UseInference.reload();
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @BeforeEach
    void clearMessages()
    {
        MESSAGES.clear();
    }

    @AfterEach
    void removeRegisteredSubstances()
    {
        for (String id : registered) SubstanceManager.remove(id);
        registered.clear();
        UseInference.clearCache();
    }

    @Test
    void runtimeUseTableDeclaresAllNewCategories()
    {
        UseInference.reload();
        assertTrue(UseInference.rules().size() >= 18,
                "expected at least 18 shipped rules, got " + UseInference.rules().size());
        List<String> declared = UseInference.declaredDomains();
        for (String useId : List.of("oxidizer", "electrolyte", "reagent", "material",
                "surfactant", "fluoride"))
            assertTrue(declared.contains(useId), "missing domain " + useId + " in " + declared);
    }

    @Test
    void shippedSubstancesReachNewCategoriesThroughTheUsesCommandBuilder()
    {
        record Case(String resource, String substanceId, String useId, String ruleId, String label)
        {
        }
        List<Case> cases = List.of(
                new Case("builtin.json", "hydrogen_peroxide", "oxidizer",
                        "oxidizer_oxidizing", "oxidizing agent"),
                new Case("p4_ions.json", "acetate", "electrolyte",
                        "electrolyte_ion", "electrolyte"),
                new Case("builtin.json", "hydrochloric_acid", "reagent",
                        "reagent_acid_base_flag", "reagent"),
                new Case("builtin.json", "sodium_chloride", "material",
                        "material_solid", "material"),
                new Case("p4_soap.json", "sodium_oleate", "surfactant",
                        "surfactant_soap", "surfactant"));
        for (Case test : cases)
        {
            Substance substance = registerShipped(test.resource(), test.substanceId());
            assertTrue(UseInference.infer(substance).hasUse(test.useId()),
                    test.substanceId() + " should infer " + test.useId());
            String text = String.join("\n", ChemicalCommands.usesLines(substance));
            String header = "  - " + test.useId() + " (ESTIMATED) rule=" + test.ruleId();
            assertTrue(text.contains(header), "missing " + header + " in:\n" + text);
            assertTrue(text.contains("      label=" + test.label()), "missing label in:\n" + text);
            assertTrue(text.contains("      description="
                    + UseInference.domain(test.useId()).orElseThrow().description()), text);
            assertTrue(text.contains("      source="), "missing rule source in:\n" + text);
        }
    }

    @Test
    void usesCommandRunsThroughTheRealCommandTreeForAShippedSubstance()
            throws CommandSyntaxException
    {
        registerShipped("p4_soap.json", "sodium_oleate");
        int result = execute("chemical uses sodium_oleate");
        assertEquals(1, result);
        String text = String.join("\n", MESSAGES);
        assertTrue(text.contains("uses sodium_oleate formula=C18H33NaO2"), text);
        assertTrue(text.contains("  - surfactant (ESTIMATED) rule=surfactant_soap"), text);
        assertTrue(text.contains("      label=surfactant"), text);
        assertTrue(text.contains("      description="
                + UseInference.domain("surfactant").orElseThrow().description()), text);
    }

    @Test
    void fluorideUseIsRecognizedAndExplainedWithoutSynthesisGuidance()
            throws CommandSyntaxException
    {
        Substance hf = registerFixture("v14_wire_hf", "HF", SubstanceState.LIQUID,
                Set.of("corrosive"));
        Substance naf = registerFixture("v14_wire_naf", "NaF", SubstanceState.SOLID, Set.of());

        UseInference.Uses hfUses = UseInference.infer(hf);
        assertTrue(hfUses.hasUse("fluoride"));
        assertEquals("fluoride_hydrogen_fluoride",
                hfUses.use("fluoride").orElseThrow().ruleId());

        int result = execute("chemical uses v14_wire_hf");
        assertEquals(1, result);
        String text = String.join("\n", MESSAGES);
        assertTrue(text.contains("  - fluoride (ESTIMATED) rule=fluoride_hydrogen_fluoride"), text);
        assertTrue(text.contains("      label=fluoride compound"), text);
        assertTrue(text.contains("hazard_ref=data/chemical/hazards/rules.json#hydrofluoric_acid"), text);
        assertTrue(text.contains("non-operational"), text);
        assertTrue(text.contains("no synthesis conditions"), text);
        assertFalse(text.toLowerCase().contains("recipe"),
                "fluoride output must not give a recipe:\n" + text);
        assertFalse(text.toLowerCase().contains("craft"),
                "fluoride output must not give crafting:\n" + text);

        UseInference.Uses nafUses = UseInference.infer(naf);
        assertEquals("fluoride_compound", nafUses.use("fluoride").orElseThrow().ruleId());
        String nafText = String.join("\n", ChemicalCommands.usesLines(naf));
        assertTrue(nafText.contains("  - fluoride (ESTIMATED) rule=fluoride_compound"), nafText);
        assertTrue(nafText.contains("abstract_uses="), nafText);
        assertTrue(nafText.contains("hazard_ref=data/chemical/hazards/rules.json#fluoride_salt"),
                nafText);
        assertTrue(nafText.contains("label=fluoride compound"), nafText);
        assertTrue(nafText.contains("non-operational"), nafText);
        assertFalse(nafText.toLowerCase().contains("recipe"), nafText);
        assertFalse(nafText.toLowerCase().contains("craft"), nafText);
    }

    @Test
    void jeiStyleUseLineUsesDataDrivenLabelsForNewCategories()
    {
        Substance hydrogenPeroxide = registerShipped("builtin.json", "hydrogen_peroxide");
        Substance sodiumOleate = registerShipped("p4_soap.json", "sodium_oleate");
        Substance hf = registerFixture("v14_wire_line_hf", "HF", SubstanceState.LIQUID, Set.of());
        assertTrue(UseInference.infer(hydrogenPeroxide).labelSummaryLine()
                .contains("oxidizer/oxidizing agent (estimated)"));
        assertTrue(UseInference.infer(sodiumOleate).labelSummaryLine()
                .contains("surfactant (estimated)"));
        assertTrue(UseInference.infer(hf).labelSummaryLine()
                .contains("fluoride/fluoride compound (estimated)"));
    }

    private Substance registerShipped(String resource, String id)
    {
        JsonElement root = readResource("data/chemical/substances/" + resource);
        JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray("substances");
        for (JsonElement element : array)
        {
            JsonObject entry = element.getAsJsonObject();
            if (!id.equals(entry.get("id").getAsString())) continue;
            // Another test may already have the shipped catalog registered; never
            // take ownership of (and later remove) its entries.
            if (SubstanceManager.get(id).isPresent())
                return SubstanceManager.get(id).orElseThrow();
            Substance substance = SubstanceManager.parseSubstance(entry);
            SubstanceManager.register(substance,
                    DataSpeciesCatalog.parseExtras(entry, substance.formula()));
            registered.add(id);
            return substance;
        }
        throw new AssertionError("shipped substance '" + id + "' not found in " + resource);
    }

    private Substance registerFixture(String id, String formula, SubstanceState state,
                                      Set<String> flags)
    {
        Substance substance = new Substance(id, formula, id, id, state, 0xFFFFFFFF,
                1.0, 100.0, 0.0, 100.0, flags);
        SubstanceManager.register(substance);
        registered.add(id);
        return substance;
    }

    private static JsonElement readResource(String resource)
    {
        try (InputStream stream = ChemicalUsesCommandTest.class.getClassLoader()
                .getResourceAsStream(resource))
        {
            assertNotNull(stream, "missing classpath resource " + resource);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + resource, e);
        }
    }

    private static int execute(String command) throws CommandSyntaxException
    {
        return dispatcher.execute(command, consoleSource(2));
    }

    private static CommandSourceStack consoleSource(int permission)
    {
        CommandSource source = new CommandSource()
        {
            @Override
            public void sendSystemMessage(Component component)
            {
                MESSAGES.add(component.getString());
            }

            @Override
            public boolean acceptsSuccess()
            {
                return true;
            }

            @Override
            public boolean acceptsFailure()
            {
                return true;
            }

            @Override
            public boolean shouldInformAdmins()
            {
                return false;
            }
        };
        return new CommandSourceStack(source, Vec3.ZERO, Vec2.ZERO, null,
                permission, "console", Component.literal("console"), null, null);
    }
}
