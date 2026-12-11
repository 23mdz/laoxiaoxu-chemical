package com.chemical.core.reaction.sandbox;

/**
 * Authored capability tag used by the sandbox to match templates.
 *
 * <p>The network never branches on a literal species id: a template asks for a
 * capability such as {@link #ACID} and any species tagged with it can fill the
 * slot. A species may carry several capabilities (for example hydrochloric
 * acid is both {@link #ACID} and {@link #HALIDE}). Tags are data provenance,
 * not a prediction: they must be declared by the data layer and are never
 * inferred from a name or formula.</p>
 */
public enum SpeciesCapability
{
    ACID,
    BASE,
    STRONG_ACID,
    STRONG_BASE,
    SALT,
    WATER,
    OXIDIZER,
    REDUCER,
    METAL,
    SILVER,
    HALIDE,
    CHLORIDE,
    CHLORINE_GAS,
    GAS,
    PRECIPITATE,
    CHELATOR,
    SOLVENT,
    ORGANIC,
    ELECTROLYTE,
    /** A carbonate/ore feed that decomposes on heating (calcination). */
    CALCINATION_FEED,
    /** A solid carbonate that releases CO2 when attacked by acid (gas evolution). */
    CARBONATE_SOLID,
    /** A combustible species that reacts with an oxidizer in a combustion template. */
    FUEL,
    /** A triglyceride/fat feed for saponification. */
    FAT,
    /** A strong alkali (caustic) that hydrolyses a fat. */
    CAUSTIC,
    /** A solid basic oxide (quicklime, CaO) that slakes with water. */
    QUICKLIME,
    /** Hydrated/slaked lime (Ca(OH)2) that carbonates with CO2. */
    SLAKED_LIME,
    /** Elemental sulfur feed for combustion to sulfur dioxide. */
    SULFUR,
    /** Sulfur dioxide: the combustion product and the SO2 oxidation feed. */
    SULFUR_DIOXIDE,
    /** Sulfur trioxide: the acidic oxide hydrated to sulfuric acid. */
    SULFUR_TRIOXIDE,
    /**
     * Hydrochloric acid: the chloride acid of the acid-carbonate gas evolution
     * template. The generic {@link #ACID} tag cannot discriminate it from a
     * carbon-bearing acid such as carbonic acid, which is not atom-balanced by
     * that template.
     */
    HYDROCHLORIC_ACID,
    /**
     * Carbon dioxide: the only gas the carbon-bearing gas slots accept. The
     * generic {@link #GAS} tag also matches hydrogen/oxygen, which the lime
     * carbonation and CO2 hydration/absorption templates would convert into
     * calcium carbonate or carbonic acid without a carbon source (observed as
     * mass/carbon creation in the B2b retest).
     */
    CARBON_DIOXIDE
}
