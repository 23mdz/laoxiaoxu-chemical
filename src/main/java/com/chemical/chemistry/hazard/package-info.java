/**
 * Data-driven hazard contract (V1.1/V1.2): substance assessment, the six toxic
 * classes and their effect plans, with a three-state confidence discipline.
 *
 * <h2>Problem it solves</h2>
 * <p>The simulator already knows a substance's formula, state and flags, but it
 * must not hard-code "sulfuric acid is dangerous". This package derives a
 * four-dimension {@link com.chemical.chemistry.hazard.HazardAssessment}
 * (corrosive / flammable / toxic / reactive) from the shipped
 * {@code data/chemical/hazards/rules.json} plus the hand-written seed table,
 * and turns the toxic dimension into a concrete
 * {@link com.chemical.chemistry.hazard.ToxicityEffects.Plan} per exposure. Both
 * are pure contracts: the world-side application (damage, particles, potion
 * effects) is the caller's job.</p>
 *
 * <h2>Invariants</h2>
 * <ul>
 *   <li>Hand-written data beats rules; precedence is resolved per field, so a
 *       non-null annotated dimension wins while rules only fill the gaps.</li>
 *   <li>Rules are evaluated in file order and the first match wins; a rule with
 *       no conditions is rejected so a bad data pack cannot become a
 *       catch-all.</li>
 *   <li>No handwritten value and no matching rule yields
 *       {@link com.chemical.chemistry.hazard.HazardAssessment#UNKNOWN} — the
 *       classifier does not guess, and {@code UNKNOWN} is never printed as
 *       zero severity.</li>
 *   <li>Every toxic plan is pure Java and clamped into the level range
 *       {@code 0..HazardRegistry.MAX_LEVEL}; the per-class server switch and cap
 *       owned by {@link com.chemical.chemistry.SafetyRegistry} are applied
 *       before a plan is handed out.</li>
 *   <li>The classes are game abstractions, not toxicology; nothing here carries
 *       substance names, preparation instructions or measured constants.</li>
 *   <li>Missing/corrupt rule files degrade to "no rules" instead of throwing at
 *       startup.</li>
 * </ul>
 *
 * <h2>Dependency direction</h2>
 * <p><strong>No class in this package imports {@code net.minecraft} or
 * {@code com.mojang} classes.</strong> The package sits in the {@code chemistry}
 * adapter layer and depends downward on {@link com.chemical.api} and on
 * same-layer read-only registries ({@link com.chemical.chemistry.HazardRegistry},
 * {@link com.chemical.chemistry.SafetyRegistry},
 * {@link com.chemical.chemistry.GasHazards}). The world/sim layers and the
 * command layer depend on it; it never imports them.</p>
 *
 * <h2>Callers</h2>
 * <ul>
 *   <li>{@link com.chemical.chemistry.HazardRegistry} — merges the classifier
 *       result into the public {@code HazardAssessment} view.</li>
 *   <li>{@code ReactionEngine.GasEffects} — calls
 *       {@link com.chemical.chemistry.hazard.ToxicityEffects#plan} for gas
 *       exposure and applies the plan.</li>
 *   <li>{@code /chemical hazard} and the safety commands — display assessment
 *       and per-class switches.</li>
 *   <li>JUnit/self-test suites ({@code ToxicityClassSelfTest}) — assert every
 *       class parameter headless.</li>
 * </ul>
 */
package com.chemical.chemistry.hazard;
