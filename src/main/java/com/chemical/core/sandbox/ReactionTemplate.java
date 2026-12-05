package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Declarative reaction template for the P3.6 structure sandbox.
 *
 * <p>A template consists of:</p>
 * <ul>
 *   <li>substrate slots ({@link SubstratePattern}) that must all match one
 *   reactant graph each;</li>
 *   <li>explicit atom mappings ({@link AtomMapping}) from matched pattern atoms
 *   to product labels; unmatched matched atoms are consumed;</li>
 *   <li>new product atoms ({@link NewAtom}), bond edits ({@link BondEdit}) and
 *   atom-state edits ({@link AtomEdit}) in product-label space;</li>
 *   <li>optional byproducts ({@link Byproduct});</li>
 *   <li>applicability conditions ({@link ReactionConditions}).</li>
 * </ul>
 *
 * <p>Applying a template is <em>not</em> reaction prediction: only explicitly
 * authored templates are applied to explicitly supplied reactant graphs. A
 * template is intended to be reusable across substrates (the ring pattern of
 * the example aromatic chlorination matches benzene, toluene and phenol and
 * the products differ because the untouched rest of the substrate is carried
 * over).</p>
 *
 * <p>Definition-time validation rejects ambiguous definitions (unknown labels,
 * duplicate mappings/product labels, duplicate slot keys, duplicate pattern
 * labels across slots). Chemical validity of the products is checked when the
 * template is applied, against the specific substrate.</p>
 */
public final class ReactionTemplate
{
    private final String id;
    private final String name;
    private final String description;
    private final List<SubstratePattern> substrates;
    private final List<AtomMapping> atomMappings;
    private final List<NewAtom> newAtoms;
    private final List<BondEdit> bondEdits;
    private final List<AtomEdit> atomEdits;
    private final List<Byproduct> byproducts;
    private final ReactionConditions conditions;
    private final Map<String, String> substrateToProduct;
    private final Set<String> productLabels;

    public ReactionTemplate(String id,
                            String name,
                            String description,
                            List<SubstratePattern> substrates,
                            List<AtomMapping> atomMappings,
                            List<NewAtom> newAtoms,
                            List<BondEdit> bondEdits,
                            List<AtomEdit> atomEdits,
                            List<Byproduct> byproducts,
                            ReactionConditions conditions)
    {
        if (id == null || id.isBlank())
            throw new SandboxException("reaction template id must not be blank");
        if (name == null || name.isBlank())
            throw new SandboxException("reaction template name must not be blank");
        if (substrates == null || substrates.isEmpty())
            throw new SandboxException("reaction template '" + id + "' needs at least one substrate slot");
        this.id = id;
        this.name = name;
        this.description = description == null ? "" : description;
        this.substrates = List.copyOf(substrates);
        this.atomMappings = atomMappings == null ? List.of() : List.copyOf(atomMappings);
        this.newAtoms = newAtoms == null ? List.of() : List.copyOf(newAtoms);
        this.bondEdits = bondEdits == null ? List.of() : List.copyOf(bondEdits);
        this.atomEdits = atomEdits == null ? List.of() : List.copyOf(atomEdits);
        this.byproducts = byproducts == null ? List.of() : List.copyOf(byproducts);
        this.conditions = conditions == null ? ReactionConditions.unbounded() : conditions;

        Set<String> slotKeys = new LinkedHashSet<>();
        Set<String> patternLabels = new LinkedHashSet<>();
        for (SubstratePattern substrate : this.substrates)
        {
            if (substrate == null)
                throw new SandboxException("reaction template '" + id + "' contains a null substrate slot");
            if (!slotKeys.add(substrate.key()))
                throw new SandboxException("reaction template '" + id + "' has duplicate substrate slot '"
                        + substrate.key() + "'");
            for (String label : substrate.pattern().labels())
            {
                if (!patternLabels.add(label))
                    throw new SandboxException("reaction template '" + id
                            + "' reuses substrate pattern atom label '" + label
                            + "' across slots; labels must be globally unique");
            }
        }

        Map<String, String> mapping = new LinkedHashMap<>();
        Map<String, String> productOwners = new LinkedHashMap<>();
        for (AtomMapping entry : this.atomMappings)
        {
            if (entry == null)
                throw new SandboxException("reaction template '" + id + "' contains a null atom mapping");
            if (!patternLabels.contains(entry.substrateAtom()))
                throw new SandboxException("reaction template '" + id + "' maps unknown substrate atom '"
                        + entry.substrateAtom() + "'");
            if (mapping.put(entry.substrateAtom(), entry.productAtom()) != null)
                throw new SandboxException("reaction template '" + id + "' maps substrate atom '"
                        + entry.substrateAtom() + "' twice");
            if (productOwners.put(entry.productAtom(), entry.substrateAtom()) != null)
                throw new SandboxException("reaction template '" + id + "' maps two substrate atoms to product label '"
                        + entry.productAtom() + "'");
        }
        this.substrateToProduct = Collections.unmodifiableMap(mapping);

        Set<String> products = new LinkedHashSet<>(productOwners.keySet());
        for (NewAtom atom : this.newAtoms)
        {
            if (atom == null)
                throw new SandboxException("reaction template '" + id + "' contains a null new atom");
            if (!products.add(atom.label()))
                throw new SandboxException("reaction template '" + id + "' declares duplicate product atom '"
                        + atom.label() + "'");
        }
        this.productLabels = Collections.unmodifiableSet(products);

        for (BondEdit edit : this.bondEdits)
        {
            if (edit == null)
                throw new SandboxException("reaction template '" + id + "' contains a null bond edit");
            requireProductLabel(id, edit.first());
            requireProductLabel(id, edit.second());
            if (edit.first().equals(edit.second()))
                throw new SandboxException("reaction template '" + id + "' bond edit uses the same label twice: "
                        + edit.first());
        }
        for (AtomEdit edit : this.atomEdits)
        {
            if (edit == null)
                throw new SandboxException("reaction template '" + id + "' contains a null atom edit");
            requireProductLabel(id, edit.atom());
        }
        Set<String> byproductIds = new LinkedHashSet<>();
        for (Byproduct byproduct : this.byproducts)
        {
            if (byproduct == null)
                throw new SandboxException("reaction template '" + id + "' contains a null byproduct");
            if (!byproductIds.add(byproduct.id()))
                throw new SandboxException("reaction template '" + id + "' has duplicate byproduct '"
                        + byproduct.id() + "'");
        }
    }

    private void requireProductLabel(String templateId, String label)
    {
        if (!productLabels.contains(label))
            throw new SandboxException("reaction template '" + templateId
                    + "' references unknown product atom label '" + label + "'");
    }

    public static Builder builder(String id, String name)
    {
        return new Builder(id, name);
    }

    public String id()
    {
        return id;
    }

    public String name()
    {
        return name;
    }

    public String description()
    {
        return description;
    }

    public List<SubstratePattern> substrates()
    {
        return substrates;
    }

    public List<AtomMapping> atomMappings()
    {
        return atomMappings;
    }

    public Map<String, String> substrateToProduct()
    {
        return substrateToProduct;
    }

    public List<NewAtom> newAtoms()
    {
        return newAtoms;
    }

    public List<BondEdit> bondEdits()
    {
        return bondEdits;
    }

    public List<AtomEdit> atomEdits()
    {
        return atomEdits;
    }

    public List<Byproduct> byproducts()
    {
        return byproducts;
    }

    public ReactionConditions conditions()
    {
        return conditions;
    }

    public Set<String> productLabels()
    {
        return productLabels;
    }

    public Set<String> substrateAtomLabels()
    {
        Set<String> labels = new LinkedHashSet<>();
        for (SubstratePattern substrate : substrates) labels.addAll(substrate.pattern().labels());
        return Collections.unmodifiableSet(labels);
    }

    @Override
    public String toString()
    {
        return "ReactionTemplate{" + id + ", substrates=" + substrates.size()
                + ", mappings=" + atomMappings.size() + ", bondEdits=" + bondEdits.size()
                + ", atomEdits=" + atomEdits.size() + ", byproducts=" + byproducts.size()
                + ", " + conditions.describe() + '}';
    }

    /** Fluent builder; validation happens in {@link #build()}. */
    public static final class Builder
    {
        private final String id;
        private final String name;
        private String description = "";
        private final List<SubstratePattern> substrates = new ArrayList<>();
        private final List<AtomMapping> atomMappings = new ArrayList<>();
        private final List<NewAtom> newAtoms = new ArrayList<>();
        private final List<BondEdit> bondEdits = new ArrayList<>();
        private final List<AtomEdit> atomEdits = new ArrayList<>();
        private final List<Byproduct> byproducts = new ArrayList<>();
        private ReactionConditions conditions = ReactionConditions.unbounded();

        private Builder(String id, String name)
        {
            this.id = id;
            this.name = name;
        }

        public Builder description(String value)
        {
            this.description = value == null ? "" : value;
            return this;
        }

        public Builder substrate(String key, FunctionalGroupPattern pattern)
        {
            substrates.add(SubstratePattern.of(key, pattern));
            return this;
        }

        public Builder substrate(String key, FunctionalGroupPattern pattern, int reactantIndex)
        {
            substrates.add(SubstratePattern.of(key, pattern, reactantIndex));
            return this;
        }

        public Builder map(String substrateAtom, String productAtom)
        {
            atomMappings.add(new AtomMapping(substrateAtom, productAtom));
            return this;
        }

        public Builder newAtom(String label, Atom atom)
        {
            newAtoms.add(new NewAtom(label, atom));
            return this;
        }

        public Builder newAtom(String label, String element)
        {
            return newAtom(label, Atom.of(element));
        }

        public Builder addBond(String first, String second, int order)
        {
            bondEdits.add(new BondEdit.Add(first, second, order));
            return this;
        }

        public Builder removeBond(String first, String second)
        {
            bondEdits.add(new BondEdit.Remove(first, second));
            return this;
        }

        public Builder setBondOrder(String first, String second, int order)
        {
            bondEdits.add(new BondEdit.SetOrder(first, second, order));
            return this;
        }

        public Builder changeImplicitHydrogens(String productAtom, int delta)
        {
            atomEdits.add(new AtomEdit.ChangeImplicitHydrogens(productAtom, delta));
            return this;
        }

        public Builder changeFormalCharge(String productAtom, int delta)
        {
            atomEdits.add(new AtomEdit.ChangeFormalCharge(productAtom, delta));
            return this;
        }

        public Builder byproduct(String id, MolecularGraph graph)
        {
            byproducts.add(new Byproduct(id, graph));
            return this;
        }

        public Builder conditions(ReactionConditions value)
        {
            this.conditions = value == null ? ReactionConditions.unbounded() : value;
            return this;
        }

        public ReactionTemplate build()
        {
            return new ReactionTemplate(id, name, description, substrates, atomMappings, newAtoms,
                    bondEdits, atomEdits, byproducts, conditions);
        }
    }
}
