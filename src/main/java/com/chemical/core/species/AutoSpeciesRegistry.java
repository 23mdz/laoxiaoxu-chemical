package com.chemical.core.species;

import com.chemical.core.sandbox.CanonicalStructure;
import com.chemical.core.sandbox.HydrogenNormalizer;
import com.chemical.core.sandbox.MolecularGraph;
import com.chemical.core.sandbox.Product;
import com.chemical.core.sandbox.SandboxException;
import com.chemical.core.sandbox.SpeciesGraphAdapter;
import com.chemical.core.sandbox.SpeciesStructureIndex;
import com.chemical.core.sandbox.TransformationRun;
import com.chemical.core.sandbox.ValenceChecker;
import com.chemical.core.sandbox.Violation;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesCatalog;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * V1.5 automatic species registration for sandbox products (long-term plan
 * §3/1.5, design-drug-effects §3.5): a generated {@link Product} whose
 * canonical structure key is not in the hand-written catalog becomes a species
 * with a stable {@code chem:auto:<sha256-prefix>} identity, so a later
 * {@link com.chemical.core.sandbox.MolecularGraphTransformation} run can use it
 * as a reactant and the reaction chain can grow without new hand-written data.
 *
 * <p>The registry never bypasses the sandbox gates. Before a new species is
 * created the graph is hydrogen-normalized, re-canonicalized and re-checked by
 * {@link ValenceChecker}. {@link com.chemical.core.sandbox.MolecularGraphTransformation#applyAndRegister}
 * only registers when the transformation run itself reports no
 * {@link Violation} (element/mass/charge conservation, valence, empty
 * structures and template errors are all surfaced by the transformation and
 * therefore block registration). A rejected structure returns the same
 * structured {@link Violation} kinds the transformation uses, and batch
 * registration is all-or-nothing: one rejected product leaves the registry
 * completely untouched instead of committing a half registry.</p>
 *
 * <p>Auto species carry ESTIMATED/UNKNOWN data only, never a measured value and
 * never a thermodynamic Gibbs energy:</p>
 * <ul>
 *   <li>{@code molar_mass} is computed from the graph (atoms + implicit
 *   hydrogens, isotopes honored) and marked as a computed value
 *   ({@code estimate=false}, source {@code computed from molecular graph});</li>
 *   <li>{@code density} is a coarse ESTIMATED game heuristic derived from the
 *   molar mass and a typical condensed-phase molar volume; it is explicitly
 *   flagged {@code estimate=true} with low confidence and is not a measured or
 *   group-contribution value;</li>
 *   <li>no Gibbs/enthalpy property is written at all: absence is the species
 *   API's representation of UNKNOWN, so the thermodynamically honest answer for
 *   an invented species stays "unknown".</li>
 * </ul>
 *
 * <p>Hand-written catalog structures always win: when the base catalog already
 * contains the canonical key, {@link #register(Product)} returns that descriptor
 * ({@link Status#BASE_CATALOG}) and the registry stays empty. The auto id is a
 * pure function of the canonical key, so registering the same structure again
 * (different atom order, explicit or implicit hydrogen authoring) is idempotent
 * ({@link Status#EXISTING}).</p>
 *
 * <p>The name is {@code "Unnamed <formula>"} because the core does not know a
 * trivial/common name for a structure it just invented. {@link SpeciesDescriptor}
 * has no name field, so the name is carried by the registry entry and exposed
 * through {@link #name(SpeciesId)} / {@link Registration#name()}; a later data
 * or knowledge layer can replace it without touching the identity.</p>
 *
 * <p>{@link #catalogSnapshot()} / {@link #asCatalog()} return an immutable
 * snapshot that combines the hand-written base catalog with the auto entries
 * registered so far. Construct the next transformation from that snapshot (or
 * pass an auto descriptor to {@code Reactant.of}) to chain a further template
 * conversion. The snapshot is intentionally a snapshot, not a live view:
 * rebuilding the structure index is explicit, deterministic and cheap enough
 * for one reaction step.</p>
 *
 * <p>Not thread-safe: register and snapshot on the server thread that owns the
 * sandbox run.</p>
 */
public final class AutoSpeciesRegistry
{
    /** Namespace of every generated species id. */
    public static final String ID_PREFIX = "chem:auto:";
    /** Display-name prefix used before any data pack supplies a real name. */
    public static final String NAME_PREFIX = "Unnamed ";
    /** Property name of the computed molar mass (g/mol). */
    public static final String MOLAR_MASS_PROPERTY = "molar_mass";
    /** Property name of the ESTIMATED density (kg/m3). */
    public static final String DENSITY_PROPERTY = "density";

    /**
     * Required phase for a species descriptor; auto registration cannot infer
     * the real aggregation state from a graph, so this neutral placeholder is
     * used and must not be read as an estimated measurement.
     */
    public static final Phase DEFAULT_PHASE = Phase.LIQUID;

    /** Typical condensed-phase molar volume of the coarse density heuristic, mL/mol. */
    private static final double TYPICAL_MOLAR_VOLUME_ML = 100.0;
    private static final double DENSITY_ESTIMATE_CONFIDENCE = 0.1;
    private static final double COMPUTED_CONFIDENCE = 1.0;
    private static final String COMPUTED_SOURCE =
            "computed from molecular graph atoms and implicit hydrogens (AutoSpeciesRegistry)";
    private static final String DENSITY_SOURCE =
            "AutoSpeciesRegistry game heuristic: molar mass / 100 mL typical condensed-phase molar volume"
                    + " (ESTIMATED, not measured)";
    private static final SpeciesCatalog EMPTY_CATALOG = new SpeciesCatalog()
    {
        @Override
        public Optional<SpeciesDescriptor> find(SpeciesId id)
        {
            return Optional.empty();
        }

        @Override
        public Collection<SpeciesId> ids()
        {
            return List.of();
        }
    };

    /** Outcome of one registration attempt. */
    public enum Status
    {
        /** A new auto species was created and added to the registry. */
        CREATED,
        /** The same canonical key was already auto-registered; the existing entry wins. */
        EXISTING,
        /** The hand-written base catalog already contains the structure; nothing was created. */
        BASE_CATALOG,
        /** The structure failed normalization/valence/canonicalization and was not registered. */
        REJECTED
    }

    /**
     * One stored auto species. {@code canonicalKey} is the identity key the id
     * was derived from; {@code name} is {@code "Unnamed <formula>"}.
     */
    public record AutoSpecies(SpeciesId id,
                              String canonicalKey,
                              String name,
                              SpeciesDescriptor descriptor)
    {
        public AutoSpecies
        {
            if (id == null) throw new SandboxException("auto species id must not be null");
            if (canonicalKey == null || canonicalKey.isBlank())
                throw new SandboxException("auto species canonical key must not be blank");
            if (name == null || name.isBlank()) throw new SandboxException("auto species name must not be blank");
            if (descriptor == null) throw new SandboxException("auto species descriptor must not be null");
        }
    }

    /**
     * Structured result of {@link #register(Product)}. Rejections carry the
     * same {@link Violation} kinds as the transformation gates, so callers can
     * report the reason without string parsing.
     */
    public record Registration(Status status,
                               Optional<SpeciesDescriptor> descriptor,
                               Optional<String> name,
                               List<Violation> violations)
    {
        public Registration
        {
            if (status == null) throw new SandboxException("registration status must not be null");
            descriptor = descriptor == null ? Optional.empty() : descriptor;
            name = name == null ? Optional.empty() : name;
            violations = violations == null ? List.of() : List.copyOf(violations);
            if (status == Status.REJECTED)
            {
                if (descriptor.isPresent() || name.isPresent())
                    throw new SandboxException("a rejected registration must not carry a species");
                if (violations.isEmpty())
                    throw new SandboxException("a rejected registration must carry at least one violation");
            }
            else
            {
                if (descriptor.isEmpty())
                    throw new SandboxException("a registered result must carry a descriptor");
                if (!violations.isEmpty())
                    throw new SandboxException("a registered result must not carry violations");
            }
        }

        public boolean registered()
        {
            return status != Status.REJECTED;
        }

        public boolean created()
        {
            return status == Status.CREATED;
        }

        public Optional<SpeciesId> speciesId()
        {
            return descriptor.map(SpeciesDescriptor::id);
        }
    }

    private final SpeciesCatalog baseCatalog;
    private final SpeciesStructureIndex baseIndex;
    private final Map<String, AutoSpecies> byKey = new TreeMap<>();
    private final Map<SpeciesId, AutoSpecies> byId = new LinkedHashMap<>();

    /** Registry with no hand-written catalog (every valid new structure becomes auto). */
    public AutoSpeciesRegistry()
    {
        this(EMPTY_CATALOG);
    }

    /**
     * Registry on top of a hand-written catalog. The base catalog wins whenever
     * it already contains the canonical key; auto entries are only created for
     * structures unknown to it.
     */
    public AutoSpeciesRegistry(SpeciesCatalog baseCatalog)
    {
        this.baseCatalog = baseCatalog == null ? EMPTY_CATALOG : baseCatalog;
        this.baseIndex = SpeciesStructureIndex.of(this.baseCatalog);
    }

    /**
     * Registers one product: derives/reuses the auto species for its canonical
     * key, or reports a structured rejection. Idempotent for the same structure
     * and never overrides a hand-written catalog entry.
     */
    public Registration register(Product product)
    {
        if (product == null) throw new SandboxException("product must not be null");
        if (product.registered())
        {
            // Already mapped by the transformation onto a hand-written species.
            return new Registration(Status.BASE_CATALOG, product.descriptor(), Optional.empty(), List.of());
        }
        Plan plan = prepare(product);
        if (plan.rejected())
            return new Registration(Status.REJECTED, Optional.empty(), Optional.empty(), plan.violations());
        if (plan.status() == Status.CREATED)
        {
            AutoSpecies species = plan.toAutoSpecies();
            commit(species);
            return new Registration(Status.CREATED, Optional.of(species.descriptor()),
                    Optional.of(species.name()), List.of());
        }
        return new Registration(plan.status(), Optional.of(plan.descriptor()),
                Optional.ofNullable(plan.name()), List.of());
    }

    /**
     * Registers every unregistered product of a transformation run and returns
     * a run whose product mappings are replaced by the resolved descriptors.
     *
     * <p>Strict gate: a run that reports any violation (conservation, valence,
     * template, empty structure, condition) is returned unchanged and nothing
     * is registered — automatic registration never works around a flagged
     * structure. Products already mapped onto the hand-written catalog are kept
     * as they are. If any product fails preparation, no product of the batch is
     * committed and the returned run keeps its original products plus the
     * structured rejection violations (all-or-nothing rollback).</p>
     */
    public TransformationRun registerProducts(TransformationRun run)
    {
        if (run == null) throw new SandboxException("transformation run must not be null");
        if (run.products().isEmpty() || !run.violations().isEmpty()) return run;

        List<Product> mapped = new ArrayList<>(run.products().size());
        List<AutoSpecies> toCreate = new ArrayList<>();
        List<Violation> failures = new ArrayList<>();
        for (Product product : run.products())
        {
            if (product.registered())
            {
                mapped.add(product);
                continue;
            }
            Plan plan = prepare(product);
            if (plan.rejected())
            {
                failures.addAll(plan.violations());
                continue;
            }
            if (plan.status() == Status.CREATED) toCreate.add(plan.toAutoSpecies());
            mapped.add(plan.mapped());
        }
        if (!failures.isEmpty())
        {
            return new TransformationRun(run.template(), run.reactants(), run.sites(),
                    run.products(), failures);
        }
        for (AutoSpecies species : toCreate) commit(species);
        return new TransformationRun(run.template(), run.reactants(), run.sites(), mapped, List.of());
    }

    /** Hand-written catalog this registry was built on (empty catalog when none). */
    public SpeciesCatalog baseCatalog()
    {
        return baseCatalog;
    }

    /** Number of auto-registered species (the hand-written catalog is not counted). */
    public int size()
    {
        return byKey.size();
    }

    public boolean isEmpty()
    {
        return byKey.isEmpty();
    }

    /** Auto species ids, in canonical-key order. */
    public Set<SpeciesId> ids()
    {
        return Collections.unmodifiableSet(new LinkedHashSet<>(byId.keySet()));
    }

    /** Auto canonical structure keys, in sorted order. */
    public Set<String> canonicalKeys()
    {
        return Collections.unmodifiableSet(new LinkedHashSet<>(byKey.keySet()));
    }

    /** Looks up an auto species id; falls back to the hand-written base catalog. */
    public Optional<SpeciesDescriptor> find(SpeciesId id)
    {
        if (id == null) return Optional.empty();
        AutoSpecies auto = byId.get(id);
        if (auto != null) return Optional.of(auto.descriptor());
        return baseCatalog.find(id);
    }

    /** Resolves a canonical key: hand-written base catalog first, then auto entries. */
    public Optional<SpeciesDescriptor> findByCanonicalKey(String canonicalKey)
    {
        if (canonicalKey == null) return Optional.empty();
        Optional<SpeciesDescriptor> handWritten = baseIndex.findByCanonicalKey(canonicalKey);
        if (handWritten.isPresent()) return handWritten;
        AutoSpecies auto = byKey.get(canonicalKey);
        return auto == null ? Optional.empty() : Optional.of(auto.descriptor());
    }

    /** Auto name ({@code "Unnamed <formula>"}) for an auto id; empty for other ids. */
    public Optional<String> name(SpeciesId id)
    {
        if (id == null) return Optional.empty();
        AutoSpecies auto = byId.get(id);
        return auto == null ? Optional.empty() : Optional.of(auto.name());
    }

    /**
     * Immutable catalog snapshot: the hand-written base catalog plus every auto
     * species registered so far. Feed it to the next
     * {@link com.chemical.core.sandbox.MolecularGraphTransformation} to make
     * auto products resolvable as reactants/products.
     */
    public SpeciesCatalog catalogSnapshot()
    {
        Map<SpeciesId, SpeciesDescriptor> descriptors = new LinkedHashMap<>();
        for (SpeciesId id : baseCatalog.ids())
        {
            Optional<SpeciesDescriptor> found = baseCatalog.find(id);
            found.ifPresent(descriptor -> descriptors.putIfAbsent(descriptor.id(), descriptor));
        }
        for (AutoSpecies species : byKey.values())
            descriptors.putIfAbsent(species.id(), species.descriptor());
        return new SnapshotCatalog(descriptors);
    }

    /** Alias of {@link #catalogSnapshot()}; the returned catalog is a snapshot. */
    public SpeciesCatalog asCatalog()
    {
        return catalogSnapshot();
    }

    private void commit(AutoSpecies species)
    {
        byKey.put(species.canonicalKey(), species);
        byId.put(species.id(), species);
    }

    private Plan prepare(Product product)
    {
        MolecularGraph graph = product.graph();
        if (graph.isEmpty())
        {
            return Plan.rejected(product, List.of(new Violation(Violation.Kind.EMPTY_STRUCTURE,
                    "auto registration rejected: product graph has no atoms")));
        }

        MolecularGraph normalized;
        try
        {
            normalized = HydrogenNormalizer.folded(graph);
        }
        catch (SandboxException exception)
        {
            return Plan.rejected(product, List.of(new Violation(Violation.Kind.INVALID_GRAPH,
                    "auto registration rejected: hydrogen normalization failed: " + exception.getMessage())));
        }
        List<Violation> valence = ValenceChecker.check(normalized).violations();
        if (!valence.isEmpty()) return Plan.rejected(product, contextualize(valence));

        CanonicalStructure canonical;
        try
        {
            canonical = CanonicalStructure.of(graph);
        }
        catch (SandboxException exception)
        {
            return Plan.rejected(product, List.of(new Violation(Violation.Kind.INVALID_GRAPH,
                    "auto registration rejected: canonicalization failed: " + exception.getMessage())));
        }
        if (!canonical.key().equals(product.canonicalKey()))
        {
            return Plan.rejected(product, List.of(new Violation(Violation.Kind.INVALID_GRAPH,
                    "auto registration rejected: product canonical key '" + product.canonicalKey()
                            + "' does not match the canonicalized graph '" + canonical.key() + "'")));
        }

        Optional<SpeciesDescriptor> handWritten = baseIndex.findByCanonicalKey(canonical.key());
        if (handWritten.isPresent())
            return Plan.resolved(product, canonical.key(), Status.BASE_CATALOG, handWritten.get(), null);

        AutoSpecies existing = byKey.get(canonical.key());
        if (existing != null)
            return Plan.resolved(product, canonical.key(), Status.EXISTING, existing.descriptor(), existing.name());

        SpeciesDescriptor descriptor;
        String name;
        try
        {
            String formula = canonical.formula().formulaWithCharge();
            double molarMass = graph.molarMass();
            name = NAME_PREFIX + formula;
            descriptor = new SpeciesDescriptor(new SpeciesId(autoId(canonical.key())), formula, DEFAULT_PHASE,
                    Set.of(), Optional.of(SpeciesGraphAdapter.toSpecies(graph)), properties(molarMass));
        }
        catch (SandboxException exception)
        {
            return Plan.rejected(product, List.of(new Violation(Violation.Kind.INVALID_GRAPH,
                    "auto registration rejected: could not derive formula/molar mass: "
                            + exception.getMessage())));
        }
        return Plan.resolved(product, canonical.key(), Status.CREATED, descriptor, name);
    }

    private static Map<String, PropertyValue> properties(double molarMass)
    {
        Map<String, PropertyValue> properties = new LinkedHashMap<>();
        properties.put(MOLAR_MASS_PROPERTY, new PropertyValue(MOLAR_MASS_PROPERTY, molarMass, "g/mol",
                COMPUTED_SOURCE, COMPUTED_CONFIDENCE, Double.NaN, Double.NaN, false));
        properties.put(DENSITY_PROPERTY, new PropertyValue(DENSITY_PROPERTY,
                molarMass / TYPICAL_MOLAR_VOLUME_ML * 1000.0, "kg/m3", DENSITY_SOURCE,
                DENSITY_ESTIMATE_CONFIDENCE, Double.NaN, Double.NaN, true));
        return Collections.unmodifiableMap(properties);
    }

    private static List<Violation> contextualize(List<Violation> violations)
    {
        List<Violation> contextualized = new ArrayList<>(violations.size());
        for (Violation violation : violations)
            contextualized.add(new Violation(violation.kind(),
                    "auto registration rejected: " + violation.message()));
        return contextualized;
    }

    private static String autoId(String canonicalKey)
    {
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonicalKey.getBytes(StandardCharsets.UTF_8));
            StringBuilder id = new StringBuilder(ID_PREFIX);
            for (int i = 0; i < 8; i++) id.append(String.format(Locale.ROOT, "%02x", hash[i]));
            return id.toString();
        }
        catch (NoSuchAlgorithmException exception)
        {
            throw new IllegalStateException("SHA-256 is required by every Java runtime", exception);
        }
    }

    /** Prepared, not yet committed resolution of one product. */
    private record Plan(Product product,
                        String canonicalKey,
                        Status status,
                        SpeciesDescriptor descriptor,
                        String name,
                        List<Violation> violations)
    {
        private boolean rejected()
        {
            return status == Status.REJECTED;
        }

        private Product mapped()
        {
            return new Product(product.role(), product.graph(), product.formula(), product.canonical(),
                    Optional.of(descriptor.id()), Optional.of(descriptor));
        }

        private AutoSpecies toAutoSpecies()
        {
            return new AutoSpecies(descriptor.id(), canonicalKey, name, descriptor);
        }

        private static Plan rejected(Product product, List<Violation> violations)
        {
            return new Plan(product, product.canonicalKey(), Status.REJECTED, null, null, violations);
        }

        private static Plan resolved(Product product,
                                     String canonicalKey,
                                     Status status,
                                     SpeciesDescriptor descriptor,
                                     String name)
        {
            return new Plan(product, canonicalKey, status, descriptor, name, List.of());
        }
    }

    private record SnapshotCatalog(Map<SpeciesId, SpeciesDescriptor> descriptors) implements SpeciesCatalog
    {
        private SnapshotCatalog
        {
            descriptors = Collections.unmodifiableMap(new LinkedHashMap<>(descriptors));
        }

        @Override
        public Optional<SpeciesDescriptor> find(SpeciesId id)
        {
            if (id == null) return Optional.empty();
            return Optional.ofNullable(descriptors.get(id));
        }

        @Override
        public Collection<SpeciesId> ids()
        {
            return Collections.unmodifiableSet(new LinkedHashSet<>(descriptors.keySet()));
        }
    }
}
