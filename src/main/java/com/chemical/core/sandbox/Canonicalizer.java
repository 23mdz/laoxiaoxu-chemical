package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic canonical labeling for small molecular graphs.
 *
 * <p>Algorithm: Weisfeiler-Lehman style colour refinement seeded with atom
 * invariants (element, formal charge, implicit hydrogens, isotope), followed by
 * individualization of the smallest non-singleton colour cell and recursion
 * until the partition is discrete. Every leaf produces an adjacency encoding;
 * the lexicographically smallest encoding is the structure key. Because the
 * search enumerates all individualization leaves and the minimum is
 * permutation-invariant, isomorphic graphs produce the same key regardless of
 * atom/bond order.</p>
 *
 * <p>Scope and limits: the graph must already be hydrogen-normalized (see
 * {@link HydrogenNormalizer}); no aromaticity, resonance, tautomer or stereo
 * perception is performed. The branching search is exponential in the worst
 * case for very symmetric/disconnected graphs; a hard node budget turns that
 * into a clear {@link SandboxException} instead of an unbounded hang. Ordinary
 * small molecules (benzene, toluene, phenol, substituted rings) take a few
 * dozen refinement nodes.</p>
 */
final class Canonicalizer
{
    private static final int MAX_NODES = 500_000;

    private Canonicalizer()
    {
    }

    record Result(String key, int[] atomOrder)
    {
    }

    static Result canonicalize(MolecularGraph graph)
    {
        return canonicalize(graph, java.util.Set.of(), new boolean[graph.atomCount()]);
    }

    static Result canonicalize(MolecularGraph graph, java.util.Set<Long> aromaticBonds, boolean[] aromaticAtoms)
    {
        int atomCount = graph.atomCount();
        if (atomCount == 0) return new Result("mg1||", new int[0]);
        if (aromaticBonds == null) aromaticBonds = java.util.Set.of();
        String[] invariants = new String[atomCount];
        for (int i = 0; i < atomCount; i++)
        {
            Atom atom = graph.atom(i);
            boolean aromatic = aromaticAtoms != null && i < aromaticAtoms.length && aromaticAtoms[i];
            invariants[i] = atom.element() + "q" + atom.formalCharge()
                    + "h" + atom.implicitHydrogens() + "i" + atom.massNumber() + (aromatic ? "a" : "");
        }
        Search search = new Search(graph, invariants, aromaticBonds);
        search.run(assignColors(invariants));
        if (search.best == null)
            throw new SandboxException("canonical labeling produced no result for " + atomCount + " atoms");
        return new Result(search.best, search.bestOrder);
    }

    private static int[] assignColors(String[] signatures)
    {
        String[] distinct = signatures.clone();
        Arrays.sort(distinct);
        Map<String, Integer> colors = new HashMap<>();
        int next = 0;
        for (String signature : distinct)
            if (!colors.containsKey(signature)) colors.put(signature, next++);
        int[] result = new int[signatures.length];
        for (int i = 0; i < signatures.length; i++) result[i] = colors.get(signatures[i]);
        return result;
    }

    private static int colorCount(int[] colors)
    {
        int max = -1;
        for (int color : colors) max = Math.max(max, color);
        return max + 1;
    }

    private static final class Search
    {
        private final MolecularGraph graph;
        private final String[] invariants;
        private final java.util.Set<Long> aromaticBonds;
        private final int atomCount;
        private String best;
        private int[] bestOrder;
        private int nodes;

        private Search(MolecularGraph graph, String[] invariants, java.util.Set<Long> aromaticBonds)
        {
            this.graph = graph;
            this.invariants = invariants;
            this.aromaticBonds = aromaticBonds;
            this.atomCount = graph.atomCount();
        }

        private void run(int[] colors)
        {
            if (++nodes > MAX_NODES)
                throw new SandboxException("canonical labeling exceeded " + MAX_NODES
                        + " refinement nodes; the structure is too symmetric or too large for the sandbox canonicalizer");
            int[] refined = refine(colors);
            int cells = colorCount(refined);
            if (cells == atomCount)
            {
                String key = encode(refined);
                if (best == null || key.compareTo(best) < 0)
                {
                    best = key;
                    bestOrder = orderOf(refined);
                }
                return;
            }

            int[] cellSizes = new int[cells];
            for (int color : refined) cellSizes[color]++;
            int targetColor = -1;
            int targetSize = Integer.MAX_VALUE;
            for (int color = 0; color < cells; color++)
            {
                if (cellSizes[color] <= 1 || cellSizes[color] >= targetSize) continue;
                targetColor = color;
                targetSize = cellSizes[color];
            }
            for (int vertex = 0; vertex < atomCount; vertex++)
            {
                if (refined[vertex] != targetColor) continue;
                int[] branched = refined.clone();
                branched[vertex] = cells;
                run(branched);
            }
        }

        private int[] refine(int[] colors)
        {
            int[] current = colors;
            while (true)
            {
                String[] signatures = new String[atomCount];
                for (int atom = 0; atom < atomCount; atom++)
                {
                    List<String> neighborSignatures = new ArrayList<>(graph.degree(atom));
                    for (int neighbor : graph.neighbors(atom))
                    {
                        Bond bond = graph.bond(atom, neighbor).orElseThrow();
                        neighborSignatures.add("o" + bondLabel(bond) + ".c" + current[neighbor]);
                    }
                    Collections.sort(neighborSignatures);
                    StringBuilder signature = new StringBuilder(neighborSignatures.size() * 8 + 8);
                    signature.append('c').append(current[atom]).append('[');
                    for (String neighborSignature : neighborSignatures) signature.append(neighborSignature);
                    signature.append(']');
                    signatures[atom] = signature.toString();
                }
                int[] next = assignColors(signatures);
                if (colorCount(next) == colorCount(current)) return current;
                current = next;
            }
        }

        private String encode(int[] colors)
        {
            int[] order = orderOf(colors);
            int[] position = new int[atomCount];
            for (int i = 0; i < atomCount; i++) position[order[i]] = i;
            StringBuilder key = new StringBuilder("mg1|");
            for (int i = 0; i < atomCount; i++) key.append(invariants[order[i]]).append(';');
            key.append('|');
            List<String> edges = new ArrayList<>(graph.bondCount());
            for (Bond bond : graph.bonds())
            {
                int first = position[bond.first()];
                int second = position[bond.second()];
                if (first > second)
                {
                    int swap = first;
                    first = second;
                    second = swap;
                }
                edges.add(first + "-" + second + ":" + bondLabel(bond));
            }
            Collections.sort(edges);
            for (String edge : edges) key.append(edge).append(';');
            return key.toString();
        }

        private String bondLabel(Bond bond)
        {
            return aromaticBonds.contains(MolecularGraph.pairKey(bond.first(), bond.second()))
                    ? "a" : Integer.toString(bond.order());
        }

        private int[] orderOf(int[] colors)
        {
            Integer[] order = new Integer[atomCount];
            for (int i = 0; i < atomCount; i++) order[i] = i;
            Arrays.sort(order, (first, second) ->
            {
                int compare = Integer.compare(colors[first], colors[second]);
                return compare != 0 ? compare : Integer.compare(first, second);
            });
            int[] result = new int[atomCount];
            for (int i = 0; i < atomCount; i++) result[i] = order[i];
            return result;
        }
    }
}
