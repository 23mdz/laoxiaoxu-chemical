/**
 * Drug-effect contract (V1.3a/V1.4): the eight authored drug dimensions, the
 * per-level dose table, structure-activity (SAR) inference and the metabolism
 * maths, all without a Minecraft class in sight.
 *
 * <h2>Problem it solves</h2>
 * <p>A drug product must know what a dose does (effect, duration, amplifier,
 * tolerance, addiction, metabolism) and the game must apply it consistently.
 * This package turns the two authored data documents
 * ({@code data/chemical/effects/drugs.json} and
 * {@code data/chemical/effects/sar_rules.json}) into typed, queryable
 * dimensions, so a data pack can add a drug or an SAR rule without touching
 * Java; the Minecraft-facing application lives in
 * {@link com.chemical.chemistry.DrugState} and
 * {@link com.chemical.item.MedicationItem}.</p>
 *
 * <h2>Invariants</h2>
 * <ul>
 *   <li>Every authored level is in {@code 1..5}; the dose resolution is
 *       {@value com.chemical.core.effect.EffectRegistry#DOSE_PRECISION_G} g and
 *       a dose is clamped into {@code 0..100} g by
 *       {@link com.chemical.core.effect.DrugMetabolism#roundDose(double)}.</li>
 *   <li>Missing or corrupt data never throws: the registry degrades to empty
 *       (no effects) and the server keeps running.</li>
 *   <li>Every value is an ESTIMATED game-balance approximation, not
 *       pharmacological data; provenance stays three-state
 *       (literature / estimated / unknown) and "unknown" is never guessed.</li>
 *   <li>Mutation is limited to the reloaded static snapshot; the public API is
 *       read-only and safe to call from the server thread and from JUnit.</li>
 * </ul>
 *
 * <h2>Dependency direction</h2>
 * <p><strong>This is a {@code core} package: it imports no Minecraft classes
 * (verified by {@code CoreNoMinecraftTest}) and no game-layer package.</strong>
 * It depends only downward on {@link com.chemical.core.sandbox} and
 * {@link com.chemical.core.species} contracts, plus the JDK and Gson. The
 * Minecraft adapter ({@code chemistry}, {@code item}, {@code command}) depends
 * on this package, never the other way round.</p>
 *
 * <h2>Callers</h2>
 * <ul>
 *   <li>{@link com.chemical.chemistry.DrugState} / {@link com.chemical.item.MedicationItem}
 *       — dose application, tolerance and addiction state.</li>
 *   <li>{@code ChemicalCommands} — the {@code /chemical drug} inspection and
 *       administration commands.</li>
 *   <li>JUnit suites that assert the shipped data and the dose maths headless.</li>
 * </ul>
 */
package com.chemical.core.effect;
