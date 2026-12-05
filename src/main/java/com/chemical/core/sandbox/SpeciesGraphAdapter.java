package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi;

import java.util.ArrayList;
import java.util.List;

/**
 * Conversion between the editable sandbox graph and the read-only
 * {@link SpeciesApi.MolecularGraph} used by the species catalog.
 *
 * <p>{@link SpeciesApi.Atom} has no implicit-hydrogen field, so
 * {@link #toSpecies(MolecularGraph)} materializes implicit hydrogens as explicit
 * H atoms and H bonds. This keeps the species graph self-contained and
 * formula-complete; converting it back and normalizing restores the same
 * structure. {@link #fromSpecies(SpeciesApi.MolecularGraph)} keeps explicit
 * atoms as authored (implicit H defaults to zero).</p>
 */
public final class SpeciesGraphAdapter
{
    private SpeciesGraphAdapter()
    {
    }

    public static MolecularGraph fromSpecies(SpeciesApi.MolecularGraph graph)
    {
        if (graph == null) throw new SandboxException("species graph must not be null");
        List<Atom> atoms = new ArrayList<>();
        for (SpeciesApi.Atom atom : graph.atoms())
        {
            if (atom == null) throw new SandboxException("species graph contains a null atom");
            atoms.add(Atom.of(atom.element(), atom.formalCharge()));
        }
        List<Bond> bonds = new ArrayList<>();
        for (SpeciesApi.Bond bond : graph.bonds())
        {
            if (bond == null) throw new SandboxException("species graph contains a null bond");
            bonds.add(new Bond(bond.first(), bond.second(), bond.order()));
        }
        return new MolecularGraph(atoms, bonds);
    }

    public static SpeciesApi.MolecularGraph toSpecies(MolecularGraph graph)
    {
        if (graph == null) throw new SandboxException("graph must not be null");
        List<SpeciesApi.Atom> atoms = new ArrayList<>();
        List<SpeciesApi.Bond> bonds = new ArrayList<>();
        int[] baseIndices = new int[graph.atomCount()];
        for (int i = 0; i < graph.atomCount(); i++)
        {
            Atom atom = graph.atom(i);
            baseIndices[i] = atoms.size();
            atoms.add(new SpeciesApi.Atom(atom.element(), atom.formalCharge()));
        }
        for (int i = 0; i < graph.atomCount(); i++)
        {
            int hydrogens = graph.atom(i).implicitHydrogens();
            for (int h = 0; h < hydrogens; h++)
            {
                int hydrogenIndex = atoms.size();
                atoms.add(new SpeciesApi.Atom("H", 0));
                bonds.add(new SpeciesApi.Bond(baseIndices[i], hydrogenIndex, 1));
            }
        }
        for (Bond bond : graph.bonds())
            bonds.add(new SpeciesApi.Bond(baseIndices[bond.first()], baseIndices[bond.second()], bond.order()));
        return new ArrayGraph(List.copyOf(atoms), List.copyOf(bonds));
    }

    private record ArrayGraph(List<SpeciesApi.Atom> atoms, List<SpeciesApi.Bond> bonds)
            implements SpeciesApi.MolecularGraph
    {
    }
}
