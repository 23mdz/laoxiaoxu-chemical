package com.chemical.core.sandbox;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Very small Kekule-aromaticity pre-pass used by the canonicalizer.
 *
 * <p>The P3 species data authors aromatic rings as alternating single/double
 * bonds (Kekule structures). Two Kekule resonance forms of the same aromatic
 * molecule are different labelled graphs, but chemically they are the same
 * structure. Treating a six-membered all-carbon ring with exactly three
 * alternating double bonds as "aromatic" for canonical-key purposes makes the
 * key resonance-insensitive; this is what lets the three positional
 * chlorotoluene products (ortho/meta/para) map onto three registered species
 * instead of five Kekule variants.</p>
 *
 * <p>This is deliberately not a general aromaticity model: only six-membered
 * carbon rings are recognized, heteroaromatics, fused systems, Hückel counting
 * and resonance/tautomer normalization are out of scope (documented P3.6
 * limitation). Bond orders in the graph itself are never rewritten; only the
 * canonical key encoding marks these bonds as aromatic.</p>
 */
final class Aromaticity
{
    record Analysis(Set<Long> aromaticBonds, boolean[] aromaticAtoms)
    {
        Analysis
        {
            aromaticBonds = aromaticBonds == null ? Set.of() : Set.copyOf(aromaticBonds);
            aromaticAtoms = aromaticAtoms == null ? new boolean[0] : aromaticAtoms.clone();
        }

        @Override
        public boolean[] aromaticAtoms()
        {
            return aromaticAtoms.clone();
        }
    }

    private Aromaticity()
    {
    }

    static Analysis analyze(MolecularGraph graph)
    {
        if (graph.atomCount() < 6) return new Analysis(Set.of(), new boolean[graph.atomCount()]);
        Set<Long> aromaticBonds = new HashSet<>();
        boolean[] aromaticAtoms = new boolean[graph.atomCount()];
        int[] path = new int[6];
        for (int start = 0; start < graph.atomCount(); start++)
        {
            if (!isRingCarbon(graph, start)) continue;
            boolean[] visited = new boolean[graph.atomCount()];
            visited[start] = true;
            path[0] = start;
            search(graph, start, path, 1, visited, aromaticBonds, aromaticAtoms);
        }
        return new Analysis(Collections.unmodifiableSet(aromaticBonds), aromaticAtoms);
    }

    private static void search(MolecularGraph graph,
                               int start,
                               int[] path,
                               int depth,
                               boolean[] visited,
                               Set<Long> aromaticBonds,
                               boolean[] aromaticAtoms)
    {
        if (depth == 6)
        {
            if (!graph.hasBond(path[5], start)) return;
            if (!isAromaticCycle(graph, path)) return;
            for (int i = 0; i < 6; i++)
            {
                int first = path[i];
                int second = path[(i + 1) % 6];
                aromaticBonds.add(MolecularGraph.pairKey(first, second));
                aromaticAtoms[first] = true;
                aromaticAtoms[second] = true;
            }
            return;
        }
        int current = path[depth - 1];
        for (int neighbor : graph.neighbors(current))
        {
            if (neighbor == start || visited[neighbor]) continue;
            if (!isRingCarbon(graph, neighbor)) continue;
            Bond bond = graph.bond(current, neighbor).orElseThrow();
            if (bond.order() < 1 || bond.order() > 2) continue;
            visited[neighbor] = true;
            path[depth] = neighbor;
            search(graph, start, path, depth + 1, visited, aromaticBonds, aromaticAtoms);
            visited[neighbor] = false;
        }
    }

    private static boolean isAromaticCycle(MolecularGraph graph, int[] path)
    {
        int doubles = 0;
        for (int i = 0; i < 6; i++)
        {
            Bond bond = graph.bond(path[i], path[(i + 1) % 6]).orElseThrow();
            if (bond.order() == 2) doubles++;
            else if (bond.order() != 1) return false;
        }
        if (doubles != 3) return false;
        for (int i = 0; i < 6; i++)
        {
            Bond current = graph.bond(path[i], path[(i + 1) % 6]).orElseThrow();
            Bond next = graph.bond(path[(i + 1) % 6], path[(i + 2) % 6]).orElseThrow();
            if (current.order() == 2 && next.order() == 2) return false;
        }
        return true;
    }

    private static boolean isRingCarbon(MolecularGraph graph, int atom)
    {
        return graph.atom(atom).element().equals("C");
    }
}
