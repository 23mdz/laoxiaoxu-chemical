package com.chemical.core.sandbox;

/**
 * Deterministic structural identity of a sandbox graph.
 *
 * <p>{@link #key()} is computed on the hydrogen-normalized graph (explicit
 * terminal H folded into implicit counts), so the same molecule authored with
 * explicit or implicit hydrogens and with any atom ordering produces the same
 * key. This is the "canonical structure key" used to map a generated product
 * onto registered {@code SpeciesCatalog} entries.</p>
 *
 * <p>This is a deterministic graph label, not a full chemical identity: it
 * encodes element/charge/implicit-H/isotope and bond orders, but deliberately
 * ignores aromaticity, resonance, tautomerism and stereochemistry (documented
 * P3.6 limitation).</p>
 */
public final class CanonicalStructure
{
    private final String key;
    private final MolecularFormula formula;
    private final int[] atomOrder;

    private CanonicalStructure(String key, MolecularFormula formula, int[] atomOrder)
    {
        this.key = key;
        this.formula = formula;
        this.atomOrder = atomOrder;
    }

    public static CanonicalStructure of(MolecularGraph graph)
    {
        if (graph == null) throw new SandboxException("graph must not be null");
        MolecularGraph normalized = HydrogenNormalizer.folded(graph);
        Aromaticity.Analysis aromaticity = Aromaticity.analyze(normalized);
        Canonicalizer.Result result = Canonicalizer.canonicalize(normalized,
                aromaticity.aromaticBonds(), aromaticity.aromaticAtoms());
        return new CanonicalStructure(result.key(), MolecularFormula.of(normalized), result.atomOrder());
    }

    public String key()
    {
        return key;
    }

    public MolecularFormula formula()
    {
        return formula;
    }

    /** Canonical position -> atom index of the hydrogen-normalized graph. */
    public int[] atomOrder()
    {
        return atomOrder.clone();
    }

    public int atomCount()
    {
        return atomOrder.length;
    }

    @Override
    public boolean equals(Object other)
    {
        return other instanceof CanonicalStructure structure && key.equals(structure.key);
    }

    @Override
    public int hashCode()
    {
        return key.hashCode();
    }

    @Override
    public String toString()
    {
        return key;
    }
}
