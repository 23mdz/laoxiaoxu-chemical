package com.chemical.core.species;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.FormulaParser;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.sandbox.Atom;
import com.chemical.core.sandbox.Bond;
import com.chemical.core.sandbox.CanonicalStructure;
import com.chemical.core.sandbox.MolecularGraph;
import com.chemical.core.sandbox.SpeciesGraphAdapter;
import com.chemical.core.sandbox.SpeciesStructureIndex;
import com.chemical.core.sandbox.ValenceChecker;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.6-2b: real organic structure/functional-group data.
 *
 * <p>Checks the authored {@code structure}/{@code functional_groups} JSON in
 * {@code data/chemical/substances} against the formulas, the sandbox
 * canonicalization (stable keys, Kekule-insensitive aromatic rings) and the
 * isomer requirement: same formula must not mean the same canonical key.</p>
 */
class OrganicStructureDataTest
{
    /** Substances the P3.6 structure data must cover. */
    private static final Map<String, Set<String>> REQUIRED = requiredGroups();

    private static DataSpeciesCatalog sharedCatalog;

    private static Map<String, Set<String>> requiredGroups()
    {
        Map<String, Set<String>> required = new LinkedHashMap<>();
        required.put("benzene", Set.of("aromatic"));
        required.put("toluene", Set.of("aromatic", "methyl"));
        required.put("phenol", Set.of("aromatic", "hydroxyl"));
        required.put("nitrobenzene", Set.of("aromatic", "nitro"));
        required.put("chlorobenzene", Set.of("aromatic", "halo"));
        required.put("benzoic_acid", Set.of("aromatic", "carboxyl"));
        required.put("benzaldehyde", Set.of("aromatic", "carbonyl", "aldehyde"));
        required.put("aniline", Set.of("aromatic", "amine"));
        required.put("styrene", Set.of("aromatic", "alkene"));
        required.put("ethylbenzene", Set.of("aromatic", "alkyl"));
        required.put("xylene", Set.of("aromatic", "methyl"));
        required.put("ethanol", Set.of("hydroxyl"));
        required.put("ethene", Set.of("alkene"));
        required.put("ethyne", Set.of("alkyne"));
        required.put("acetic_acid", Set.of("carboxyl", "methyl"));
        required.put("ethyl_acetate", Set.of("ester", "methyl"));
        required.put("acetone", Set.of("ketone", "methyl"));
        required.put("acetaldehyde", Set.of("carbonyl", "aldehyde"));
        required.put("glycine", Set.of("amine", "carboxyl"));
        required.put("salicylic_acid", Set.of("aromatic", "hydroxyl", "carboxyl"));
        required.put("acetylsalicylic_acid", Set.of("aromatic", "carboxyl", "ester"));
        required.put("glucose", Set.of("hydroxyl", "carbonyl", "aldehyde"));
        required.put("fructose", Set.of("hydroxyl", "carbonyl", "ketone"));
        required.put("polyethylene", Set.of("polymer"));
        return required;
    }

    // ------------------------------------------------------------------
    // real data loading (same convention as SpeciesJsonDataTest)
    // ------------------------------------------------------------------

    private static Path dataDir()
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

    private static List<Path> jsonFiles(Path directory)
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list " + directory, e);
        }
    }

    private static JsonArray entries(Path file)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            return root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static synchronized DataSpeciesCatalog catalog()
    {
        if (sharedCatalog != null) return sharedCatalog;
        List<Substance> substances = new ArrayList<>();
        Map<String, SpeciesExtras> extras = new LinkedHashMap<>();
        Path dir = dataDir().resolve("substances");
        for (Path file : jsonFiles(dir))
        {
            for (JsonElement element : entries(file))
            {
                JsonObject object = element.getAsJsonObject();
                Substance substance = SubstanceManager.parseSubstance(object);
                substances.add(substance);
                extras.put(substance.id(), DataSpeciesCatalog.parseExtras(object, substance.formula()));
            }
        }
        sharedCatalog = DataSpeciesCatalog.of(substances, extras);
        return sharedCatalog;
    }

    private static List<String> authoredStructureIds()
    {
        List<String> ids = new ArrayList<>();
        for (SpeciesId id : catalog().ids())
            if (catalog().require(id).graph().isPresent()) ids.add(id.value());
        return ids;
    }

    private static MolecularGraph sandboxGraph(String id)
    {
        SpeciesDescriptor descriptor = catalog().require(new SpeciesId(id));
        return SpeciesGraphAdapter.fromSpecies(descriptor.graph().orElseThrow(
                () -> new IllegalStateException(id + " has no structure")));
    }

    private static Set<String> groupNames(SpeciesDescriptor descriptor)
    {
        Set<String> names = new LinkedHashSet<>();
        descriptor.functionalGroups().forEach(group -> names.add(group.name()));
        return names;
    }

    // ------------------------------------------------------------------
    // required coverage
    // ------------------------------------------------------------------

    @Test
    void coveredOrganicSpeciesDeclareStructuresAndFunctionalGroups()
    {
        DataSpeciesCatalog catalog = catalog();
        for (Map.Entry<String, Set<String>> required : REQUIRED.entrySet())
        {
            String id = required.getKey();
            SpeciesDescriptor descriptor = catalog.require(new SpeciesId(id));
            Set<String> groups = groupNames(descriptor);
            assertTrue(groups.containsAll(required.getValue()),
                    id + " functional_groups " + groups + " must contain " + required.getValue());
            if (id.equals("polyethylene"))
            {
                assertTrue(descriptor.graph().isEmpty(),
                        "polyethylene is a polymer: its C2H4 repeat unit must not be authored as a "
                                + "finite molecule (it would be indistinguishable from ethene)");
            }
            else
            {
                assertTrue(descriptor.graph().isPresent(), id + " must declare a structure");
            }
        }
        assertEquals(25, authoredStructureIds().size(),
                "P3.6 authors 25 molecule structures (the polymer is marked by functional_groups only)");
    }

    // ------------------------------------------------------------------
    // structure <-> formula <-> molar mass
    // ------------------------------------------------------------------

    @Test
    void authoredStructuresMatchFormulaAtomCountsAndMolarMass()
    {
        DataSpeciesCatalog catalog = catalog();
        int checked = 0;
        for (SpeciesId id : catalog.ids())
        {
            SpeciesDescriptor descriptor = catalog.require(id);
            if (descriptor.graph().isEmpty()) continue;
            checked++;
            Map<String, Integer> fromGraph = new TreeMap<>();
            for (SpeciesApi.Atom atom : descriptor.graph().orElseThrow().atoms())
                fromGraph.merge(atom.element(), 1, Integer::sum);
            Map<String, Integer> fromFormula = new TreeMap<>(FormulaParser.parse(descriptor.formula()).elements());
            assertEquals(fromFormula, fromGraph, "structure/formula mismatch for " + id);

            Substance substance = catalog.substance(id.value()).orElseThrow();
            double graphMass = sandboxGraph(id.value()).molarMass();
            assertEquals(substance.molarMass(), graphMass, 0.1,
                    "structure molar mass must match the declared molar_mass for " + id);
        }
        assertEquals(25, checked, "every P3.6 molecule structure must be checked");
    }

    @Test
    void authoredStructuresPassSandboxValenceAndConnectivityGate()
    {
        for (String id : authoredStructureIds())
        {
            MolecularGraph graph = sandboxGraph(id);
            assertEquals(1, graph.components().size(), id + " structure must be one connected molecule");
            ValenceChecker.Report report = ValenceChecker.check(graph);
            assertTrue(report.valid(), id + " valence violations: " + report.violations());
        }
    }

    // ------------------------------------------------------------------
    // canonical structure keys
    // ------------------------------------------------------------------

    @Test
    void canonicalKeysAreStableAndKekuleInsensitive()
    {
        for (String id : authoredStructureIds())
        {
            MolecularGraph graph = sandboxGraph(id);
            String key = CanonicalStructure.of(graph).key();
            MolecularGraph reordered = permute(graph, reversedOrder(graph.atomCount()));
            assertEquals(key, CanonicalStructure.of(reordered).key(),
                    id + " canonical key must not depend on atom order");
        }

        String benzeneKey = CanonicalStructure.of(sandboxGraph("benzene")).key();

        // same molecule authored with implicit hydrogens instead of explicit H atoms
        MolecularGraph implicit = MolecularGraph.builder()
                .atom("C", 0, 1).atom("C", 0, 1).atom("C", 0, 1)
                .atom("C", 0, 1).atom("C", 0, 1).atom("C", 0, 1)
                .bond(0, 1, 2).bond(1, 2, 1).bond(2, 3, 2).bond(3, 4, 1).bond(4, 5, 2).bond(5, 0, 1)
                .build();
        assertEquals(benzeneKey, CanonicalStructure.of(implicit).key(),
                "explicit/implicit hydrogen authoring must give the same canonical key");

        // the other Kekule resonance form of benzene must canonicalize identically
        MolecularGraph flipped = MolecularGraph.builder()
                .atom("C").atom("C").atom("C").atom("C").atom("C").atom("C")
                .atom("H").atom("H").atom("H").atom("H").atom("H").atom("H")
                .bond(0, 1, 1).bond(1, 2, 2).bond(2, 3, 1).bond(3, 4, 2).bond(4, 5, 1).bond(5, 0, 2)
                .bond(0, 6, 1).bond(1, 7, 1).bond(2, 8, 1).bond(3, 9, 1).bond(4, 10, 1).bond(5, 11, 1)
                .build();
        assertEquals(benzeneKey, CanonicalStructure.of(flipped).key(),
                "both Kekule resonance forms must share one canonical key");
    }

    @Test
    void sameFormulaIsomersHaveDifferentCanonicalKeys()
    {
        assertIsomerPair("glucose", "fructose", "C6H12O6");
        assertIsomerPair("xylene", "ethylbenzene", "C8H10");

        DataSpeciesCatalog catalog = catalog();
        List<String> authored = authoredStructureIds();
        SpeciesStructureIndex index = SpeciesStructureIndex.of(catalog);
        assertEquals(authored.size(), index.size(),
                "two authored structures must never share a canonical key");
        assertEquals(catalog.size() - authored.size(), index.skipped(),
                "only species without a structure are skipped by the index");
        for (String id : authored)
        {
            SpeciesDescriptor found = index.find(sandboxGraph(id)).orElseThrow(
                    () -> new IllegalStateException("canonical key of " + id + " is not indexed"));
            assertEquals(id, found.id().value(), "structure of " + id + " maps to another species");
        }
    }

    private static void assertIsomerPair(String first, String second, String formula)
    {
        SpeciesDescriptor left = catalog().require(new SpeciesId(first));
        SpeciesDescriptor right = catalog().require(new SpeciesId(second));
        assertEquals(formula, left.formula());
        assertEquals(left.formula(), right.formula(), "isomer pair must share a formula");
        assertTrue(left.graph().isPresent(), first + " needs a structure");
        assertTrue(right.graph().isPresent(), second + " needs a structure");
        String leftKey = CanonicalStructure.of(sandboxGraph(first)).key();
        String rightKey = CanonicalStructure.of(sandboxGraph(second)).key();
        assertFalse(leftKey.equals(rightKey),
                first + " and " + second + " must have different canonical keys (same formula, "
                        + "different structure)");
    }

    // ------------------------------------------------------------------
    // aromatic rings must use the documented Kekule convention
    // ------------------------------------------------------------------

    @Test
    void aromaticRingsAreAuthoredAsAlternatingKekuleBonds()
    {
        DataSpeciesCatalog catalog = catalog();
        int aromaticSpecies = 0;
        for (SpeciesId id : catalog.ids())
        {
            SpeciesDescriptor descriptor = catalog.require(id);
            if (!groupNames(descriptor).contains("aromatic")) continue;
            assertTrue(descriptor.graph().isPresent(), id + " is tagged aromatic but has no structure");
            aromaticSpecies++;
            SpeciesApi.MolecularGraph graph = descriptor.graph().orElseThrow();
            Map<Long, Integer> orders = bondOrders(graph);
            List<int[]> cycles = sixCarbonCycles(graph, orders);
            assertFalse(cycles.isEmpty(), id + " is tagged aromatic but declares no six-carbon ring");
            for (int[] cycle : cycles)
            {
                int doubles = 0;
                for (int i = 0; i < 6; i++)
                {
                    Integer order = orders.get(pairKey(cycle[i], cycle[(i + 1) % 6]));
                    assertTrue(order != null && (order == 1 || order == 2),
                            id + " aromatic ring must use Kekule order 1/2 bonds, got " + order);
                    if (order == 2) doubles++;
                }
                assertEquals(3, doubles, id + " aromatic ring needs exactly three double bonds");
                for (int i = 0; i < 6; i++)
                {
                    int current = orders.get(pairKey(cycle[i], cycle[(i + 1) % 6]));
                    int next = orders.get(pairKey(cycle[(i + 1) % 6], cycle[(i + 2) % 6]));
                    assertFalse(current == 2 && next == 2,
                            id + " aromatic ring must not have adjacent double bonds");
                }
            }
        }
        assertTrue(aromaticSpecies >= 13, "expected the authored aromatic data set, got " + aromaticSpecies);
    }

    private static Map<Long, Integer> bondOrders(SpeciesApi.MolecularGraph graph)
    {
        Map<Long, Integer> orders = new LinkedHashMap<>();
        for (SpeciesApi.Bond bond : graph.bonds())
            orders.put(pairKey(bond.first(), bond.second()), bond.order());
        return orders;
    }

    private static List<int[]> sixCarbonCycles(SpeciesApi.MolecularGraph graph, Map<Long, Integer> orders)
    {
        List<SpeciesApi.Atom> atoms = graph.atoms();
        List<List<Integer>> adjacency = new ArrayList<>();
        for (int i = 0; i < atoms.size(); i++) adjacency.add(new ArrayList<>());
        for (SpeciesApi.Bond bond : graph.bonds())
        {
            if (!atoms.get(bond.first()).element().equals("C")
                    || !atoms.get(bond.second()).element().equals("C")) continue;
            adjacency.get(bond.first()).add(bond.second());
            adjacency.get(bond.second()).add(bond.first());
        }
        List<int[]> cycles = new ArrayList<>();
        int[] path = new int[6];
        for (int start = 0; start < atoms.size(); start++)
        {
            if (!atoms.get(start).element().equals("C")) continue;
            boolean[] visited = new boolean[atoms.size()];
            visited[start] = true;
            path[0] = start;
            collectCycles(start, adjacency, path, 1, visited, orders, cycles);
        }
        return cycles;
    }

    private static void collectCycles(int start,
                                      List<List<Integer>> adjacency,
                                      int[] path,
                                      int depth,
                                      boolean[] visited,
                                      Map<Long, Integer> orders,
                                      List<int[]> cycles)
    {
        if (depth == 6)
        {
            if (!orders.containsKey(pairKey(path[5], start))) return;
            cycles.add(path.clone());
            return;
        }
        for (int next : adjacency.get(path[depth - 1]))
        {
            if (next == start || visited[next]) continue;
            visited[next] = true;
            path[depth] = next;
            collectCycles(start, adjacency, path, depth + 1, visited, orders, cycles);
            visited[next] = false;
        }
    }

    private static long pairKey(int first, int second)
    {
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        return ((long) low << 32) | (high & 0xFFFFFFFFL);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static int[] reversedOrder(int count)
    {
        int[] order = new int[count];
        for (int i = 0; i < count; i++) order[i] = count - 1 - i;
        return order;
    }

    /** new index i receives old atom order[i]. */
    private static MolecularGraph permute(MolecularGraph graph, int[] order)
    {
        int[] inverse = new int[order.length];
        for (int newIndex = 0; newIndex < order.length; newIndex++) inverse[order[newIndex]] = newIndex;
        List<Atom> atoms = new ArrayList<>();
        for (int oldIndex : order) atoms.add(graph.atom(oldIndex));
        List<Bond> bonds = new ArrayList<>();
        for (Bond bond : graph.bonds())
            bonds.add(new Bond(inverse[bond.first()], inverse[bond.second()], bond.order()));
        return new MolecularGraph(atoms, bonds);
    }
}
