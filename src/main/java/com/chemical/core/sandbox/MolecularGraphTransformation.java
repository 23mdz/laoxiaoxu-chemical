package com.chemical.core.sandbox;

import com.chemical.core.species.AutoSpeciesRegistry;
import com.chemical.core.species.SpeciesApi.SpeciesCatalog;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Applies {@link ReactionTemplate}s to explicit reactant graphs and returns
 * normalized, conserved products mapped onto a registered
 * {@link SpeciesCatalog}.
 *
 * <p>Pipeline for every {@link ReactionSite}:</p>
 * <ol>
 *   <li>normalize each reactant (fold explicit terminal H into implicit H),</li>
 *   <li>match all substrate slots on the union graph of the supplied reactants
 *   (a slot always matches within one reactant; unused reactants are not
 *   merged into the product),</li>
 *   <li>retain spectator atoms of the participating reactants, keep mapped
 *   pattern atoms under their product labels, drop unmapped matched atoms and
 *   materialize new atoms,</li>
 *   <li>apply bond edits in declaration order (add / remove / change order),
 *   then atom edits (implicit-H / formal-charge deltas),</li>
 *   <li>split the product into connected components, normalize each component
 *   and each declared byproduct, validate common valences,</li>
 *   <li>check element/mass/charge conservation for the participating reactants
 *   versus all product components plus byproducts,</li>
 *   <li>canonicalize and deduplicate products by (role, canonical key), then map
 *   each canonical key onto the catalog index.</li>
 * </ol>
 *
 * <p>Determinism: slot matches are sorted by the matcher, sites are enumerated
 * in slot order, components preserve atom order and products are sorted by role
 * then canonical key. Symmetry-equivalent sites can therefore produce the same
 * product repeatedly, but the distinct product list is stable. Nothing here
 * predicts unknown reactions; only authored templates are applied to authored
 * or registered structures. No quantum/DFT/MD and no full stereochemistry.</p>
 */
public final class MolecularGraphTransformation
{
    private final SpeciesStructureIndex catalogIndex;
    private final FunctionalGroupMatcher matcher;

    public MolecularGraphTransformation(SpeciesCatalog catalog)
    {
        this(catalog == null ? SpeciesStructureIndex.empty() : SpeciesStructureIndex.of(catalog),
                new FunctionalGroupMatcher());
    }

    public MolecularGraphTransformation(SpeciesStructureIndex catalogIndex, FunctionalGroupMatcher matcher)
    {
        if (catalogIndex == null) throw new SandboxException("catalog index must not be null");
        if (matcher == null) throw new SandboxException("matcher must not be null");
        this.catalogIndex = catalogIndex;
        this.matcher = matcher;
    }

    /** Transformation that never maps products to a catalog (all unregistered). */
    public static MolecularGraphTransformation withoutCatalog()
    {
        return new MolecularGraphTransformation(SpeciesStructureIndex.empty(), new FunctionalGroupMatcher());
    }

    public SpeciesStructureIndex catalogIndex()
    {
        return catalogIndex;
    }

    public FunctionalGroupMatcher matcher()
    {
        return matcher;
    }

    public TransformationRun apply(ReactionTemplate template, List<Reactant> reactants)
    {        if (template == null) throw new SandboxException("reaction template must not be null");
        List<Reactant> inputs = reactants == null ? List.of() : new ArrayList<>(reactants);
        for (Reactant reactant : inputs)
            if (reactant == null) throw new SandboxException("reactant list contains null");
        if (inputs.isEmpty())
            return new TransformationRun(template, List.copyOf(inputs), List.of(), List.of(), List.of());

        Union union = Union.build(inputs);
        List<List<SubstrateMatch>> slotMatches = new ArrayList<>();
        for (SubstratePattern slot : template.substrates())
        {
            List<PatternMatch> rawMatches = matcher.match(union.graph, slot.pattern());
            List<SubstrateMatch> matches = new ArrayList<>();
            for (PatternMatch rawMatch : rawMatches)
            {
                int owner = -1;
                boolean singleReactant = true;
                for (int unionIndex : rawMatch.atoms().values())
                {
                    if (owner < 0)
                    {
                        owner = union.owner[unionIndex];
                    }
                    else if (owner != union.owner[unionIndex])
                    {
                        singleReactant = false;
                        break;
                    }
                }
                if (!singleReactant) continue;
                if (!slot.matchesAnyReactant() && owner != slot.reactantIndex()) continue;
                int offset = union.offsets[owner];
                LinkedHashMap<String, Integer> atoms = new LinkedHashMap<>();
                LinkedHashMap<String, Integer> originalAtoms = new LinkedHashMap<>();
                LinkedHashMap<String, Integer> unionAtoms = new LinkedHashMap<>();
                for (Map.Entry<String, Integer> entry : rawMatch.atoms().entrySet())
                {
                    int unionIndex = entry.getValue();
                    atoms.put(entry.getKey(), unionIndex - offset);
                    originalAtoms.put(entry.getKey(), union.originalIndex[unionIndex]);
                    unionAtoms.put(entry.getKey(), unionIndex);
                }
                matches.add(new SubstrateMatch(slot.key(), owner, atoms, originalAtoms, unionAtoms));
            }
            if (matches.isEmpty())
                return new TransformationRun(template, List.copyOf(inputs), List.of(), List.of(), List.of());
            slotMatches.add(List.copyOf(matches));
        }

        List<ReactionSite> sites = enumerateSites(slotMatches);
        if (sites.isEmpty())
            return new TransformationRun(template, List.copyOf(inputs), List.of(), List.of(), List.of());

        List<SiteOutcome> outcomes = new ArrayList<>(sites.size());
        Map<String, Product> distinctProducts = new LinkedHashMap<>();
        List<Violation> failures = new ArrayList<>();
        for (ReactionSite site : sites)
        {
            SiteResult result = applySite(template, union, site);
            outcomes.add(new SiteOutcome(site, result.accepted, result.violations));
            if (result.accepted)
            {
                for (Product product : result.products)
                    distinctProducts.putIfAbsent(product.role().name() + "|" + product.canonicalKey(), product);
            }
            else
            {
                failures.addAll(result.violations);
            }
        }
        List<Product> products = new ArrayList<>(distinctProducts.values());
        products.sort(TransformationRun.productOrder());
        return new TransformationRun(template, List.copyOf(inputs), List.copyOf(outcomes),
                List.copyOf(products), List.copyOf(failures));
    }

    /**
     * Applies a template and auto-registers products that are unknown to the
     * hand-written catalog (V1.5 infinite sandbox). Each unregistered product is
     * canonicalized and valence-checked again by {@link AutoSpeciesRegistry};
     * resolved mappings replace the original product entries so the returned
     * run's products carry a species id/descriptor.
     *
     * <p>The registration is strict and atomic: if the template run reports any
     * violation (conservation, valence, template or empty structure), nothing is
     * registered; if any product fails registration, no product of the batch is
     * committed and the run is returned unchanged with the structured rejection
     * violations appended. Hand-written catalog structures always win over auto
     * ids. Build the next transformation from
     * {@link AutoSpeciesRegistry#catalogSnapshot()} (or use
     * {@link Reactant#of(SpeciesDescriptor)}) to chain a further conversion with
     * an auto product as reactant.</p>
     */
    public TransformationRun applyAndRegister(ReactionTemplate template,
                                              List<Reactant> reactants,
                                              AutoSpeciesRegistry registry)
    {
        if (registry == null) throw new SandboxException("auto species registry must not be null");
        return registry.registerProducts(apply(template, reactants));
    }

    /**
     * Applies a template only when its declared conditions permit the supplied
     * temperature/pressure. Otherwise the run contains a
     * {@link Violation.Kind#CONDITION} violation and no sites/products; it is
     * never silently applied outside its window.
     */
    public TransformationRun applyAt(ReactionTemplate template,
                                     List<Reactant> reactants,
                                     double temperatureK,
                                     double pressurePa)
    {
        if (template == null) throw new SandboxException("reaction template must not be null");
        List<Reactant> inputs = reactants == null ? List.of() : new ArrayList<>(reactants);
        if (!template.conditions().permits(temperatureK, pressurePa))
        {
            return new TransformationRun(template, List.copyOf(inputs), List.of(), List.of(),
                    List.of(new Violation(Violation.Kind.CONDITION,
                            "temperature " + temperatureK + " K / pressure " + pressurePa
                                    + " Pa outside template conditions (" + template.conditions().describe() + ")")));
        }
        return apply(template, inputs);
    }

    private static List<ReactionSite> enumerateSites(List<List<SubstrateMatch>> slotMatches)
    {
        List<List<SubstrateMatch>> combinations = new ArrayList<>();
        collectSites(0, slotMatches, new ArrayList<>(), new LinkedHashSet<>(), combinations);
        List<ReactionSite> sites = new ArrayList<>(combinations.size());
        for (int i = 0; i < combinations.size(); i++)
            sites.add(new ReactionSite(i, combinations.get(i)));
        return sites;
    }

    private static void collectSites(int depth,
                                     List<List<SubstrateMatch>> slotMatches,
                                     List<SubstrateMatch> current,
                                     Set<Integer> usedAtoms,
                                     List<List<SubstrateMatch>> combinations)
    {
        if (depth == slotMatches.size())
        {
            combinations.add(List.copyOf(current));
            return;
        }
        for (SubstrateMatch match : slotMatches.get(depth))
        {
            List<Integer> atomIndices = new ArrayList<>(match.unionAtoms().values());
            boolean clash = false;
            for (int atomIndex : atomIndices)
            {
                if (usedAtoms.contains(atomIndex))
                {
                    clash = true;
                    break;
                }
            }
            if (clash) continue;
            usedAtoms.addAll(atomIndices);
            current.add(match);
            collectSites(depth + 1, slotMatches, current, usedAtoms, combinations);
            current.remove(current.size() - 1);
            usedAtoms.removeAll(atomIndices);
        }
    }

    private SiteResult applySite(ReactionTemplate template, Union union, ReactionSite site)
    {
        List<Violation> violations = new ArrayList<>();
        TreeSet<Integer> participants = new TreeSet<>();
        Set<Integer> siteAtoms = new HashSet<>();
        Map<String, Integer> patternToUnion = new HashMap<>();
        for (SubstrateMatch match : site.matches())
        {
            participants.add(match.reactantIndex());
            for (Map.Entry<String, Integer> entry : match.unionAtoms().entrySet())
            {
                siteAtoms.add(entry.getValue());
                patternToUnion.put(entry.getKey(), entry.getValue());
            }
        }

        boolean[] retained = new boolean[union.graph.atomCount()];
        for (int atom = 0; atom < retained.length; atom++)
            if (participants.contains(union.owner[atom]) && !siteAtoms.contains(atom)) retained[atom] = true;
        for (AtomMapping mapping : template.atomMappings())
        {
            Integer unionIndex = patternToUnion.get(mapping.substrateAtom());
            if (unionIndex == null)
            {
                violations.add(new Violation(Violation.Kind.TEMPLATE,
                        "mapping substrate atom '" + mapping.substrateAtom() + "' was not matched by this site"));
                continue;
            }
            retained[unionIndex] = true;
        }
        if (!violations.isEmpty()) return SiteResult.rejected(violations);

        int[] unionToProduct = new int[union.graph.atomCount()];
        Arrays.fill(unionToProduct, -1);
        List<Atom> atoms = new ArrayList<>();
        for (int atom = 0; atom < retained.length; atom++)
        {
            if (!retained[atom]) continue;
            unionToProduct[atom] = atoms.size();
            atoms.add(union.graph.atom(atom));
        }
        Map<String, Integer> productLabels = new LinkedHashMap<>();
        for (AtomMapping mapping : template.atomMappings())
        {
            Integer unionIndex = patternToUnion.get(mapping.substrateAtom());
            productLabels.put(mapping.productAtom(), unionToProduct[unionIndex]);
        }
        for (NewAtom newAtom : template.newAtoms())
        {
            productLabels.put(newAtom.label(), atoms.size());
            atoms.add(newAtom.atom());
        }
        if (atoms.isEmpty())
        {
            violations.add(new Violation(Violation.Kind.EMPTY_STRUCTURE,
                    "template '" + template.id() + "' consumed every atom without creating a product"));
            return SiteResult.rejected(violations);
        }

        LinkedHashMap<Long, Integer> bondOrders = new LinkedHashMap<>();
        for (Bond bond : union.graph.bonds())
        {
            int first = unionToProduct[bond.first()];
            int second = unionToProduct[bond.second()];
            if (first < 0 || second < 0) continue;
            bondOrders.put(MolecularGraph.pairKey(first, second), bond.order());
        }
        for (BondEdit edit : template.bondEdits())
        {
            Integer first = productLabels.get(edit.first());
            Integer second = productLabels.get(edit.second());
            if (first == null || second == null)
            {
                violations.add(new Violation(Violation.Kind.TEMPLATE,
                        "bond edit references unknown product label '" + edit.first() + "'/'" + edit.second() + "'"));
                continue;
            }
            long key = MolecularGraph.pairKey(first, second);
            if (edit instanceof BondEdit.Add add)
            {
                if (bondOrders.containsKey(key))
                {
                    violations.add(new Violation(Violation.Kind.BOND_EDIT,
                            "cannot add bond " + edit.first() + "-" + edit.second() + ": the bond already exists"));
                }
                else
                {
                    bondOrders.put(key, add.order());
                }
            }
            else if (edit instanceof BondEdit.Remove)
            {
                if (bondOrders.remove(key) == null)
                {
                    violations.add(new Violation(Violation.Kind.BOND_EDIT,
                            "cannot remove bond " + edit.first() + "-" + edit.second() + ": the bond does not exist"));
                }
            }
            else if (edit instanceof BondEdit.SetOrder setOrder)
            {
                if (!bondOrders.containsKey(key))
                {
                    violations.add(new Violation(Violation.Kind.BOND_EDIT,
                            "cannot change order of bond " + edit.first() + "-" + edit.second()
                                    + ": the bond does not exist"));
                }
                else
                {
                    bondOrders.put(key, setOrder.order());
                }
            }
        }
        for (AtomEdit edit : template.atomEdits())
        {
            Integer index = productLabels.get(edit.atom());
            if (index == null)
            {
                violations.add(new Violation(Violation.Kind.TEMPLATE,
                        "atom edit references unknown product label '" + edit.atom() + "'"));
                continue;
            }
            Atom atom = atoms.get(index);
            if (edit instanceof AtomEdit.ChangeImplicitHydrogens change)
            {
                int hydrogens = atom.implicitHydrogens() + change.delta();
                if (hydrogens < 0)
                {
                    violations.add(new Violation(Violation.Kind.ATOM_EDIT,
                            "implicit hydrogen edit on '" + edit.atom() + "' would become negative ("
                                    + hydrogens + ")"));
                    continue;
                }
                atoms.set(index, atom.withImplicitHydrogens(hydrogens));
            }
            else if (edit instanceof AtomEdit.ChangeFormalCharge change)
            {
                atoms.set(index, atom.withFormalCharge(atom.formalCharge() + change.delta()));
            }
        }
        if (!violations.isEmpty()) return SiteResult.rejected(violations);

        List<Bond> bonds = new ArrayList<>(bondOrders.size());
        for (Map.Entry<Long, Integer> entry : bondOrders.entrySet())
        {
            int first = (int) (entry.getKey() >>> 32);
            int second = (int) (entry.getKey() & 0xFFFFFFFFL);
            bonds.add(new Bond(first, second, entry.getValue()));
        }
        bonds.sort(Comparator.comparingInt(Bond::first).thenComparingInt(Bond::second));
        MolecularGraph rawProduct;
        try
        {
            rawProduct = new MolecularGraph(atoms, bonds);
        }
        catch (SandboxException exception)
        {
            violations.add(new Violation(Violation.Kind.INVALID_GRAPH,
                    "product graph is invalid: " + exception.getMessage()));
            return SiteResult.rejected(violations);
        }

        List<MolecularGraph> productComponents = new ArrayList<>();
        List<MolecularGraph> components = rawProduct.components();
        for (int i = 0; i < components.size(); i++)
        {
            MolecularGraph normalized = HydrogenNormalizer.folded(components.get(i));
            addValenceViolations(violations, normalized, "product component " + i);
            productComponents.add(normalized);
        }
        List<MolecularGraph> byproductGraphs = new ArrayList<>();
        for (Byproduct byproduct : template.byproducts())
        {
            MolecularGraph normalized = HydrogenNormalizer.folded(byproduct.graph());
            addValenceViolations(violations, normalized, "byproduct '" + byproduct.id() + "'");
            byproductGraphs.add(normalized);
        }
        if (!violations.isEmpty()) return SiteResult.rejected(violations);

        List<MolecularGraph> left = new ArrayList<>();
        for (int participant : participants) left.add(union.normalized.get(participant).graph());
        List<MolecularGraph> right = new ArrayList<>(productComponents);
        right.addAll(byproductGraphs);
        ConservationChecker.Report conservation = ConservationChecker.check(left, right);
        violations.addAll(conservation.violations());
        if (!violations.isEmpty()) return SiteResult.rejected(violations);

        List<Product> products = new ArrayList<>();
        for (MolecularGraph component : productComponents)
            products.add(materialize(Product.Role.MAIN, component));
        for (MolecularGraph byproduct : byproductGraphs)
            products.add(materialize(Product.Role.BYPRODUCT, byproduct));
        return SiteResult.accepted(products);
    }

    private void addValenceViolations(List<Violation> violations, MolecularGraph graph, String where)
    {
        if (graph.isEmpty())
        {
            violations.add(new Violation(Violation.Kind.EMPTY_STRUCTURE, where + " is empty"));
            return;
        }
        for (Violation violation : ValenceChecker.check(graph).violations())
            violations.add(new Violation(violation.kind(), where + ": " + violation.message()));
    }

    private Product materialize(Product.Role role, MolecularGraph graph)
    {
        CanonicalStructure canonical = graph.canonical();
        Optional<SpeciesDescriptor> descriptor = catalogIndex.findByCanonicalKey(canonical.key());
        return new Product(role, graph, canonical.formula(), canonical,
                descriptor.map(SpeciesDescriptor::id), descriptor);
    }

    private record SiteResult(boolean accepted, List<Violation> violations, List<Product> products)
    {
        private SiteResult
        {
            violations = violations == null ? List.of() : List.copyOf(violations);
            products = products == null ? List.of() : List.copyOf(products);
        }

        private static SiteResult accepted(List<Product> products)
        {
            return new SiteResult(true, List.of(), products);
        }

        private static SiteResult rejected(List<Violation> violations)
        {
            return new SiteResult(false, violations, List.of());
        }
    }

    private static final class Union
    {
        private final MolecularGraph graph;
        private final int[] owner;
        private final int[] originalIndex;
        private final int[] offsets;
        private final List<HydrogenNormalizer.Normalization> normalized;

        private Union(MolecularGraph graph,
                      int[] owner,
                      int[] originalIndex,
                      int[] offsets,
                      List<HydrogenNormalizer.Normalization> normalized)
        {
            this.graph = graph;
            this.owner = owner;
            this.originalIndex = originalIndex;
            this.offsets = offsets;
            this.normalized = normalized;
        }

        private static Union build(List<Reactant> reactants)
        {
            List<HydrogenNormalizer.Normalization> normalizations = new ArrayList<>(reactants.size());
            int totalAtoms = 0;
            for (Reactant reactant : reactants)
            {
                HydrogenNormalizer.Normalization normalization = reactant.graph().normalize();
                normalizations.add(normalization);
                totalAtoms += normalization.graph().atomCount();
            }
            int[] owner = new int[totalAtoms];
            int[] originalIndex = new int[totalAtoms];
            int[] offsets = new int[reactants.size() + 1];
            List<Atom> atoms = new ArrayList<>(totalAtoms);
            List<Bond> bonds = new ArrayList<>();
            int cursor = 0;
            for (int reactantIndex = 0; reactantIndex < reactants.size(); reactantIndex++)
            {
                offsets[reactantIndex] = cursor;
                HydrogenNormalizer.Normalization normalization = normalizations.get(reactantIndex);
                MolecularGraph graph = normalization.graph();
                for (int atom = 0; atom < graph.atomCount(); atom++)
                {
                    owner[cursor] = reactantIndex;
                    originalIndex[cursor] = normalization.originalIndex(atom);
                    atoms.add(graph.atom(atom));
                    cursor++;
                }
                int offset = offsets[reactantIndex];
                for (Bond bond : graph.bonds())
                    bonds.add(new Bond(bond.first() + offset, bond.second() + offset, bond.order()));
            }
            offsets[reactants.size()] = cursor;
            return new Union(new MolecularGraph(atoms, bonds), owner, originalIndex, offsets,
                    List.copyOf(normalizations));
        }
    }
}
