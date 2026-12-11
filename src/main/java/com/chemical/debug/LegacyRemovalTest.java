package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.OdeReactionAdapter;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionEngine;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * P2 legacy-removal guard: proves the data set is fully on the ODE kernel and
 * that the old one-shot engine can no longer be reached.
 *
 * <p>Checks:
 * <ul>
 *   <li>the shipped data set is 137 reactions: 130 stoichiometric + 7 unit
 *       operations, and every stoichiometric one runs on {@code solver = "ode"}
 *       (a channel reaction may carry the kinetics on its 28 channels);</li>
 *   <li>every stoichiometric reaction and every channel can be loaded into a
 *       vessel and ticked briefly without NaN/negative mass or a mass drift above
 *       5 %;</li>
 *   <li>unit operations keep their own tick path: nothing happens before their
 *       {@code duration_ticks} period and the operation fires once when it is
 *       reached;</li>
 *   <li>the registry rejects stoichiometric entries without {@code solver =
 *       "ode"} (the legacy settlement path is gone);</li>
 *   <li>an old-save engine NBT (reaction/step/progress/elapsed/cooldown) is
 *       ignored and the engine resets.</li>
 * </ul>
 */
public final class LegacyRemovalTest
{
    private static final int EXPECTED_TOTAL = 137;
    private static final int EXPECTED_OP_NONE = 130;
    private static final int EXPECTED_OP = 7;
    private static final int EXPECTED_CHANNELS = 28;
    private static final int SMOKE_TICKS = 100;
    private static final int SMOKE_CAPACITY_ML = 400_000;
    private static final double MAX_MASS_DRIFT = 0.05;
    /** Pure-consumption pseudo reactions intentionally remove their only reactant. */
    private static final java.util.Set<String> CONSUMING_PSEUDO = java.util.Set.of(
            "evaporate_water", "dry_contents");

    private LegacyRemovalTest()
    {
    }

    private static int FAILURES;

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run()
    {
        ChemicalMod.LOGGER.info("=== Chemical legacy-removal self-test ===");
        dataCoverage();
        odeSmokeSweep();
        unitOperationBeat();
        legacyRejection();
        legacyNbtReset();
        ChemicalMod.LOGGER.info("=== legacy-removal self-test done, {} failure(s) ===", FAILURES);
        return FAILURES;
    }

    /** All shipped data entries are on the ODE path; only 7 unit operations remain. */
    private static void dataCoverage()
    {
        int total = 0;
        int opNone = 0;
        int operations = 0;
        int ode = 0;
        int channels = 0;
        for (Reaction reaction : ReactionRegistry.all())
        {
            total++;
            if (reaction.isOperation())
            {
                operations++;
                continue;
            }
            opNone++;
            if (reaction.hasChannels())
            {
                // P3.6-3: a channel reaction carries its kinetics per channel
                boolean allOde = true;
                for (Reaction.Channel channel : reaction.channels())
                {
                    channels++;
                    if (channel.kinetics() == null || channel.kinetics().solver() != Reaction.Solver.ODE
                            || !OdeReactionAdapter.supports(reaction))
                        allOde = false;
                }
                if (allOde) ode++;
                continue;
            }
            if (reaction.kinetics() != null
                    && reaction.kinetics().solver() == Reaction.Solver.ODE
                    && OdeReactionAdapter.supports(reaction)) ode++;
        }
        check("data set is " + EXPECTED_TOTAL + " reactions (loaded " + total + ")", total == EXPECTED_TOTAL);
        check("data set has " + EXPECTED_OP_NONE + " stoichiometric reactions (loaded " + opNone + ")",
                opNone == EXPECTED_OP_NONE);
        check("data set has " + EXPECTED_OP + " unit operations (loaded " + operations + ")",
                operations == EXPECTED_OP);
        check("data set has " + EXPECTED_CHANNELS + " reaction channels (loaded " + channels + ")",
                channels == EXPECTED_CHANNELS);
        check("all " + EXPECTED_OP_NONE + " stoichiometric reactions are solver=ODE ("
                + ode + ")", ode == EXPECTED_OP_NONE);
    }

    /**
     * Short-tick sweep over every stoichiometric reaction and every channel: load
     * the declared batch at a temperature inside the window and check the kernel
     * keeps every amount finite and non-negative without a mass drift above 5 %.
     * A channel reaction is exercised once per channel, because its kinetic steps
     * only exist at the channel level.
     */
    private static void odeSmokeSweep()
    {
        List<String> failures = new ArrayList<>();
        int exercised = 0;
        for (Reaction reaction : ReactionRegistry.all())
        {
            if (reaction.isOperation()) continue;
            exercised++;
            if (reaction.hasChannels())
            {
                for (Reaction.Channel channel : reaction.channels())
                {
                    double low = Math.max(reaction.minTemperature(), channel.conditions().minTemperature());
                    double high = Math.min(reaction.maxTemperature(), channel.conditions().maxTemperature());
                    if (!(high > low)) high = low + 50.0;
                    double temperature = Math.min(high - 0.1, low + 25.0);
                    String failure = smokeOne(reaction.id() + "#" + channel.id(), reaction.vesselFlags(),
                            channel.inputs(), channel.catalysts(), temperature,
                            CONSUMING_PSEUDO.contains(reaction.id()));
                    if (failure != null) failures.add(failure);
                }
                continue;
            }
            double temperature = reaction.minTemperature() + 25.0;
            if (Double.isFinite(reaction.maxTemperature()) && reaction.maxTemperature() < Double.MAX_VALUE)
                temperature = Math.min(temperature, reaction.maxTemperature() - 0.1);
            temperature = Math.max(reaction.minTemperature(), temperature);
            String failure = smokeOne(reaction.id(), reaction.vesselFlags(), reaction.inputs(),
                    reaction.catalystSpecs(), temperature, CONSUMING_PSEUDO.contains(reaction.id()));
            if (failure != null) failures.add(failure);
        }
        check("all " + exercised + " stoichiometric reactions survive a " + SMOKE_TICKS
                + "-tick ODE smoke run (finite, non-negative, <=5% mass drift)",
                exercised == EXPECTED_OP_NONE && failures.isEmpty());
        if (!failures.isEmpty())
            ChemicalMod.LOGGER.error("[FAIL] ODE smoke failures: {}", failures);
    }

    /** Runs one batch/channel smoke case; returns a failure description or null. */
    private static String smokeOne(String label, List<String> carriedFlags,
                                   List<Reaction.Amount> inputs, List<Reaction.Catalyst> catalysts,
                                   double temperature, boolean consumingPseudo)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(SMOKE_CAPACITY_ML);
        for (Reaction.Amount input : inputs)
        {
            container.insert(input.id(), input.grams());
            container.setPurity(input.id(), purityFor(input));
        }
        for (Reaction.Catalyst catalyst : catalysts)
        {
            container.insert(catalyst.id(), catalyst.grams());
            if (catalyst.purity() > 0) container.setPurity(catalyst.id(), Math.min(1.0, catalyst.purity() + 0.02));
        }
        container.setTemperature(temperature);

        Set<String> flags = new LinkedHashSet<>(carriedFlags);
        flags.add("MIXES");
        StubHost host = new StubHost(container, flags)
                .withStirring(true)
                .withHeated(true)
                .withHeaterPower(600.0);
        ReactionEngine engine = new ReactionEngine(host);
        double initialMass = trackedMass(container, catalysts);
        boolean finite = true;
        for (int tick = 0; tick < SMOKE_TICKS; tick++)
        {
            // isothermal smoke run: the sweep checks kernel/mass sanity, not a
            // thermal runaway, so the batch is held at its window temperature
            container.setTemperature(temperature);
            engine.tick();
            if (!Double.isFinite(container.getTemperature())
                    || container.getTemperature() < 0 || container.getTemperature() > 2000)
                finite = false;
            for (double mass : container.getContents().values())
                if (!Double.isFinite(mass) || mass < 0) finite = false;
        }
        double finalMass = trackedMass(container, catalysts);
        double drift = Math.abs(finalMass - initialMass) / Math.max(1e-9, initialMass);
        // the two pure-consumption pseudo reactions are expected to shrink the
        // batch (that is what they do); every stoichiometric reaction must not
        boolean massOk = consumingPseudo || drift <= MAX_MASS_DRIFT;
        if (finite && Double.isFinite(finalMass) && massOk) return null;
        return label + " (mass " + String.format("%.2f", initialMass) + " -> "
                + String.format("%.2f", finalMass) + " g, drift "
                + String.format("%.2f", 100.0 * drift) + "%, finite=" + finite + ")";
    }

    /** Assay used by the sweep: satisfy the declared gate without changing the data. */
    private static double purityFor(Reaction.Amount amount)
    {
        double purity = amount.purity() > 0 ? Math.min(1.0, amount.purity() + 0.02) : 0.95;
        if (amount.maxPurity() < 1.0)
            purity = Math.min(purity, Math.max(0.01, amount.maxPurity() - 0.01));
        return purity;
    }

    /**
     * Total mass without the catalyst charges: the kernel's first-order catalyst
     * deactivation consumes the decaying species, so only the non-catalyst mass
     * is expected to be conserved by the reaction itself.
     */
    private static double trackedMass(SimpleChemicalContainer container, List<Reaction.Catalyst> catalysts)
    {
        double total = container.getTotalMass();
        for (Reaction.Catalyst catalyst : catalysts)
            total -= container.getMass(catalyst.id());
        return total;
    }

    /**
     * Unit operations keep their independent beat: a distillation does not move
     * anything before its duration elapses and fires exactly once at the beat.
     */
    private static void unitOperationBeat()
    {
        Reaction operation = ReactionRegistry.get("distill_operation").orElse(null);
        check("distill unit operation is loaded", operation != null && operation.isOperation());
        if (operation == null) return;
        check("unit operation has no ODE kinetics", operation.kinetics() == null
                && !OdeReactionAdapter.supports(operation));
        int duration = Math.max(1, operation.durationTicks());

        var still = new SimpleChemicalContainer(5000);
        var receiver = new SimpleChemicalContainer(5000);
        still.insert("ethanol", 50.0);
        still.setTemperature(90.0);
        var host = new StubHost(still, Set.of("REACTOR", "DISTILLS", "CONDENSES")).withNeighbor(receiver);
        var engine = new ReactionEngine(host);
        for (int tick = 0; tick < duration - 1; tick++) engine.tick();
        double beforeBeat = receiver.getMass("ethanol");
        for (int tick = 0; tick < 3; tick++) engine.tick();
        double afterBeat = receiver.getMass("ethanol");
        check("unit operation does not fire before its " + duration + "-tick beat (receiver "
                        + String.format("%.3f", beforeBeat) + " g)",
                beforeBeat < 1e-9);
        check("unit operation fires once on its beat (receiver " + String.format("%.2f", afterBeat) + " g)",
                afterBeat > 0.0);
    }

    /** The registry rejects every stoichiometric entry that is not explicitly ODE. */
    private static void legacyRejection()
    {
        Reaction missing = ReactionRegistry.parse(JsonParser.parseString("""
                {"id": "legacy_missing", "inputs": [{"id": "water", "grams": 18.0}],
                 "outputs": [{"id": "water", "grams": 18.0}]}
                """).getAsJsonObject());
        Reaction declaredLegacy = ReactionRegistry.parse(JsonParser.parseString("""
                {"id": "legacy_declared", "inputs": [{"id": "water", "grams": 18.0}],
                 "outputs": [{"id": "water", "grams": 18.0}],
                 "kinetics": {"solver": "legacy", "rate_constant_per_s": 0.1}}
                """).getAsJsonObject());
        Reaction valid = ReactionRegistry.parse(JsonParser.parseString("""
                {"id": "legacy_valid", "inputs": [{"id": "water", "grams": 18.0}],
                 "outputs": [{"id": "water", "grams": 18.0}],
                 "kinetics": {"solver": "ode", "rate_constant_per_s": 0.1,
                              "activation_energy_kj_per_mol": 10.0}}
                """).getAsJsonObject());
        check("registry rejects stoichiometric entries without solver=ode",
                missing == null && declaredLegacy == null);
        check("registry still accepts a valid solver=ode entry", valid != null
                && valid.kinetics().solver() == Reaction.Solver.ODE);
    }

    /** An old-save legacy engine tag is ignored and resets the engine. */
    private static void legacyNbtReset()
    {
        var tag = new net.minecraft.nbt.CompoundTag();
        tag.putInt("data_version", 1);
        tag.putString("reaction", "esterification");
        tag.putInt("step", 2);
        tag.putInt("progress", 50);
        tag.putInt("elapsed", 400);
        tag.putInt("cooldown", 20);
        tag.putString("cooldown_id", "esterification");
        var container = new SimpleChemicalContainer(1000);
        container.insert("water", 100.0);
        var engine = new ReactionEngine(new StubHost(container, Set.of("REACTOR")));
        engine.load(tag);
        check("legacy engine NBT is ignored and resets the engine (active="
                        + engine.getActiveReaction() + ", phase='" + engine.getPhase() + "')",
                engine.getActiveReaction() == null && engine.getPhase().isEmpty());
        check("new engine save carries no legacy state machine",
                engine.save().getInt("data_version") == 2 && !engine.save().contains("step")
                        && !engine.save().contains("cooldown"));
    }
}
