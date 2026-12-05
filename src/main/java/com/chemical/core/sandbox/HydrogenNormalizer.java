package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Folds explicit terminal hydrogen atoms into implicit hydrogen counts.
 *
 * <p>Structural data may be authored either with explicit H atoms (the P3
 * species JSON convention) or with implicit hydrogens (compact test/template
 * graphs). To compare/map structures reliably, matching, canonicalization and
 * transformation all work on the hydrogen-suppressed form: a neutral terminal
 * H atom (degree 1, single bond, no isotope) attached to a non-H atom is
 * removed and its neighbour's implicit hydrogen count is incremented. H-H
 * bonds, charged hydrogen and deuterium/tritium labels are kept explicit.</p>
 *
 * <p>Normalization is idempotent. The returned {@link Normalization} records the
 * original atom index of every normalized atom so callers can report matches
 * in the indices of the structure they were given.</p>
 */
public final class HydrogenNormalizer
{
    private HydrogenNormalizer()
    {
    }

    /**
     * @param graph          hydrogen-suppressed graph
     * @param atomToOriginal original index for each normalized atom index
     */
    public record Normalization(MolecularGraph graph, int[] atomToOriginal)
    {
        public Normalization
        {
            if (graph == null) throw new SandboxException("normalized graph must not be null");
            if (atomToOriginal == null || atomToOriginal.length != graph.atomCount())
                throw new SandboxException("normalized atom-to-original map has the wrong size");
            atomToOriginal = atomToOriginal.clone();
        }

        @Override
        public int[] atomToOriginal()
        {
            return atomToOriginal.clone();
        }

        public int originalIndex(int normalizedIndex)
        {
            if (normalizedIndex < 0 || normalizedIndex >= atomToOriginal.length)
                throw new SandboxException("normalized atom index " + normalizedIndex + " out of range");
            return atomToOriginal[normalizedIndex];
        }
    }

    public static Normalization normalize(MolecularGraph graph)
    {
        if (graph == null) throw new SandboxException("graph must not be null");
        int atomCount = graph.atomCount();
        boolean[] folded = new boolean[atomCount];
        int[] extraHydrogens = new int[atomCount];
        for (Bond bond : graph.bonds())
        {
            if (bond.order() != 1) continue;
            int first = bond.first();
            int second = bond.second();
            if (isFoldableHydrogen(graph, first, second))
            {
                folded[first] = true;
                extraHydrogens[second]++;
            }
            else if (isFoldableHydrogen(graph, second, first))
            {
                folded[second] = true;
                extraHydrogens[first]++;
            }
        }

        boolean anyFolded = false;
        for (boolean value : folded) anyFolded |= value;
        if (!anyFolded)
        {
            int[] identity = new int[atomCount];
            for (int i = 0; i < atomCount; i++) identity[i] = i;
            return new Normalization(graph, identity);
        }

        int[] oldToNew = new int[atomCount];
        Arrays.fill(oldToNew, -1);
        List<Atom> atoms = new ArrayList<>();
        int[] originalIndices = new int[graph.atomCount() - countTrue(folded)];
        for (int i = 0; i < atomCount; i++)
        {
            if (folded[i]) continue;
            oldToNew[i] = atoms.size();
            originalIndices[atoms.size()] = i;
            Atom atom = graph.atom(i);
            if (extraHydrogens[i] == 0)
            {
                atoms.add(atom);
            }
            else
            {
                atoms.add(atom.withImplicitHydrogens(atom.implicitHydrogens() + extraHydrogens[i]));
            }
        }
        List<Bond> bonds = new ArrayList<>();
        for (Bond bond : graph.bonds())
        {
            if (folded[bond.first()] || folded[bond.second()]) continue;
            bonds.add(new Bond(oldToNew[bond.first()], oldToNew[bond.second()], bond.order()));
        }
        return new Normalization(new MolecularGraph(atoms, bonds), originalIndices);
    }

    /** Convenience: the hydrogen-suppressed graph only. */
    public static MolecularGraph folded(MolecularGraph graph)
    {
        return normalize(graph).graph();
    }

    private static boolean isFoldableHydrogen(MolecularGraph graph, int hydrogenIndex, int neighborIndex)
    {
        Atom hydrogen = graph.atom(hydrogenIndex);
        Atom neighbor = graph.atom(neighborIndex);
        if (!hydrogen.element().equals("H")) return false;
        if (hydrogen.formalCharge() != 0) return false;
        if (hydrogen.implicitHydrogens() != 0) return false;
        if (hydrogen.massNumber() != 0) return false;
        if (neighbor.element().equals("H")) return false;
        return graph.degree(hydrogenIndex) == 1;
    }

    private static int countTrue(boolean[] values)
    {
        int count = 0;
        for (boolean value : values) if (value) count++;
        return count;
    }
}
