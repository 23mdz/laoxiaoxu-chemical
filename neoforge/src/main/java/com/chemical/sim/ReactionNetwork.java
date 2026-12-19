package com.chemical.sim;

import java.util.List;
import java.util.Map;

/**
 * A reaction network compiled to dense arrays for the hot path:
 *
 * <pre>
 *   stoich[j][i]        stoichiometric coefficient of species i in reaction j
 *                       (negative = reactant, positive = product)
 *   order[j][i]         rate-law exponent of species i in reaction j, including
 *                       catalyst exponents (catalysts never enter stoich)
 *   preExponential[j]   Arrhenius A
 *   activation[j]       Ea, J/mol
 *   enthalpy[j]         dH, J/mol of extent (negative = exothermic)
 *   gas[i]              true when species i uses the gas-activity rate law
 *   decayRate[i]        first-order deactivation rate k_d at the 298.15 K
 *                       reference, 1/s (0 = stable)
 *   decayEa[i]          deactivation activation energy of species i, J/mol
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
    private final boolean[] gas;
    private final boolean anyGas;
    private final double[] decayRate;
    private final double[] decayEa;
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
        this.gas = new boolean[speciesCount];

        Map<String, Integer> idx = new java.util.LinkedHashMap<>();
        boolean hasGas = false;
        for (int i = 0; i < speciesCount; i++)
        {
            Species s = species.get(i);
            if (idx.putIfAbsent(s.id(), i) != null)
                throw new IllegalArgumentException("duplicate species " + s.id());
            speciesIds[i] = s.id();
            molarMass[i] = s.molarMass();
            molarHeatCapacity[i] = s.molarHeatCapacity();
            gas[i] = s.gas();
            hasGas |= s.gas();
        }
        this.anyGas = hasGas;
        this.index = java.util.Collections.unmodifiableMap(idx);

        this.stoich = new double[reactionCount][speciesCount];
        this.order = new double[reactionCount][speciesCount];
        this.preExponential = new double[reactionCount];
        this.activationEnergy = new double[reactionCount];
        this.enthalpy = new double[reactionCount];
        this.decayRate = new double[speciesCount];
        this.decayEa = new double[speciesCount];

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
            // catalyst exponents multiply the same rate law but never the
            // stoichiometric matrix, so the species is not consumed by the step
            for (var entry : reaction.catalystOrders().entrySet())
                order[j][indexOf(entry.getKey())] += Math.max(0.0, entry.getValue());
            // species-level deactivation: the strongest reference (298.15 K)
            // rate wins when the same catalyst is shared by several reactions
            for (var entry : reaction.deactivations().entrySet())
            {
                int i = indexOf(entry.getKey());
                double[] pair = entry.getValue();
                if (pair[0] > decayRate[i])
                {
                    decayRate[i] = pair[0];
                    decayEa[i] = pair[1];
                }
            }
        }
    }

    private void validate(ReactionSpec reaction)
    {
        if (reaction.reactants().isEmpty()) throw new IllegalArgumentException("no reactants");
        // products may be empty (pure consumption, e.g. evaporation / drying)
        for (String id : reaction.reactants().keySet())
            if (!index.containsKey(id))
                throw new IllegalArgumentException("reaction " + reaction.id() + " uses unknown " + id);
        for (String id : reaction.products().keySet())
            if (!index.containsKey(id))
                throw new IllegalArgumentException("reaction " + reaction.id() + " uses unknown " + id);
        for (String id : reaction.orders().keySet())
            if (!index.containsKey(id))
                throw new IllegalArgumentException("reaction " + reaction.id() + " orders unknown " + id);
        for (String id : reaction.catalystOrders().keySet())
            if (!index.containsKey(id))
                throw new IllegalArgumentException("reaction " + reaction.id()
                        + " catalyst-orders unknown " + id);
        for (String id : reaction.deactivations().keySet())
            if (!index.containsKey(id))
                throw new IllegalArgumentException("reaction " + reaction.id()
                        + " deactivates unknown " + id);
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

    /**
     * V20 P4c: updates the heat capacity of one species (J/(mol*K)) for the
     * energy balance. Only finite positive values are accepted so a missing
     * thermo datum can never zero out the holdup heat capacity.
     */
    public void setMolarHeatCapacity(int i, double value)
    {
        if (i < 0 || i >= speciesCount) throw new IllegalArgumentException("species index " + i);
        if (!Double.isFinite(value) || value <= 0.0)
            throw new IllegalArgumentException("heat capacity must be finite and > 0, got " + value);
        molarHeatCapacity[i] = value;
    }

    public double[] molarMasses()
    {
        return molarMass;
    }

    public double[] molarHeatCapacities()
    {
        return molarHeatCapacity;
    }

    /** True when species {@code i} is a gas and rates use its activity. */
    public boolean gas(int i)
    {
        return gas[i];
    }

    /** Gas flags indexed by species. */
    public boolean[] gasFlags()
    {
        return gas;
    }

    /** True when at least one species is a gas (pressure coupling engaged). */
    public boolean hasGas()
    {
        return anyGas;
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

    /**
     * First-order deactivation rate constants per species at the 298.15 K
     * reference, 1/s (0 = stable). The temperature dependence is applied by
     * {@link Derivatives} with the relative Arrhenius form
     * {@code k_d(T) = k0 * exp(-Ea/R * (1/T - 1/298.15))}, so this value is the
     * decay rate at 25 C, exactly like the data-pack reaction rate constants.
     */
    public double[] decayRatePerSecond()
    {
        return decayRate;
    }

    /** Deactivation activation energies per species, J/mol. */
    public double[] decayActivationEnergy()
    {
        return decayEa;
    }

    /** Deactivation activation energies per species, J/mol. */
    public double[] decayEa()
    {
        return decayEa;
    }

    /** True when species {@code i} deactivates (first-order decay declared). */
    public boolean decays(int i)
    {
        return decayRate[i] > 0;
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
