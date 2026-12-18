/**
 * Reaction proposal generator (P6b.6/P6b.7): data-driven template candidates
 * plus group-contribution kinetics estimates, with an explicit
 * "candidate, not proof" contract.
 *
 * <h2>Problem it solves</h2>
 * <p>Given a target category (salt, ester, carboxyl, ...) and a species
 * carrying functional-group capabilities, the game must answer "which
 * documented reaction families could connect these" without pretending to have
 * verified the chemistry. This package reads
 * {@code data/chemical/generator/rules.json}, matches the authored rules and
 * emits {@link com.chemical.reaction.generator.ProposalEngine.TemplateCandidate}s.
 * {@link com.chemical.reaction.generator.GroupContribution} adds
 * order-of-magnitude activation-energy / pre-exponential estimates for five
 * functional groups. It is an explainable generator, not a feasibility oracle.</p>
 *
 * <h2>Invariants</h2>
 * <ul>
 *   <li>Every emitted rule carries {@code source=TEMPLATE}; the caller must
 *       label the result {@code verified=false, feasibility=UNKNOWN}.</li>
 *   <li>The engine never invents a rule, never derives a capability from a
 *       species name or formula, and never turns a missing dataset into an
 *       empty "it works" answer: a malformed document raises.</li>
 *   <li>Unknown rule keys are data typos and fail the load; blank ids,
 *       duplicate ids and empty capability lists are rejected.</li>
 *   <li>Group contribution returns {@link Double#NaN} plus
 *       {@code Confidence.UNKNOWN} when it has no honest value, so a caller
 *       cannot print a fabricated zero.</li>
 *   <li>A proposal is documentation only: nothing in this package injects a
 *       reaction into the simulation or the reaction registry.</li>
 *   <li>V15 template candidates carry two independent labels: the four-class
 *       scientific evidence (LITERATURE / DATA_SUPPORTED / ESTIMATED /
 *       UNKNOWN, from {@link com.chemical.chemistry.template.TemplateEvidence})
 *       and the execution state (EXECUTABLE / CONDITIONAL / UNKNOWN, from
 *       {@link com.chemical.chemistry.template.TemplateConditions}). UNKNOWN
 *       is never reported as executable.</li>
 * </ul>
 *
 * <h2>Dependency direction</h2>
 * <p><strong>No class in this package imports {@code net.minecraft} or
 * {@code com.mojang} classes.</strong> It depends downward on
 * {@link com.chemical.chemistry.template} (family shapes),
 * {@link com.chemical.chemistry.SubstanceManager} (read-only species facts),
 * {@link com.chemical.core.species.impl.SpeciesExtras} and the
 * {@link com.chemical.api} contract, plus the JDK and Gson. The command layer
 * depends on it; this package never imports the command or world layers.</p>
 *
 * <h2>Callers</h2>
 * <ul>
 *   <li>{@code ChemicalCommands} — {@code /chemical propose} loads the bundled
 *       rules and prints candidates with the evidence/execution labels.</li>
 *   <li>{@link com.chemical.reaction.generator.ProposalReport} — renders the
 *       candidate list for chat/console.</li>
 *   <li>JUnit suites — assert rule parsing, rejection of malformed documents and
 *       the "never fabricate" behaviour of group contribution.</li>
 * </ul>
 */
package com.chemical.reaction.generator;
