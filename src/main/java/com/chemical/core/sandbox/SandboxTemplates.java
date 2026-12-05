package com.chemical.core.sandbox;

/**
 * Small set of example patterns/templates shipped with the P3.6 sandbox.
 *
 * <p>These are explicit, authored examples used by the test suite and by the
 * design document. They demonstrate reusable (cross-substrate) templates and
 * every supported edit kind: bond addition/removal/order change, implicit-H
 * changes, consumed atoms, byproducts and conditions. They are <em>not</em> a
 * reaction predictor and are not wired into the live reaction engine.</p>
 */
public final class SandboxTemplates
{
    private SandboxTemplates()
    {
    }

    /**
     * Aromatic C-H carbon with two ring C neighbours. Alternating 1/2 bond
     * orders are accepted because aromatic rings are authored as Kekule
     * structures in the P3 data convention.
     */
    public static FunctionalGroupPattern aromaticRingCH()
    {
        return FunctionalGroupPattern.builder("aromatic_ch", "Aromatic C-H")
                .description("sp2 ring carbon carrying at least one hydrogen; ring neighbours use Kekule 1/2 bond orders")
                .atom(PatternAtom.builder("c").element("C").charge(0).implicitHydrogens(1, 3).degree(2).build())
                .atom(PatternAtom.builder("c1").element("C").charge(0).build())
                .atom(PatternAtom.builder("c2").element("C").charge(0).build())
                .bond("c", "c1", 1, 2)
                .bond("c", "c2", 1, 2)
                .build();
    }

    /** Molecular chlorine Cl2 (normalized: two degree-1 Cl atoms, one single bond). */
    public static FunctionalGroupPattern chlorineMolecule()
    {
        return FunctionalGroupPattern.builder("molecular_chlorine", "Cl2")
                .description("two singly bonded chlorine atoms")
                .atom(PatternAtom.builder("cl1").element("Cl").charge(0).degree(1).build())
                .atom(PatternAtom.builder("cl2").element("Cl").charge(0).degree(1).build())
                .bond("cl1", "cl2", 1)
                .build();
    }

    /** C=C double bond with at least one implicit H on each carbon. */
    public static FunctionalGroupPattern alkene()
    {
        return FunctionalGroupPattern.builder("alkene", "C=C")
                .description("alkene with at least one implicit hydrogen per carbon")
                .atom(PatternAtom.builder("c1").element("C").charge(0).implicitHydrogens(1, 2).degreeRange(1, 2).build())
                .atom(PatternAtom.builder("c2").element("C").charge(0).implicitHydrogens(1, 2).degreeRange(1, 2).build())
                .bond("c1", "c2", 2)
                .build();
    }

    /** Molecular hydrogen H2 (kept as explicit H atoms by normalization). */
    public static FunctionalGroupPattern hydrogenMolecule()
    {
        return FunctionalGroupPattern.builder("molecular_hydrogen", "H2")
                .description("two singly bonded hydrogen atoms")
                .atom(PatternAtom.builder("h1").element("H").charge(0).implicitHydrogens(0).degree(1).build())
                .atom(PatternAtom.builder("h2").element("H").charge(0).implicitHydrogens(0).degree(1).build())
                .bond("h1", "h2", 1)
                .build();
    }

    /** Alcohol C-O-H fragment (O implicit H >= 1) bonded to a beta carbon with H. */
    public static FunctionalGroupPattern alcoholOH()
    {
        return FunctionalGroupPattern.builder("alcohol_oh", "Alcohol O-H")
                .description("hydroxyl oxygen bonded to a carbon that is bonded to a hydrogen-bearing carbon")
                .atom(PatternAtom.builder("o").element("O").charge(0).implicitHydrogens(1, 2).degree(1).build())
                .atom(PatternAtom.builder("c1").element("C").charge(0).build())
                .atom(PatternAtom.builder("c2").element("C").charge(0).implicitHydrogens(1, 3).build())
                .bond("o", "c1", 1)
                .bond("c1", "c2", 1)
                .build();
    }

    /**
     * Aromatic chlorination: Ar-H + Cl2 -> Ar-Cl + HCl.
     * Substrate slot 0 is the aromatic substrate, slot 1 is Cl2. The ring
     * neighbour labels are retained so the untouched substrate skeleton is
     * carried into the product: the same template therefore gives different
     * products for benzene, toluene and phenol.
     */
    public static ReactionTemplate aromaticChlorination()
    {
        return ReactionTemplate.builder("aromatic_chlorination", "Aromatic chlorination")
                .description("Ar-H + Cl2 -> Ar-Cl + HCl (example template; FeCl3 conditions)")
                .substrate("ring", aromaticRingCH(), 0)
                .substrate("halogen", chlorineMolecule(), 1)
                .map("c", "p_c")
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .map("cl1", "p_cl")
                .addBond("p_c", "p_cl", 1)
                .changeImplicitHydrogens("p_c", -1)
                .byproduct("hydrogen_chloride", hydrogenChloride())
                .conditions(ReactionConditions.temperature(280.0, 400.0).withCatalyst("FeCl3"))
                .build();
    }

    /** Alkene hydrogenation: C=C + H2 -> C-C with two new C-H bonds. */
    public static ReactionTemplate alkeneHydrogenation()
    {
        return ReactionTemplate.builder("alkene_hydrogenation", "Alkene hydrogenation")
                .description("C=C + H2 -> H-C-C-H (example template; Ni conditions)")
                .substrate("alkene", alkene(), 0)
                .substrate("hydrogen", hydrogenMolecule(), 1)
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .map("h1", "p_h1")
                .map("h2", "p_h2")
                .setBondOrder("p_c1", "p_c2", 1)
                .removeBond("p_h1", "p_h2")
                .addBond("p_c1", "p_h1", 1)
                .addBond("p_c2", "p_h2", 1)
                .conditions(ReactionConditions.temperature(300.0, 350.0).withCatalyst("Ni"))
                .build();
    }

    /** Alcohol dehydration: R-CH2-CH2-OH -> R-CH=CH2 + H2O. */
    public static ReactionTemplate alcoholDehydration()
    {
        return ReactionTemplate.builder("alcohol_dehydration", "Alcohol dehydration")
                .description("C-C-O-H -> C=C + H2O (example template; H2SO4 conditions)")
                .substrate("alcohol", alcoholOH(), 0)
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .setBondOrder("p_c1", "p_c2", 2)
                .changeImplicitHydrogens("p_c2", -1)
                .byproduct("water", water())
                .conditions(ReactionConditions.temperature(450.0, 550.0).withCatalyst("H2SO4"))
                .build();
    }

    /** Byproduct graph for hydrogen chloride; normalization folds the terminal H onto Cl. */
    public static MolecularGraph hydrogenChloride()
    {
        return MolecularGraph.builder().atom("H").atom("Cl").bond(0, 1, 1).build();
    }

    /** Byproduct graph for water. */
    public static MolecularGraph water()
    {
        return MolecularGraph.builder().atom("O").atom("H").atom("H").bond(0, 1, 1).bond(0, 2, 1).build();
    }
}
