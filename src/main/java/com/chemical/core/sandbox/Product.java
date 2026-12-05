package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Map;
import java.util.Optional;

/**
 * One graph-side product of a template application (main product or declared
 * byproduct), normalized and mapped to the registered species catalog by
 * canonical structure key.
 *
 * <p>Registration status is explicit: a generated structure that is not
 * registered in the catalog is still returned with its computed formula and
 * graph, but {@link #speciesId()}/{@link #descriptor()} stay empty and
 * {@link #properties()} is an empty map. The sandbox never fabricates physical
 * properties for unregistered structures.</p>
 */
public record Product(Role role,
                      MolecularGraph graph,
                      MolecularFormula formula,
                      CanonicalStructure canonical,
                      Optional<SpeciesId> speciesId,
                      Optional<SpeciesDescriptor> descriptor)
{
    public enum Role
    {
        MAIN,
        BYPRODUCT
    }

    public enum RegistrationStatus
    {
        REGISTERED,
        UNREGISTERED
    }

    public Product
    {
        if (role == null) throw new SandboxException("product role must not be null");
        if (graph == null) throw new SandboxException("product graph must not be null");
        if (formula == null) throw new SandboxException("product formula must not be null");
        if (canonical == null) throw new SandboxException("product canonical structure must not be null");
        speciesId = speciesId == null ? Optional.empty() : speciesId;
        descriptor = descriptor == null ? Optional.empty() : descriptor;
    }

    public boolean registered()
    {
        return speciesId.isPresent();
    }

    public RegistrationStatus registrationStatus()
    {
        return registered() ? RegistrationStatus.REGISTERED : RegistrationStatus.UNREGISTERED;
    }

    public String canonicalKey()
    {
        return canonical.key();
    }

    /** Registered properties only; empty for unregistered structures (never fabricated). */
    public Map<String, PropertyValue> properties()
    {
        return descriptor.map(SpeciesDescriptor::properties).orElse(Map.of());
    }

    public Optional<PropertyValue> property(String name)
    {
        return descriptor.flatMap(value -> value.property(name));
    }

    @Override
    public String toString()
    {
        return role + "{" + formula.hillFormula() + (registered() ? " -> " + speciesId.get() : " (unregistered)")
                + ", key=" + canonicalKey() + '}';
    }
}
