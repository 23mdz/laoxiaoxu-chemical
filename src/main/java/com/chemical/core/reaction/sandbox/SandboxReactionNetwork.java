package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Generic sandbox reaction network.
 *
 * <p>For one {@link TemplateContext} the network enumerates every complete
 * slot assignment of every registered template: each slot is filled from the
 * current {@link InventorySnapshot} by species whose
 * {@link CapabilityCatalog} entry contains the slot's required capabilities,
 * and reactant amounts are consumed as slots are bound (catalyst slots are not
 * consumed). Complete assignments become {@link TemplateMatch}es and are
 * handed to the template for instantiation.</p>
 *
 * <p>Safety and honesty rules:</p>
 * <ul>
 *   <li>{@link DiagnosticCode#CANDIDATE_LIMIT}: the template set is bounded by
 *       {@link NetworkLimits#maxCandidates()}; when the bound would be
 *       exceeded enumeration stops and reports the limit instead of silently
 *       returning a truncated list.</li>
 *   <li>{@link DiagnosticCode#MISSING_THERMO}: a template that matches but
 *       cannot instantiate without missing thermo/equilibrium data reports it
 *       instead of guessing a result.</li>
 *   <li>Identical inputs are deduplicated by
 *       {@link ReactionInstance#dedupeKey()}, so slot permutations and
 *       duplicate matches cannot produce the same candidate twice.</li>
 * </ul>
 *
 * <p>This class is plain Java and is deliberately not wired into
 * {@code ReactionEngine}; it is a candidate generator, not a live reaction.</p>
 */
public final class SandboxReactionNetwork
{
    /** Machine-readable diagnostic emitted by one enumeration pass. */
    public enum DiagnosticCode
    {
        /** Enumeration stopped at {@link NetworkLimits#maxCandidates()}. */
        CANDIDATE_LIMIT,
        /** A matched template lacked thermo/equilibrium data to instantiate. */
        MISSING_THERMO
    }

    /**
     * One diagnostic with a human-readable explanation. The code is stable and
     * meant for tests/GUI filtering; the detail is for logs and debugging.
     */
    public record Diagnostic(DiagnosticCode code, String detail)
    {
        public Diagnostic
        {
            if (code == null)
                throw new IllegalArgumentException("diagnostic code is required");
            detail = detail == null ? "" : detail;
        }
    }

    /** Immutable enumeration result. */
    public record Result(List<ReactionInstance> instances, List<Diagnostic> diagnostics)
    {
        public Result
        {
            instances = instances == null ? List.of() : List.copyOf(instances);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }

        public boolean isEmpty()
        {
            return instances.isEmpty();
        }
    }

    private final TemplateRegistry templates;

    public SandboxReactionNetwork(TemplateRegistry templates)
    {
        if (templates == null)
            throw new IllegalArgumentException("template registry is required");
        this.templates = templates;
    }

    /** Enumerates candidates for one snapshot; never mutates the context. */
    public Result enumerate(TemplateContext context)
    {
        if (context == null)
            throw new IllegalArgumentException("template context is required");
        Enumeration enumeration = new Enumeration(context);
        for (ReactionTemplate template : templates.all())
        {
            if (enumeration.stopped) break;
            enumeration.matchTemplate(template);
        }
        return new Result(List.copyOf(enumeration.instances.values()), enumeration.diagnostics);
    }

    /** One enumeration pass; collects state so the recursion stays side-effect free per call. */
    private static final class Enumeration
    {
        private final TemplateContext context;
        private final Map<String, ReactionInstance> instances = new LinkedHashMap<>();
        private final List<Diagnostic> diagnostics = new ArrayList<>();
        private boolean stopped;
        private int candidates;

        Enumeration(TemplateContext context)
        {
            this.context = context;
        }

        void matchTemplate(ReactionTemplate template)
        {
            List<ReactionTemplate.Slot> slots = template.slots();
            if (slots == null || slots.isEmpty())
                throw new IllegalArgumentException("template '" + template.id() + "' declares no slots");
            Map<SpeciesId, Double> remaining = new LinkedHashMap<>();
            for (SpeciesId species : context.inventory().species())
                remaining.put(species, context.inventory().amount(species));
            bind(template, slots, 0, remaining, new LinkedHashMap<>());
        }

        private void bind(ReactionTemplate template, List<ReactionTemplate.Slot> slots, int index,
                          Map<SpeciesId, Double> remaining, Map<String, SpeciesId> bindings)
        {
            if (stopped) return;
            if (index == slots.size())
            {
                accept(template, bindings);
                return;
            }
            ReactionTemplate.Slot slot = slots.get(index);
            for (SpeciesId species : context.inventory().species())
            {
                if (stopped) return;
                if (!context.capabilities().supports(species, slot.requiredCapabilities())) continue;
                double available = remaining.getOrDefault(species, 0.0);
                if (available <= 0.0) continue;
                if (slot.role() == SpeciesRole.CATALYST && available < slot.stoichiometry()) continue;
                double consumed = slot.role() == SpeciesRole.REACTANT ? slot.stoichiometry() : 0.0;
                remaining.put(species, available - consumed);
                bindings.put(slot.key(), species);
                bind(template, slots, index + 1, remaining, bindings);
                bindings.remove(slot.key());
                remaining.put(species, available);
            }
        }

        private void accept(ReactionTemplate template, Map<String, SpeciesId> bindings)
        {
            if (candidates >= context.limits().maxCandidates())
            {
                diagnostics.add(new Diagnostic(DiagnosticCode.CANDIDATE_LIMIT,
                        "candidate limit " + context.limits().maxCandidates()
                                + " reached at template '" + template.id() + "'"));
                stopped = true;
                return;
            }
            candidates++;
            TemplateMatch match = new TemplateMatch(template, bindings);
            Optional<ReactionInstance> instantiated = template.instantiate(match, context);
            if (instantiated == null)
                throw new IllegalArgumentException("template '" + template.id()
                        + "' returned null instead of an Optional");
            if (instantiated.isEmpty())
            {
                diagnostics.add(new Diagnostic(DiagnosticCode.MISSING_THERMO,
                        "template '" + template.id() + "' matched but lacks thermo data for " + bindings));
                return;
            }
            ReactionInstance instance = instantiated.get();
            if (!instance.templateId().equals(template.id()))
                throw new IllegalArgumentException("template '" + template.id()
                        + "' produced an instance for template '" + instance.templateId() + "'");
            instances.putIfAbsent(instance.dedupeKey(), instance);
        }
    }
}
