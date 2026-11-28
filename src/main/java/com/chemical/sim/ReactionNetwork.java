package com.chemical.sim;

import java.util.List;
import java.util.Map;

/**
 * A reaction network compiled to dense arrays for the hot path:
 *
 * <pre>
 *   stoich[j][i]        stoichiometric coefficient of species i in reaction j
 *                       (negative = reactant, positive = product)
 *   order[j][i]         rate-law exponent of species i in reaction j
 *   preExponential[j]   Arrhenius A
 *   activation[j]       Ea, J/mol
 *   enthalpy[j]         dH, J/mol of extent (negative = exothermic)
 * </pre>
 *
 * <p>Maps are only used during construction; {@link Derivatives} and the
 * integrators never touch a Map or allocate.</p>
 */
public final class ReactionNetwork
{
    private final int speciesCount;
    private final int reactionCount;
    private final String[] speciesIds;
    private final double[] molarMass;
    private final double[] molarHeatCapacity;
    private final double[][] stoich;
    private final double[][] order;
    private final double[] preExponential;
    private final double[] activationEnergy;
    private final double[] enthalpy;
    private final Map<String, Integer> index;

    public ReactionNetwork(List<Species> species, List<ReactionSpec> reactions)
    {
        if (species == null || species.isEmpty())
            throw new IllegalArgumentException("network needs at least one species");
        List<ReactionSpec> specs = reactions == null ? List.of() : reactions;
        this.speciesCount = species.size();
        this.reactionCount = specs.size();
        this.speciesIds = new String[speciesCount];
        this.molarMass = new double[speciesCount];
        this.molarHeatCapacity = new double[speciesCount];

        Map<String, Integer> idx = new java.util.LinkedHashMap<>();
        for (int i = 0; i < speciesCount; i++)
        {
            Species s = species.get(i);
            if (idx.putIfAbsent(s.id(), i) != null)
                throw new IllegalArgumentException("duplicate species " + s.id());
            speciesIds[i] = s.id();
            molarMass[i] = s.molarMass();
            molarHeatCapacity[i] = s.molarHeatCapacity();
        }
        this.index = java.util.Collections.unmodifiableMap(idx);

        this.stoich = new double[reactionCount][speciesCount];
        this.order = new double[reactionCount][speciesCount];
        this.preExponential = new double[reactionCount];
        this.activationEnergy = new double[reactionCount];
        this.enthalpy = new double[reactionCount];

        for (int j = 0; j < reactionCount; j++)
        {
            ReactionSpec reaction = specs.get(j);
            validate(reaction);
            preExponential[j] = reaction.preExponential();
            activationEnergy[j] = reaction.activationEnergyJPerMol();
            enthalpy[j] = reaction.enthalpyJPerMol();
            for (var entry : reaction.reactants().entrySet())
                stoich[j][indexOf(entry.getKey())] -= entry.getValue();
            for (var entry : reaction.products().entrySet())
                stoich[j][indexOf(entry.getKey())] += entry.getValue();
            for (var entry : reaction.orders().entrySet())
                order[j][indexOf(entry.getKey())] = Math.max(0.0, entry.getValue());
        }
    }

    private void validate(ReactionSpec reaction)
    {
        if (reaction.reactants().isEmpty()) throw new IllegalArgumentException("no reactants");
        if (reaction.products().isEmpty()) throw new IllegalArgumentException("no products");
        for (String id : reaction.reactants().keySet())
            if (!index.containsKey(id))
                throw new IllegalArgumentException("reaction " + reaction.id() + " uses unknown " + id);
        for (String id : reaction.products().keySet())
            if (!index.containsKey(id))
                throw new IllegalArgumentException("reaction " + reaction.id() + " uses unknown " + id);
    }

    // ------------------------------------------------------------ accessors ----

    public int speciesCount()
    {
        return speciesCount;
    }

    public int reactionCount()
    {
        return reactionCount;
    }

    public String[] speciesIds()
    {
        return speciesIds;
    }

    public double molarMass(int i)
    {
        return molarMass[i];
    }

    public double molarHeatCapacity(int i)
    {
        return molarHeatCapacity[i];
    }

    public double[] molarMasses()
    {
        return molarMass;
    }

    public double[] molarHeatCapacities()
    {
        return molarHeatCapacity;
    }

    /** Direct (read-only by convention) stoichiometric matrix [reaction][species]. */
    public double[][] stoichiometry()
    {
        return stoich;
    }

    public double[] preExponential()
    {
        return preExponential;
    }

    public double[] activationEnergy()
    {
        return activationEnergy;
    }

    public double[] enthalpy()
    {
        return enthalpy;
    }

    public double orderExponent(int reaction, int species)
    {
        return order[reaction][species];
    }

    public int indexOf(String id)
    {
        Integer i = index.get(id);
        if (i == null) throw new IllegalArgumentException("unknown species " + id);
        return i;
    }

    public boolean contains(String id)
    {
        return index.containsKey(id);
    }

    public List<String> ids()
    {
        return List.of(speciesIds);
    }
}
