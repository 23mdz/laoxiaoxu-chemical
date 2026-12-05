package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.List;

/**
 * Approximate common-valence gate for authored structures.
 *
 * <p>Rules are described on {@link ElementTable}. Each violation names the atom
 * index/state so data errors can be fixed. The checker is intentionally not a
 * quantum-chemistry calculation and does not attempt geometry, aromaticity or
 * stereo validation.</p>
 */
public final class ValenceChecker
{
    private ValenceChecker()
    {
    }

    public static Report check(MolecularGraph graph)
    {
        if (graph == null) throw new SandboxException("graph must not be null");
        List<Violation> violations = new ArrayList<>();
        for (int atomIndex = 0; atomIndex < graph.atomCount(); atomIndex++)
        {
            Atom atom = graph.atom(atomIndex);
            ElementTable.Element element = ElementTable.find(atom.element()).orElse(null);
            if (element == null)
            {
                violations.add(new Violation(Violation.Kind.UNKNOWN_ELEMENT,
                        "atom " + atomIndex + " uses unknown element '" + atom.element() + "'"));
                continue;
            }
            int connections = graph.bondOrderSum(atomIndex) + atom.implicitHydrogens();
            String where = "atom " + atomIndex + " (" + atom + ")";
            if (connections > element.maxBonds())
            {
                violations.add(new Violation(Violation.Kind.VALENCE,
                        where + " has " + connections + " connections; " + element.symbol()
                                + " accepts at most " + element.maxBonds()));
                continue;
            }
            if (element.usesElectronCount())
            {
                int nonBonding = element.valenceElectrons() - connections - atom.formalCharge();
                if (nonBonding < 0)
                {
                    violations.add(new Violation(Violation.Kind.VALENCE,
                            where + " has " + connections + " connections and charge " + atom.formalCharge()
                                    + "; " + element.symbol() + " would need " + (-nonBonding)
                                    + " more valence electron(s)"));
                }
                else if (nonBonding % 2 != 0)
                {
                    violations.add(new Violation(Violation.Kind.VALENCE,
                            where + " has an odd non-bonding electron count (" + nonBonding
                                    + "); charge/valence combination is not a closed shell"));
                }
            }
            else
            {
                boolean freeIon = connections == 0 && atom.formalCharge() != 0;
                if (!freeIon && !element.valenceStates().contains(connections))
                {
                    violations.add(new Violation(Violation.Kind.VALENCE,
                            where + " has bond-order sum " + connections + "; common "
                                    + element.symbol() + " valence states are " + element.valenceStates()));
                }
            }
        }
        return new Report(List.copyOf(violations));
    }

    public record Report(List<Violation> violations)
    {
        public Report
        {
            violations = violations == null ? List.of() : List.copyOf(violations);
        }

        public boolean valid()
        {
            return violations.isEmpty();
        }

        public List<Violation> violations()
        {
            return violations;
        }
    }
}
