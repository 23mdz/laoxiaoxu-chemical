/**
 * Authored reaction-family templates (V3.1/V15): forty documented family
 * shapes across the sixteen reaction families, with stoichiometric
 * coefficients and one ESTIMATED Gibbs energy each, loaded from
 * {@code data/chemical/reactions/templates/}. V15 adds the authored condition
 * gate ({@link com.chemical.chemistry.template.TemplateConditions}) and the
 * four-class evidence classifier
 * ({@link com.chemical.chemistry.template.TemplateEvidence}).
 *
 * <h2>Problem it solves</h2>
 * <p>A data pack or the proposal engine needs a reviewable, machine-checkable
 * description of "what an esterification looks like" without inventing a
 * verified route. This package supplies the immutable
 * {@link com.chemical.chemistry.template.ReactionFamilyTemplate} record plus the
 * classpath registry that loads, validates, extends and reloads the forty
 * bundled templates. It is a catalog, not a reaction engine: nothing here
 * injects reactions into the simulation.</p>
 *
 * <h2>Invariants</h2>
 * <ul>
 *   <li>Every template declares {@code confidence=ESTIMATED} and
 *       {@code source=group-contribution}; the record rejects any other
 *       provenance, so a report can never present a game estimate as a
 *       literature value.</li>
 *   <li>Reactants/products are non-empty with positive coefficients and no
 *       duplicate species; the stoichiometry must pass
 *       {@code ConservationValidator} for mass, elements and charge. A template
 *       that does not balance is rejected and nothing is silently repaired.</li>
 *   <li>An unknown JSON field is a data typo and fails the load; a duplicate id
 *       is resolved by document order (later documents win), matching content
 *       pack overlay discipline.</li>
 *   <li>{@code reload()} restores exactly the forty bundled templates; the
 *       registry is replaceable as one snapshot, never half-updated.</li>
 *   <li>A template is a <em>candidate</em>, never a verified route: callers must
 *       keep {@code verified=false}. V15 adds the four-class credibility axis
 *       (LITERATURE / DATA_SUPPORTED / ESTIMATED / UNKNOWN) and the execution
 *       axis (EXECUTABLE / CONDITIONAL / UNKNOWN); UNKNOWN is never feasible.</li>
 * </ul>
 *
 * <h2>Dependency direction</h2>
 * <p><strong>No class in this package imports {@code net.minecraft} or
 * {@code com.mojang} classes.</strong> It depends downward on
 * {@link com.chemical.core.species.impl.ConservationValidator} and on
 * {@link com.chemical.chemistry.FormulaParser} in the same adapter layer, plus
 * the JDK and Gson. The proposal engine and the command layer depend on it; it
 * never imports them.</p>
 *
 * <h2>Callers</h2>
 * <ul>
 *   <li>{@link com.chemical.reaction.generator.ProposalEngine} — matches
 *       documented templates for a target category, with both axes.</li>
 *   <li>{@code ChemicalCommands} — {@code /chemical propose} loads and validates
 *       the live substance table through {@code loadBuiltin}.</li>
 *   <li>JUnit suites — assert the forty files, the conservation gate, the
 *       condition gate, the four-class evidence and the override/reload
 *       semantics.</li>
 * </ul>
 */
package com.chemical.chemistry.template;
