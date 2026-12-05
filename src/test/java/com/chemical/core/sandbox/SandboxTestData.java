package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi;
import com.chemical.core.species.SpeciesApi.FunctionalGroup;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesCatalog;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Shared structures, catalog fixtures and helpers for the P3.6 sandbox tests.
 * All graphs are authored explicitly here (no dependency on Minecraft data
 * loading) but mirror the P3 species JSON conventions: rings use Kekule bond
 * orders, implicit hydrogens are allowed, explicit-H authoring is used where
 * the normalization path is tested.
 */
final class SandboxTestData
{
    private SandboxTestData()
    {
    }

    // ------------------------------------------------------------------
    // Graph fixtures
    // ------------------------------------------------------------------

    static List<Bond> ringBonds()
    {
        return new ArrayList<>(List.of(
                new Bond(0, 1, 2),
                new Bond(1, 2, 1),
                new Bond(2, 3, 2),
                new Bond(3, 4, 1),
                new Bond(4, 5, 2),
                new Bond(5, 0, 1)));
    }

    static MolecularGraph benzene()
    {
        List<Atom> atoms = new ArrayList<>();
        for (int i = 0; i < 6; i++) atoms.add(Atom.of("C", 0, 1));
        return new MolecularGraph(atoms, ringBonds());
    }

    static MolecularGraph benzeneExplicitHydrogens()
    {
        List<Atom> atoms = new ArrayList<>();
        for (int i = 0; i < 6; i++) atoms.add(Atom.of("C"));
        for (int i = 0; i < 6; i++) atoms.add(Atom.of("H"));
        List<Bond> bonds = ringBonds();
        for (int i = 0; i < 6; i++) bonds.add(new Bond(i, 6 + i, 1));
        return new MolecularGraph(atoms, bonds);
    }

    static MolecularGraph cyclohexane()
    {
        List<Atom> atoms = new ArrayList<>();
        for (int i = 0; i < 6; i++) atoms.add(Atom.of("C", 0, 2));
        List<Bond> bonds = new ArrayList<>();
        for (int i = 0; i < 6; i++) bonds.add(new Bond(i, (i + 1) % 6, 1));
        return new MolecularGraph(atoms, bonds);
    }

    static MolecularGraph ringWithSubstituent(int ringPosition, Atom substituent)
    {
        List<Atom> atoms = new ArrayList<>();
        for (int i = 0; i < 6; i++) atoms.add(Atom.of("C", 0, i == ringPosition ? 0 : 1));
        atoms.add(substituent);
        List<Bond> bonds = ringBonds();
        bonds.add(new Bond(ringPosition, 6, 1));
        return new MolecularGraph(atoms, bonds);
    }

    static MolecularGraph disubstitutedRing(int firstPosition,
                                           Atom firstSubstituent,
                                           int secondPosition,
                                           Atom secondSubstituent)
    {
        if (firstPosition == secondPosition)
            throw new IllegalArgumentException("substituent positions must differ");
        List<Atom> atoms = new ArrayList<>();
        for (int i = 0; i < 6; i++)
            atoms.add(Atom.of("C", 0, i == firstPosition || i == secondPosition ? 0 : 1));
        atoms.add(firstSubstituent);
        atoms.add(secondSubstituent);
        List<Bond> bonds = ringBonds();
        bonds.add(new Bond(firstPosition, 6, 1));
        bonds.add(new Bond(secondPosition, 7, 1));
        return new MolecularGraph(atoms, bonds);
    }

    static MolecularGraph toluene()
    {
        return ringWithSubstituent(0, Atom.of("C", 0, 3));
    }

    static MolecularGraph phenol()
    {
        return ringWithSubstituent(0, Atom.of("O", 0, 1));
    }

    static MolecularGraph chlorobenzene()
    {
        return ringWithSubstituent(0, Atom.of("Cl"));
    }

    static MolecularGraph chlorotoluene(int chlorinePosition)
    {
        return disubstitutedRing(0, Atom.of("C", 0, 3), chlorinePosition, Atom.of("Cl"));
    }

    static MolecularGraph chlorophenol(int chlorinePosition)
    {
        return disubstitutedRing(0, Atom.of("O", 0, 1), chlorinePosition, Atom.of("Cl"));
    }

    static MolecularGraph ethanol()
    {
        return MolecularGraph.builder()
                .atom("C", 0, 3)
                .atom("C", 0, 2)
                .atom("O", 0, 1)
                .bond(0, 1, 1)
                .bond(1, 2, 1)
                .build();
    }

    static MolecularGraph methanol()
    {
        return MolecularGraph.builder()
                .atom("C", 0, 3)
                .atom("O", 0, 1)
                .bond(0, 1, 1)
                .build();
    }

    static MolecularGraph ethene()
    {
        return MolecularGraph.builder()
                .atom("C", 0, 2)
                .atom("C", 0, 2)
                .bond(0, 1, 2)
                .build();
    }

    static MolecularGraph ethane()
    {
        return MolecularGraph.builder()
                .atom("C", 0, 3)
                .atom("C", 0, 3)
                .bond(0, 1, 1)
                .build();
    }

    static MolecularGraph water()
    {
        return MolecularGraph.builder().atom("O", 0, 2).build();
    }

    static MolecularGraph hydrogen()
    {
        return MolecularGraph.builder().atom("H").atom("H").bond(0, 1, 1).build();
    }

    static MolecularGraph chlorine()
    {
        return MolecularGraph.builder().atom("Cl").atom("Cl").bond(0, 1, 1).build();
    }

    static MolecularGraph hydrogenChloride()
    {
        return MolecularGraph.builder().atom("Cl", 0, 1).build();
    }

    static MolecularGraph acetone()
    {
        return MolecularGraph.builder()
                .atom("C", 0, 3)
                .atom("C", 0, 0)
                .atom("C", 0, 3)
                .atom("O", 0, 0)
                .bond(0, 1, 1)
                .bond(1, 2, 1)
                .bond(1, 3, 2)
                .build();
    }

    static MolecularGraph ammonium()
    {
        return MolecularGraph.builder().atom("N", 1, 4).build();
    }

    static MolecularGraph ammonia()
    {
        return MolecularGraph.builder().atom("N", 0, 3).build();
    }

    static MolecularGraph proton()
    {
        return MolecularGraph.builder().atom("H", 1, 0).build();
    }

    static MolecularGraph hydroxide()
    {
        return MolecularGraph.builder().atom("O", -1, 1).build();
    }

    static MolecularGraph sodiumIon()
    {
        return MolecularGraph.builder().atom("Na", 1, 0).build();
    }

    /** Reorders atoms: new index i receives old atom permutation[i]. */
    static MolecularGraph permute(MolecularGraph graph, int[] permutation)
    {
        if (permutation.length != graph.atomCount())
            throw new IllegalArgumentException("permutation size mismatch");
        int[] inverse = new int[permutation.length];
        for (int newIndex = 0; newIndex < permutation.length; newIndex++)
            inverse[permutation[newIndex]] = newIndex;
        List<Atom> atoms = new ArrayList<>();
        for (int oldIndex : permutation) atoms.add(graph.atom(oldIndex));
        List<Bond> bonds = new ArrayList<>();
        for (Bond bond : graph.bonds())
            bonds.add(new Bond(inverse[bond.first()], inverse[bond.second()], bond.order()));
        return new MolecularGraph(atoms, bonds);
    }

    // ------------------------------------------------------------------
    // Catalog fixtures
    // ------------------------------------------------------------------

    static PropertyValue boilingPoint(double value)
    {
        return new PropertyValue("boiling_point", value, "K", "sandbox-test-fixture", 1.0,
                Double.NaN, Double.NaN, false);
    }

    static SpeciesDescriptor descriptor(String id, String formula, MolecularGraph graph, Phase phase)
    {
        return descriptor(id, formula, graph, phase, Map.of());
    }

    static SpeciesDescriptor descriptor(String id,
                                        String formula,
                                        MolecularGraph graph,
                                        Phase phase,
                                        Map<String, PropertyValue> properties)
    {
        return new SpeciesDescriptor(new SpeciesId(id), formula, phase, Set.<FunctionalGroup>of(),
                graph == null ? Optional.empty() : Optional.of(SpeciesGraphAdapter.toSpecies(graph)),
                properties);
    }

    static SpeciesCatalog catalogWithProducts()
    {
        Map<String, SpeciesDescriptor> entries = new LinkedHashMap<>();
        add(entries, descriptor("benzene", "C6H6", benzene(), Phase.LIQUID));
        add(entries, descriptor("toluene", "C7H8", toluene(), Phase.LIQUID));
        add(entries, descriptor("phenol", "C6H6O", phenol(), Phase.SOLID));
        add(entries, descriptor("chlorine", "Cl2", chlorine(), Phase.GAS));
        add(entries, descriptor("hydrogen", "H2", hydrogen(), Phase.GAS));
        add(entries, descriptor("water", "H2O", water(), Phase.LIQUID));
        add(entries, descriptor("ethanol", "C2H6O", ethanol(), Phase.LIQUID));
        add(entries, descriptor("ethene", "C2H4", ethene(), Phase.GAS));
        add(entries, descriptor("ethane", "C2H6", ethane(), Phase.GAS));
        add(entries, descriptor("hydrogen_chloride", "ClH", hydrogenChloride(), Phase.GAS));
        add(entries, descriptor("chlorobenzene", "C6H5Cl", chlorobenzene(), Phase.LIQUID,
                Map.of("boiling_point", boilingPoint(405.0))));
        add(entries, descriptor("chlorotoluene_ortho", "C7H7Cl", chlorotoluene(1), Phase.LIQUID));
        add(entries, descriptor("chlorotoluene_meta", "C7H7Cl", chlorotoluene(2), Phase.LIQUID));
        add(entries, descriptor("chlorotoluene_para", "C7H7Cl", chlorotoluene(3), Phase.LIQUID));
        add(entries, descriptor("chlorophenol_ortho", "C6H5ClO", chlorophenol(1), Phase.SOLID));
        add(entries, descriptor("chlorophenol_meta", "C6H5ClO", chlorophenol(2), Phase.SOLID));
        add(entries, descriptor("chlorophenol_para", "C6H5ClO", chlorophenol(3), Phase.SOLID));
        return new MapCatalog(entries);
    }

    static SpeciesCatalog catalogWithoutProducts()
    {
        Map<String, SpeciesDescriptor> entries = new LinkedHashMap<>();
        add(entries, descriptor("benzene", "C6H6", benzene(), Phase.LIQUID));
        add(entries, descriptor("toluene", "C7H8", toluene(), Phase.LIQUID));
        add(entries, descriptor("phenol", "C6H6O", phenol(), Phase.SOLID));
        add(entries, descriptor("chlorine", "Cl2", chlorine(), Phase.GAS));
        add(entries, descriptor("hydrogen", "H2", hydrogen(), Phase.GAS));
        add(entries, descriptor("ethanol", "C2H6O", ethanol(), Phase.LIQUID));
        add(entries, descriptor("ethene", "C2H4", ethene(), Phase.GAS));
        add(entries, descriptor("hydrogen_chloride", "ClH", hydrogenChloride(), Phase.GAS));
        add(entries, descriptor("water", "H2O", water(), Phase.LIQUID));
        return new MapCatalog(entries);
    }

    static SpeciesCatalog catalogWithoutHydrogenChloride()
    {
        Map<String, SpeciesDescriptor> entries = new LinkedHashMap<>();
        add(entries, descriptor("benzene", "C6H6", benzene(), Phase.LIQUID));
        add(entries, descriptor("chlorine", "Cl2", chlorine(), Phase.GAS));
        add(entries, descriptor("chlorobenzene", "C6H5Cl", chlorobenzene(), Phase.LIQUID,
                Map.of("boiling_point", boilingPoint(405.0))));
        return new MapCatalog(entries);
    }

    private static void add(Map<String, SpeciesDescriptor> entries, SpeciesDescriptor descriptor)
    {
        entries.put(descriptor.id().value(), descriptor);
    }

    static final class MapCatalog implements SpeciesCatalog
    {
        private final Map<SpeciesId, SpeciesDescriptor> byId;

        MapCatalog(Map<String, SpeciesDescriptor> entries)
        {
            byId = new LinkedHashMap<>();
            for (SpeciesDescriptor descriptor : entries.values()) byId.put(descriptor.id(), descriptor);
        }

        @Override
        public Optional<SpeciesDescriptor> find(SpeciesId id)
        {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Collection<SpeciesId> ids()
        {
            return Collections.unmodifiableSet(new LinkedHashSet<>(byId.keySet()));
        }
    }

    static List<String> idsOf(List<Product> products)
    {
        List<String> ids = new ArrayList<>();
        for (Product product : products)
            ids.add(product.speciesId().map(SpeciesApi.SpeciesId::value).orElse("<unregistered>"));
        return ids;
    }

    static Set<String> keysOf(List<Product> products)
    {
        Set<String> keys = new LinkedHashSet<>();
        for (Product product : products) keys.add(product.canonicalKey());
        return keys;
    }

    static List<String> atomElements(MolecularGraph graph)
    {
        List<String> elements = new ArrayList<>();
        for (Atom atom : graph.atoms()) elements.add(atom.element());
        return elements;
    }
}
