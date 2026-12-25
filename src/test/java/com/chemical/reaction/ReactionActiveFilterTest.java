package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.command.ChemicalCommands;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.content.ContentAvailability;
import com.chemical.content.ContentControlPlane;
import com.chemical.content.ContentOwnership;
import com.chemical.content.ContentPackRuntime;
import com.chemical.content.ReactionActiveFilter;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.reaction.route.RouteChainRegistry;
import com.chemical.reaction.sandbox.VesselSandboxRunner;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-3 internal reaction/sandbox active-filter slice. The test-only switch
 * hides official reactions from the active catalog by provider ownership,
 * keeps the seven platform operations and the two pseudo reactions active,
 * gates every sandbox entry point, and hides the official template/chain
 * catalogs and command surfaces. The raw tables, ownership query, control
 * plane and old NBT stay intact, and turning the switch off restores the
 * baseline 147 reactions / 20 sandbox templates / 40 templates / 3 chains.
 */
class ReactionActiveFilterTest
{
    private static final Set<String> OWNED_SUBSTANCES = new LinkedHashSet<>();
    private static final Set<String> PLATFORM_REACTIONS = Set.of(
            "recrystallise", "dissolve", "cool_crystallize", "distill_operation",
            "filter_mixture", "extract_layers", "copper_refining",
            "dry_contents", "evaporate_water");
    private static CommandDispatcher<CommandSourceStack> dispatcher;
    private ReactionRegistry.Snapshot reactionsBefore;

    @BeforeAll
    static void registerShippedSubstances() throws IOException
    {
        for (Path file : jsonFiles(dataChemical().resolve("substances")))
        {
            for (JsonElement element : entries(file, "substances"))
            {
                JsonObject object = element.getAsJsonObject();
                Substance substance = SubstanceManager.parseSubstance(object);
                SpeciesExtras extras = DataSpeciesCatalog.parseExtras(object, substance.formula());
                if (SubstanceManager.get(substance.id()).isEmpty()) OWNED_SUBSTANCES.add(substance.id());
                SubstanceManager.register(substance, extras);
            }
        }
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @AfterAll
    static void unregisterShippedSubstances()
    {
        for (String id : OWNED_SUBSTANCES) SubstanceManager.remove(id);
        OWNED_SUBSTANCES.clear();
    }

    @BeforeEach
    void loadBundledData() throws IOException
    {
        ReactionActiveFilter.setOfficialFilterEnabledForTests(false);
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
        reactionsBefore = ReactionRegistry.snapshot();
        for (String id : reactionsBefore.reactions().keySet()) ReactionRegistry.remove(id);
        assertEquals(147, ReactionRegistry.loadDirectory(dataChemical().resolve("reactions")));
        ReactionTemplateRegistry.reload();
        RouteChainRegistry.reload();
    }

    @AfterEach
    void restore()
    {
        ReactionActiveFilter.setOfficialFilterEnabledForTests(false);
        if (reactionsBefore != null) ReactionRegistry.restore(reactionsBefore);
        ReactionTemplateRegistry.reload();
        RouteChainRegistry.reload();
        ContentPackRuntime.setControlPlane(ContentControlPlane.defaults());
    }

    @Test
    void defaultStateKeeps147Reactions20SandboxTemplates40TemplatesAnd3Chains() throws IOException
    {
        assertFalse(ReactionActiveFilter.isOfficialFilterEnabledForTests(),
                "the internal filter is off by default");
        assertEquals(20, ReactionRegistry.reactionFiles(dataChemical().resolve("reactions")).size());
        assertEquals(147, ReactionRegistry.all().size());
        assertEquals(147, ReactionRegistry.snapshot().reactions().size());
        assertEquals(40, ReactionTemplateRegistry.all().size());
        assertEquals(20, VesselSandboxRunner.templates().size());
        assertEquals(3, RouteChainRegistry.count());

        for (String id : PLATFORM_REACTIONS)
        {
            assertTrue(ReactionRegistry.get(id).isPresent(), id);
            assertTrue(ReactionRegistry.isPlatformOperationOrPseudo(id), id);
        }
        assertTrue(ReactionRegistry.get("esterification").isPresent());
        assertTrue(ReactionRegistry.get("bleach_acid_chlorine").isPresent());

        ContentAvailability.Status status =
                ContentAvailability.status(ContentOwnership.Kind.REACTION, "esterification");
        assertEquals(ContentOwnership.Provider.OFFICIAL, status.provider());
        assertTrue(status.present());
        assertTrue(status.enabled());
        assertTrue(status.available());
        assertEquals(147, ContentOwnership.officialIds(ContentOwnership.Kind.REACTION).size());
    }

    @Test
    void internalFilterHidesOfficialActiveReactionsButKeepsPlatformOperationsAndPseudoReactions()
    {
        ReactionActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(ReactionActiveFilter.isOfficialFilterEnabledForTests());

        Set<String> active = new LinkedHashSet<>();
        for (Reaction reaction : ReactionRegistry.all()) active.add(reaction.id());
        assertEquals(PLATFORM_REACTIONS, active,
                "only the seven platform operations and the two pseudo reactions stay active");
        assertEquals(9, ReactionRegistry.all().size());
        assertTrue(ReactionRegistry.get("esterification").isEmpty());
        assertTrue(ReactionRegistry.get("bleach_acid_chlorine").isEmpty());
        assertTrue(ReactionRegistry.reactionsProducing("ethanol").isEmpty(),
                "no hidden authored reaction may be listed as a producer");
        assertTrue(ReactionRegistry.reactionsConsuming("ethanol").isEmpty());
        for (Reaction reaction : ReactionRegistry.candidatesFor(Set.of("water")))
            assertTrue(ReactionRegistry.isPlatformOperationOrPseudo(reaction.id()),
                    "unexpected candidate " + reaction.id());

        ContentAvailability.Status hidden =
                ContentAvailability.status(ContentOwnership.Kind.REACTION, "esterification");
        assertEquals(ContentOwnership.Provider.OFFICIAL, hidden.provider(),
                "ownership is not changed by the active filter");
        assertFalse(hidden.present(), "the active view reflects the internal filter");
        assertTrue(hidden.enabled(), "the user control plane is unchanged");
        assertFalse(hidden.available());

        for (String id : PLATFORM_REACTIONS)
        {
            ContentAvailability.Status status =
                    ContentAvailability.status(ContentOwnership.Kind.REACTION, id);
            assertTrue(status.present(), id);
            assertTrue(status.available(), id);
        }
        assertEquals(147, ContentOwnership.officialIds(ContentOwnership.Kind.REACTION).size());
        assertTrue(ContentOwnership.providers(ContentOwnership.Kind.REACTION).keySet()
                .containsAll(ContentOwnership.officialIds(ContentOwnership.Kind.REACTION)),
                "ownership still lists all 147 official reactions after the active filter");

        assertTrue(ReactionTemplateRegistry.all().isEmpty());
        assertTrue(ReactionTemplateRegistry.find("tpl_hydrolysis").isEmpty());
        assertTrue(ReactionTemplateRegistry.producing("ethanol").isEmpty());
        assertEquals(0, RouteChainRegistry.count());
        assertTrue(RouteChainRegistry.all().isEmpty());
        assertTrue(RouteChainRegistry.find("chain_ethyl_acetate_to_ethane").isEmpty());
        assertTrue(RouteChainRegistry.forTarget("ethane").isEmpty());
        assertTrue(RouteChainRegistry.containing("ethanol").isEmpty());

        ReactionActiveFilter.setOfficialFilterEnabledForTests(false);
        assertFalse(ReactionActiveFilter.isOfficialFilterEnabledForTests());
        assertEquals(147, ReactionRegistry.all().size());
        assertEquals(40, ReactionTemplateRegistry.all().size());
        assertEquals(3, RouteChainRegistry.count());
        assertTrue(ReactionRegistry.get("esterification").isPresent());
        ContentAvailability.Status restored =
                ContentAvailability.status(ContentOwnership.Kind.REACTION, "esterification");
        assertTrue(restored.present());
        assertTrue(restored.available());
    }

    @Test
    void internalFilterHidesOnlyOfficialReactionsAndKeepsExternalReactionsActive()
    {
        ReactionActiveFilter.setOfficialFilterEnabledForTests(true);
        Reaction external = ReactionRegistry.parse(JsonParser.parseString("""
                {"id":"p3b3_external_kinetic","name_en":"External","name_zh":"External",
                 "op":"none","kinetics":{"solver":"ode","rate_constant_per_s":0.01}}
                """).getAsJsonObject());
        assertNotNull(external);
        ReactionRegistry.register(external);

        assertTrue(ReactionRegistry.get("p3b3_external_kinetic").isPresent());
        assertEquals(ContentOwnership.Provider.EXTERNAL,
                ContentOwnership.provider(ContentOwnership.Kind.REACTION, "p3b3_external_kinetic"));
        assertEquals(10, ReactionRegistry.all().size());
        ContentAvailability.Status status = ContentAvailability.status(
                ContentOwnership.Kind.REACTION, "p3b3_external_kinetic");
        assertTrue(status.present());
        assertTrue(status.available());
    }

    @Test
    void sandboxFilterGatesTemplatesAndEveryRunPathButLeavesTheContainerUntouched()
    {
        assertTrue(VesselSandboxRunner.isAvailable());
        assertEquals(20, VesselSandboxRunner.templates().size());
        assertTrue(VesselSandboxRunner.findTemplate("p4_strong_acid_base_water").isPresent());

        SimpleChemicalContainer open = acidBaseContainer();
        assertTrue(VesselSandboxRunner.stepOnce(open).extentTotal() > 0.0,
                "the default sandbox must still convert acid and base");

        ReactionActiveFilter.setOfficialFilterEnabledForTests(true);
        assertFalse(VesselSandboxRunner.isAvailable());
        assertTrue(VesselSandboxRunner.templates().isEmpty());
        assertTrue(VesselSandboxRunner.findTemplate("p4_strong_acid_base_water").isEmpty());

        SimpleChemicalContainer filtered = acidBaseContainer();
        double massBefore = filtered.getTotalMass();
        VesselSandboxRunner.Result step = VesselSandboxRunner.stepOnce(filtered);
        assertEquals(0, step.steps());
        assertEquals(0.0, step.extentTotal());
        assertTrue(step.producedGrams().isEmpty());
        assertTrue(step.consumedGrams().isEmpty());
        assertTrue(step.diagnostics().stream().anyMatch(diagnostic -> diagnostic.contains("filtered")),
                "diagnostics=" + step.diagnostics());
        assertEquals(massBefore, filtered.getTotalMass(), 1e-12);
        assertEquals(0.1008, filtered.getMass("hydrogen_ion"), 1e-12);

        VesselSandboxRunner.Result run = VesselSandboxRunner.run(filtered, 2);
        assertEquals(0, run.steps());
        assertEquals(massBefore, filtered.getTotalMass(), 1e-12);
        assertEquals(0.1008, filtered.getMass("hydrogen_ion"), 1e-12);

        ReactionActiveFilter.setOfficialFilterEnabledForTests(false);
        assertTrue(VesselSandboxRunner.isAvailable());
        assertEquals(20, VesselSandboxRunner.templates().size());
        assertTrue(VesselSandboxRunner.stepOnce(acidBaseContainer()).extentTotal() > 0.0);
    }

    @Test
    void reactionEngineSandboxFallbackDoesNotTriggerWhileFiltered() throws IOException
    {
        SimpleChemicalContainer open = acidBaseContainer();
        ReactionEngine engine = new ReactionEngine(sandboxHost(open));
        for (int i = 0; i < 20; i++) engine.tick();
        assertTrue(open.getMass("hydrogen_ion") < 0.1008,
                "the sandbox fallback runs when the filter is off; contents=" + open.getContents());

        ReactionActiveFilter.setOfficialFilterEnabledForTests(true);
        SimpleChemicalContainer filtered = acidBaseContainer();
        double massBefore = filtered.getTotalMass();
        ReactionEngine filteredEngine = new ReactionEngine(sandboxHost(filtered));
        for (int i = 0; i < 20; i++) filteredEngine.tick();
        assertEquals(0.1008, filtered.getMass("hydrogen_ion"), 1e-12);
        assertEquals(massBefore, filtered.getTotalMass(), 1e-12);
        assertNull(filteredEngine.getActiveReaction(),
                "the engine fallback must not run a filtered official sandbox");

        String source = Files.readString(mainSource("com/chemical/reaction/ReactionEngine.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("!host.sandboxEnabled() || !VesselSandboxRunner.isAvailable()"),
                "the engine must check the sandbox gate before calling stepOnce");
    }

    @Test
    void commandsDoNotLeakOfficialReactionTemplateOrChainCatalogWhileFiltered()
    {
        assertTrue(joined(execute("chemical dump reaction esterification"))
                .contains("reaction esterification"));
        assertTrue(joined(execute("chemical chains")).contains("route chains: 3"));

        ReactionActiveFilter.setOfficialFilterEnabledForTests(true);
        String dump = joined(execute("chemical dump reaction esterification"));
        assertTrue(dump.contains("unknown reaction: esterification"), dump);
        assertTrue(joined(execute("chemical dump reaction dissolve")).contains("reaction dissolve op=dissolve"),
                "platform operations stay inspectable");
        String feasibility = joined(execute("chemical feasibility esterification"));
        assertTrue(feasibility.contains("unknown reaction: esterification"), feasibility);

        String chains = joined(execute("chemical chains"));
        assertTrue(chains.contains("route chains: 0"), chains);
        assertFalse(chains.contains("chain_ethyl_acetate_to_ethane"), chains);

        String propose = joined(execute("chemical propose ethyl_acetate"));
        assertFalse(propose.contains("tpl_esterification"), propose);
        assertTrue(propose.contains("0 authored reaction(s)"), propose);

        String routeSearch = joined(execute("chemical route search ethyl_acetate"));
        assertFalse(routeSearch.contains("esterification"), routeSearch);
        String routes = joined(execute("chemical routes ethyl_acetate"));
        assertFalse(routes.contains("esterification"), routes);

        ReactionActiveFilter.setOfficialFilterEnabledForTests(false);
        assertTrue(joined(execute("chemical dump reaction esterification"))
                .contains("reaction esterification"));
        assertTrue(joined(execute("chemical chains")).contains("chain_ethyl_acetate_to_ethane"));
    }

    // --------------------------------------------------------------- helpers ----

    private static SimpleChemicalContainer acidBaseContainer()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(500);
        assertEquals(0.0, container.insert("hydrogen_ion", 0.1008), 1e-12);
        assertEquals(0.0, container.insert("hydroxide", 1.7007), 1e-12);
        return container;
    }

    private static ReactionEngine.Host sandboxHost(SimpleChemicalContainer container)
    {
        return new ReactionEngine.Host()
        {
            @Override
            public IChemicalContainer getContainer()
            {
                return container;
            }

            @Override
            public Level getLevel()
            {
                return null;
            }

            @Override
            public BlockPos getBlockPos()
            {
                return BlockPos.ZERO;
            }

            @Override
            public boolean supports(String flag)
            {
                return false;
            }

            @Override
            public boolean isHeated()
            {
                return false;
            }

            @Override
            public boolean isStirring()
            {
                return false;
            }

            @Override
            public boolean sandboxEnabled()
            {
                return true;
            }
        };
    }

    private static List<String> execute(String command)
    {
        List<String> messages = new ArrayList<>();
        try
        {
            dispatcher.execute(command, consoleSource(messages));
        }
        catch (Exception e)
        {
            throw new AssertionError("command failed: /" + command, e);
        }
        return messages;
    }

    private static String joined(List<String> messages)
    {
        return String.join("\n", messages);
    }

    /** A console/RCON-like source: permission 2, no player, no level, no server. */
    private static CommandSourceStack consoleSource(List<String> messages)
    {
        CommandSource source = new CommandSource()
        {
            @Override
            public void sendSystemMessage(Component component)
            {
                messages.add(component.getString());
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
                2, "console", Component.literal("console"), null, null);
    }

    private static Path mainSource(String relative)
    {
        Path direct = Path.of("src", "main", "java", relative);
        if (Files.isRegularFile(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/java").resolve(relative);
            if (Files.isRegularFile(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate " + relative + " from "
                + Path.of("").toAbsolutePath());
    }

    private static List<Path> jsonFiles(Path directory) throws IOException
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static Iterable<JsonElement> entries(Path file, String arrayKey) throws IOException
    {
        JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        return root.isJsonArray() ? root.getAsJsonArray()
                : root.getAsJsonObject().getAsJsonArray(arrayKey);
    }

    private static Path dataChemical()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from " + Path.of("").toAbsolutePath());
    }
}
