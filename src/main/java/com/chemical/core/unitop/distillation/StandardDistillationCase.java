package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Frozen constants and evidence for the P3.5-3a standard case
 * (ethanol-water at 1 atm).
 *
 * <h2>Case definition (specification section 8.1)</h2>
 * <pre>
 *   F = 1.000000 mol/s, z_ethanol = 0.300000, saturated liquid (q = 1)
 *   P = 101325 Pa, N = 10 equilibrium stages, feed stage f = 5, R = 2.000000
 *   total condenser + independent partial-vapourisation reboiler (N + 1 = 11 VLE boundaries)
 * </pre>
 *
 * <h2>D scan outcome (deterministic, 2026-12-05, bundled data + this change)</h2>
 * <p>The frozen main grid {@code D/F in [0.20, 0.45], step 0.002} was run with
 * the exact NRTL gamma-phi VLE and the bundled enthalpy service. {@code D/F in
 * [0.20, 0.260]} converges (feasible CMO steady states with x_D around 0.760 and
 * x_B between 0.138 and 0.185). The lower end is feasible, so the specification's
 * envelope rule was applied: [0.15], [0.10] and [0.05] were all still feasible,
 * i.e. the feasible region extends below the 3-extension envelope. The reason is
 * structural: with feed stage 5 there are only five rectifying stages, and the
 * ethanol-water equilibrium curve is nearly tangent to the diagonal near the
 * 1 atm azeotrope, so at R = 2 the top composition is pinned near 0.76 mole
 * fraction ethanol for every feasible D. <b>No evaluated candidate meets the
 * demonstration target {@code x_D >= 0.80, x_B <= 0.05}</b>: the target needs
 * both a much larger rectifying duty (R or stage count) and a different feed
 * location.
 *
 * <h2>Frozen interim D*</h2>
 * <p>Per specification section 7.6 (no target-satisfying candidate), the widest
 * evaluated feasible interval is {@code [0.05, 0.260]} mol/s; its midpoint 0.155
 * is equidistant from the evaluated candidates 0.154 and 0.156, and the tie is
 * broken towards the smaller D. The frozen interim value is
 * <b>{@code D* = 0.154 mol/s}</b>. It is <b>not</b> the design target; the standard
 * case is documented as "target not met (scan-limited)". Runtime devices never
 * scan: the distillate flow is always an explicit parameter.</p>
 *
 * <p><b>Design-gap evidence (not a design change).</b> Moving only the feed stage
 * to 10 (a documented sensitivity) gives x_D = 0.8002, x_B = 0.0536 at D = 0.33
 * mol/s and x_D = 0.7995, x_B = 0.0427 at D = 0.34 mol/s (R = 2). The minimal
 * change is therefore the feed location / rectifying stage count, not additional
 * thermodynamic data.</p>
 */
public final class StandardDistillationCase
{
    private StandardDistillationCase()
    {
    }

    /** Human-readable case id used by reports and the spec backfill. */
    public static final String ID = "ethanol-water-1atm-p3.5-3a";
    /** Feed total molar flow, mol/s. */
    public static final double FEED_MOLAR_FLOW = 1.0;
    /** Feed ethanol mole fraction (water is the complement). */
    public static final double FEED_ETHANOL_MOLE_FRACTION = 0.30;
    /** Column pressure, Pa. */
    public static final double PRESSURE_PA = 101_325.0;
    /** Number of equilibrium stages inside the column (total condenser and reboiler excluded). */
    public static final int STAGE_COUNT = 10;
    /** Frozen feed stage (1-based from the top). */
    public static final int FEED_STAGE = 5;
    /** Frozen reflux ratio. */
    public static final double REFLUX_RATIO = 2.0;
    /** Frozen interim distillate flow (see class documentation), mol/s. */
    public static final double DISTILLATE_FLOW_INTERIM = 0.154;
    /** Demonstration target: top ethanol mole fraction. */
    public static final double TARGET_DISTILLATE_ETHANOL = 0.80;
    /** Demonstration target: bottoms ethanol mole fraction. */
    public static final double TARGET_BOTTOMS_ETHANOL = 0.05;

    public static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    public static final SpeciesId WATER = new SpeciesId("water");

    /** Feed composition in stable order (ethanol first). */
    public static Map<SpeciesId, Double> feedComposition()
    {
        LinkedHashMap<SpeciesId, Double> composition = new LinkedHashMap<>();
        composition.put(ETHANOL, FEED_ETHANOL_MOLE_FRACTION);
        composition.put(WATER, 1.0 - FEED_ETHANOL_MOLE_FRACTION);
        return composition;
    }

    /**
     * Builds the frozen interim-case input. The feed temperature must be the
     * saturated-liquid bubble point of the feed at the column pressure (computed
     * by the same VLE model by the case fixture); this class deliberately does
     * not create its own VLE model.
     */
    public static DistillationInput.Builder interimInput(double feedBubbleTemperatureK)
    {
        return DistillationInput.builder()
                .feed(FEED_MOLAR_FLOW, feedComposition())
                .feedTemperatureK(feedBubbleTemperatureK)
                .feedPressurePa(PRESSURE_PA)
                .pressurePa(PRESSURE_PA)
                .stageCount(STAGE_COUNT)
                .feedStage(FEED_STAGE)
                .refluxRatio(REFLUX_RATIO)
                .distillateFlow(DISTILLATE_FLOW_INTERIM);
    }
}
