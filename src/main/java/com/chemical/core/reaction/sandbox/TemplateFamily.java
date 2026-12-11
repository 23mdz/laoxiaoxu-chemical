package com.chemical.core.reaction.sandbox;

/**
 * Generic model family a {@link ReactionTemplate} belongs to.
 *
 * <p>The families are deliberately coarse: a family groups templates that share
 * the same conservation logic (for example acid/base neutralization), while
 * concrete chemistry stays in the template implementation. New families are
 * added here only when a template cannot be expressed by an existing one.</p>
 */
public enum TemplateFamily
{
    /** Proton transfer between an acid and a base, producing salt and water. */
    ACID_BASE,
    /** Soluble ions combining into a solid phase. */
    PRECIPITATION,
    /** Electron transfer between an oxidizer and a reducer. */
    REDOX,
    /** Ligand binding to a central ion. */
    COMPLEXATION,
    /** Water-mediated cleavage of a species. */
    HYDROLYSIS,
    /** Formation of a gaseous product from dissolved species. */
    GAS_EVOLUTION,
    /** A metal displacing another metal from a salt. */
    DISPLACEMENT,
    /** Double displacement (ion exchange) between two salts. */
    METATHESIS,
    /** Thermal or chemical breakdown of one species into simpler ones. */
    DECOMPOSITION,
    /** Oxidation of a fuel by oxygen with heat release. */
    COMBUSTION,
    /** Electrode-driven conversion. */
    ELECTROLYSIS,
    /** Chain growth of monomers into oligomers or polymers. */
    POLYMERIZATION,
    /** A gas dissolving into a liquid phase (absorption). */
    GAS_ABSORPTION,
    /** A solid dissociating back into solvated ions. */
    DISSOLUTION,
    /** A fat hydrolysed by a caustic into soap and glycerin. */
    SAPONIFICATION
}
