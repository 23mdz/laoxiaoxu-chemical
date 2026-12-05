package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi;

import java.util.Optional;

/**
 * A reactant graph supplied to {@link MolecularGraphTransformation}: the graph
 * itself plus an optional registered species identity for provenance/reporting.
 */
public record Reactant(MolecularGraph graph, Optional<SpeciesApi.SpeciesId> speciesId)
{
    public Reactant
    {
        if (graph == null) throw new SandboxException("reactant graph must not be null");
        speciesId = speciesId == null ? Optional.empty() : speciesId;
    }

    public static Reactant of(MolecularGraph graph)
    {
        return new Reactant(graph, Optional.empty());
    }

    public static Reactant of(SpeciesApi.SpeciesId speciesId, MolecularGraph graph)
    {
        if (speciesId == null) throw new SandboxException("reactant species id must not be null");
        return new Reactant(graph, Optional.of(speciesId));
    }

    /** Builds a reactant from a catalog descriptor that must carry a structure graph. */
    public static Reactant of(SpeciesApi.SpeciesDescriptor descriptor)
    {
        if (descriptor == null) throw new SandboxException("species descriptor must not be null");
        SpeciesApi.MolecularGraph speciesGraph = descriptor.graph()
                .orElseThrow(() -> new SandboxException("species " + descriptor.id()
                        + " has no structure graph and cannot be used as a sandbox reactant"));
        return new Reactant(SpeciesGraphAdapter.fromSpecies(speciesGraph), Optional.of(descriptor.id()));
    }

    public String describe()
    {
        return speciesId.map(SpeciesApi.SpeciesId::value)
                .orElseGet(() -> graph.formula().hillFormula());
    }
}
