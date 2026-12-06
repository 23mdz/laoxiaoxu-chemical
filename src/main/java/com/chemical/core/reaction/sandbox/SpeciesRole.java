package com.chemical.core.reaction.sandbox;

/**
 * Role a species slot plays inside a {@link ReactionTemplate}.
 *
 * <p>Reactant slots are consumed according to their stoichiometry. Catalyst
 * slots only require the species to be present; the network never consumes
 * them, so a catalyst can take part in many candidates.</p>
 *
 * <p>Product species are not slots: a template derives them in
 * {@link ReactionTemplate#instantiate}. Keeping products out of the slot list
 * prevents a product that is already in the vessel from being matched as a
 * reactant.</p>
 */
public enum SpeciesRole
{
    REACTANT,
    CATALYST
}
