package com.chemical.core.sandbox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable sandbox molecular graph: atoms (element/charge/implicit H/isotope)
 * plus order-annotated bonds between atom indices.
 *
 * <p>The graph is deliberately independent of Minecraft and of
 * {@code com.chemical.core.species.SpeciesApi}: the species API graph is a
 * read-only data view without implicit hydrogens, while this model is the
 * editable/normalizable form used by the P3.6 matcher and transformation.
 * {@link SpeciesGraphAdapter} converts between the two representations.</p>
 *
 * <p>Bond endpoints must reference declared atoms, duplicate bonds are
 * rejected, and atoms/bonds are kept in the caller's order (index-stable).
 * Structural identity should be computed with {@link #canonical()}, not with
 * index equality: two authorings of the same molecule may order atoms
 * differently and may represent hydrogens explicitly or implicitly.</p>
 */
public final class MolecularGraph
{
    public static final MolecularGraph EMPTY = new MolecularGraph(List.of(), List.of());

    private final List<Atom> atoms;
    private final List<Bond> bonds;
    private final int[] degrees;
    private final int[] bondOrderSums;
    private final Map<Long, Integer> bondIndices;
    private final List<List<Integer>> neighbors;

    public MolecularGraph(List<Atom> atoms, List<Bond> bonds)
    {
        if (atoms == null) throw new SandboxException("atoms must not be null");
        if (bonds == null) throw new SandboxException("bonds must not be null");
        this.atoms = List.copyOf(atoms);
        this.bonds = List.copyOf(bonds);
        int atomCount = this.atoms.size();
        this.degrees = new int[atomCount];
        this.bondOrderSums = new int[atomCount];
        this.bondIndices = new LinkedHashMap<>();
        List<List<Integer>> neighborBuffers = new ArrayList<>(atomCount);
        for (int i = 0; i < atomCount; i++) neighborBuffers.add(new ArrayList<>());
        for (int bondIndex = 0; bondIndex < this.bonds.size(); bondIndex++)
        {
            Bond bond = this.bonds.get(bondIndex);
            if (bond == null)
                throw new SandboxException("bond[" + bondIndex + "] must not be null");
            if (bond.first() >= atomCount || bond.second() >= atomCount)
                throw new SandboxException("bond[" + bondIndex + "] " + bond.first() + "-" + bond.second()
                        + " references an atom outside 0.." + (atomCount - 1));
            long key = pairKey(bond.first(), bond.second());
            if (this.bondIndices.putIfAbsent(key, bondIndex) != null)
                throw new SandboxException("duplicate bond " + bond.first() + "-" + bond.second());
            degrees[bond.first()]++;
            degrees[bond.second()]++;
            bondOrderSums[bond.first()] += bond.order();
            bondOrderSums[bond.second()] += bond.order();
            neighborBuffers.get(bond.first()).add(bond.second());
            neighborBuffers.get(bond.second()).add(bond.first());
        }
        List<List<Integer>> neighborLists = new ArrayList<>(atomCount);
        for (List<Integer> buffer : neighborBuffers)
        {
            Collections.sort(buffer);
            neighborLists.add(Collections.unmodifiableList(buffer));
        }
        this.neighbors = Collections.unmodifiableList(neighborLists);
    }

    public static Builder builder()
    {
        return new Builder();
    }

    public List<Atom> atoms()
    {
        return atoms;
    }

    public List<Bond> bonds()
    {
        return bonds;
    }

    public int atomCount()
    {
        return atoms.size();
    }

    public int bondCount()
    {
        return bonds.size();
    }

    public boolean isEmpty()
    {
        return atoms.isEmpty();
    }

    public Atom atom(int index)
    {
        if (index < 0 || index >= atoms.size())
            throw new SandboxException("atom index " + index + " outside 0.." + (atoms.size() - 1));
        return atoms.get(index);
    }

    public Optional<Bond> bond(int first, int second)
    {
        Integer bondIndex = bondIndices.get(pairKey(first, second));
        return bondIndex == null ? Optional.empty() : Optional.of(bonds.get(bondIndex));
    }

    public boolean hasBond(int first, int second)
    {
        return bondIndices.containsKey(pairKey(first, second));
    }

    /** Number of adjacent atoms (implicit hydrogens are not neighbours). */
    public int degree(int atom)
    {
        checkAtomIndex(atom);
        return degrees[atom];
    }

    /** Sum of incident bond orders; add implicit hydrogens for total connections. */
    public int bondOrderSum(int atom)
    {
        checkAtomIndex(atom);
        return bondOrderSums[atom];
    }

    public List<Integer> neighbors(int atom)
    {
        checkAtomIndex(atom);
        return neighbors.get(atom);
    }

    /**
     * Connected components in deterministic order (smallest atom index first,
     * atoms ascending, induced bonds in graph order). Isolated atoms produce
     * one-atom components.
     */
    public List<MolecularGraph> components()
    {
        int atomCount = atoms.size();
        if (atomCount == 0) return List.of();
        boolean[] seen = new boolean[atomCount];
        List<MolecularGraph> components = new ArrayList<>();
        for (int start = 0; start < atomCount; start++)
        {
            if (seen[start]) continue;
            boolean[] inComponent = new boolean[atomCount];
            Deque<Integer> queue = new ArrayDeque<>();
            queue.add(start);
            seen[start] = true;
            inComponent[start] = true;
            while (!queue.isEmpty())
            {
                int current = queue.removeFirst();
                for (int neighbor : neighbors.get(current))
                {
                    if (seen[neighbor]) continue;
                    seen[neighbor] = true;
                    inComponent[neighbor] = true;
                    queue.addLast(neighbor);
                }
            }
            List<Atom> componentAtoms = new ArrayList<>();
            int[] newIndex = new int[atomCount];
            Arrays.fill(newIndex, -1);
            for (int i = 0; i < atomCount; i++)
            {
                if (!inComponent[i]) continue;
                newIndex[i] = componentAtoms.size();
                componentAtoms.add(atoms.get(i));
            }
            List<Bond> componentBonds = new ArrayList<>();
            for (Bond bond : bonds)
            {
                if (newIndex[bond.first()] < 0 || newIndex[bond.second()] < 0) continue;
                componentBonds.add(new Bond(newIndex[bond.first()], newIndex[bond.second()], bond.order()));
            }
            components.add(new MolecularGraph(componentAtoms, componentBonds));
        }
        return Collections.unmodifiableList(components);
    }

    /** Hydrogen-normalized copy: terminal neutral H atoms become implicit H counts. */
    public HydrogenNormalizer.Normalization normalize()
    {
        return HydrogenNormalizer.normalize(this);
    }

    /** Deterministic canonical identity based on the hydrogen-normalized graph. */
    public CanonicalStructure canonical()
    {
        return CanonicalStructure.of(this);
    }

    public MolecularFormula formula()
    {
        return MolecularFormula.of(this);
    }

    /**
     * Mass in g/mol computed from atoms, honoring explicit isotope mass numbers;
     * implicit hydrogens contribute natural hydrogen mass.
     */
    public double molarMass()
    {
        double total = 0.0;
        double hydrogenMass = ElementTable.atomicMass("H");
        for (Atom atom : atoms)
            total += ElementTable.massOf(atom) + atom.implicitHydrogens() * hydrogenMass;
        return total;
    }

    private void checkAtomIndex(int atom)
    {
        if (atom < 0 || atom >= atoms.size())
            throw new SandboxException("atom index " + atom + " outside 0.." + (atoms.size() - 1));
    }

    static long pairKey(int first, int second)
    {
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        return ((long) low << 32) | (high & 0xFFFFFFFFL);
    }

    @Override
    public boolean equals(Object other)
    {
        if (this == other) return true;
        if (!(other instanceof MolecularGraph graph)) return false;
        return atoms.equals(graph.atoms) && bonds.equals(graph.bonds);
    }

    @Override
    public int hashCode()
    {
        return 31 * atoms.hashCode() + bonds.hashCode();
    }

    @Override
    public String toString()
    {
        return "MolecularGraph{formula=" + MolecularFormula.of(this).hillFormula()
                + ", atoms=" + atoms.size() + ", bonds=" + bonds.size() + '}';
    }

    /** Mutable helper; {@link #build()} validates the finished graph. */
    public static final class Builder
    {
        private final List<Atom> atoms = new ArrayList<>();
        private final List<Bond> bonds = new ArrayList<>();

        private Builder()
        {
        }

        public Builder atom(Atom atom)
        {
            if (atom == null) throw new SandboxException("atom must not be null");
            atoms.add(atom);
            return this;
        }

        public Builder atom(String element)
        {
            return atom(Atom.of(element));
        }

        public Builder atom(String element, int formalCharge, int implicitHydrogens)
        {
            return atom(Atom.of(element, formalCharge, implicitHydrogens));
        }

        public Builder atoms(List<Atom> values)
        {
            if (values == null) throw new SandboxException("atoms must not be null");
            for (Atom atom : values) atom(atom);
            return this;
        }

        public Builder bond(int first, int second, int order)
        {
            bonds.add(new Bond(first, second, order));
            return this;
        }

        public Builder bonds(List<Bond> values)
        {
            if (values == null) throw new SandboxException("bonds must not be null");
            for (Bond bond : values) bonds.add(bond);
            return this;
        }

        public MolecularGraph build()
        {
            return new MolecularGraph(atoms, bonds);
        }
    }
}
