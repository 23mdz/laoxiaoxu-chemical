package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.SubstanceManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.Optional;

/**
 * Runs data-driven reactions/operations inside a vessel. One reaction at a
 * time. The host supplies the container, environment facts (heat, stir,
 * flags) and a place where gases escape when the vessel is not sealed.
 */
public class ReactionEngine
{
    /** World-facing side of the vessel. */
    public interface Host
    {
        IChemicalContainer getContainer();

        Level getLevel();

        BlockPos getBlockPos();

        /** True when the host supports this flag (apparatus flag / attachment / machine below). */
        boolean supports(String flag);

        /** True when the host is actively heated. */
        boolean isHeated();

        /** True when the host is actively stirred. */
        boolean isStirring();

        /**
         * Optional neighbouring vessel supplied by the host (tests, or hosts
         * that track their own plumbing). Default: none.
         */
        default IChemicalContainer neighborContainer()
        {
            return null;
        }

        /**
         * Distillate recovery fraction of the condenser/column mounted on the
         * vessel (0 = none, so the legacy full-recovery behaviour applies).
         */
        default double condenserEfficiency()
        {
            return 0.0;
        }

        /** Explicit heater power for the ODE kernel, W (0 = none). */
        default double heaterPowerWatts()
        {
            return 0.0;
        }

        /** Coolant inlet temperature, K. */
        default double coolantTemperatureK()
        {
            return 293.15;
        }

        /** Coolant flow, L/s (pump RPM decides it on the game side). */
        default double coolantFlowLPerS()
        {
            return 0.0;
        }

        /** Dropping-funnel reservoir, or null when no funnel is mounted. */
        default IChemicalContainer dosingSource()
        {
            return null;
        }

        /** Dropping-funnel rate in mL per game tick. */
        default double doseMlPerTick()
        {
            return 0.0;
        }
    }

    private final Host host;
    private String activeReaction;
    /** Set once so a full receiver is reported, not spammed every tick. */
    private boolean overflowLogged;
    /** Current step of a serial reaction (0 when single-shot). */
    private int stepIndex;
    /** Last matched reaction id; step state survives the per-tick reset. */
    private String lastReactionId;
    /** Initial limiting-reactant moles for the ODE conversion diagnostic. */
    private double odeLimitingInitial;
    /** Last ODE network result (rates for the panel). */
    private OdeReactionAdapter.OdeResult lastOde;
    private boolean odeActive;
    /** Ticks this reaction instance has been running (state machine / over-reaction). */
    private int elapsed;
    /** Current phase for the status screen: cold / warm / optimal / over / side:<type> / "". */
    private String phase = "";
    /** After a completed serial reaction the same id is ignored for this many ticks. */
    private int cooldown;
    private String cooldownId = "";
    private int progress;
    private int totalDuration;
    /** Cached match: re-evaluated only on content/temperature changes. */
    private Reaction matched;
    private double matchedAtTemp = Double.NaN;
    private int ticksSinceMatch;

    public ReactionEngine(Host host)
    {
        this.host = host;
    }

    public String getActiveReaction()
    {
        return activeReaction;
    }

    public float getProgress()
    {
        return totalDuration <= 0 ? 0 : (float) progress / totalDuration;
    }

    /** Advance one tick. Returns the reaction that finished, if any. */
    public Optional<Reaction> tick()
    {
        IChemicalContainer container = host.getContainer();
        if (container.isEmpty())
        {
            reset();
            matched = null;
            return Optional.empty();
        }

        applySafety(container);

        Reaction reaction = refreshMatch(container);
        if (reaction == null)
        {
            reset();
            lastReactionId = null;
            stepIndex = 0;
            elapsed = 0;
            phase = "";
            odeLimitingInitial = 0;
            return Optional.empty();
        }
        if (!reaction.id().equals(lastReactionId))
        {
            lastReactionId = reaction.id();
            progress = 0;
            stepIndex = 0;
            elapsed = 0;
            phase = "";
        }
        if (OdeReactionAdapter.supports(reaction))
        {
            java.util.List<Reaction> odeReactions = eligibleOdeReactions(container);
            if (odeReactions.isEmpty()) odeReactions = java.util.List.of(reaction);
            Reaction primary = OdeReactionAdapter.supports(reaction) ? reaction : odeReactions.get(0);
            activeReaction = primary.id();
            lastReactionId = primary.id();
            odeActive = true;
            double[] reference = {odeLimitingInitial};
            lastOde = OdeReactionAdapter.step(container, odeReactions, primary,
                    host.heaterPowerWatts(), host.coolantTemperatureK(), host.coolantFlowLPerS(),
                    host.dosingSource(), host.doseMlPerTick(), reference);
            odeLimitingInitial = reference[0];
            if (lastOde == null)
            {
                odeActive = false;
                return Optional.empty();
            }
            totalDuration = 100;
            progress = (int) Math.round(Math.max(0.0, lastOde.conversion()) * 100);
            phase = lastOde.conversion() >= 0.999 ? "finished" : "ode";
            if (lastOde.conversion() >= 0.999)
            {
                odeLimitingInitial = 0;
                odeActive = false;
                reset();
                return Optional.of(primary);
            }
            return Optional.empty();
        }
        odeActive = false;
        lastOde = null;
        if (cooldown > 0 && reaction.id().equals(cooldownId))
        {
            cooldown--;
            progress = 0;
            return Optional.empty();
        }
        if (cooldown > 0) cooldown--;
        activeReaction = reaction.id();
        elapsed++;
        // live phase for the status screen (refined again at execution time)
        phase = "";
        if (reaction.thermalWindow() != null) phase = windowState(reaction, container);
        if (reaction.overReaction() != null && isOverReaction(reaction, container, elapsed)) phase = "over";
        if (!reaction.sideReactions().isEmpty())
        {
            var earlySide = triggeredSide(reaction, container);
            if (earlySide != null) phase = "side:" + earlySide.trigger();
        }
        if (reaction.isMultiStep())
        {
            stepIndex = Math.min(stepIndex, reaction.steps().size() - 1);
            totalDuration = Math.max(1, reaction.steps().get(stepIndex).durationTicks());
        }
        else if (reaction.kinetics() != null)
        {
            boolean catalyst = reaction.catalysts().stream().allMatch(a ->
                    container.getMass(a.id()) >= a.grams() - Math.max(1e-6, a.grams() * 1e-3));
            totalDuration = com.chemical.reaction.KineticSolver.durationTicks(
                    reaction, container, container.getTemperature(), catalyst, host.isStirring());
        }
        else
        {
            totalDuration = Math.max(1, reaction.durationTicks());
        }
        double windowRate = windowRateFactor(reaction, container);
        if (windowRate < 1.0)
            totalDuration = Math.max(1, (int) Math.round(totalDuration / Math.max(0.01, windowRate)));

        // windowed reactions release their enthalpy gradually, so heating,
        // cooling water and ambient loss can reach a steady state
        if (reaction.thermalWindow() != null && reaction.enthalpyKj() != 0 && reaction.durationTicks() > 0)
        {
            double batch = com.chemical.reaction.Stoichiometry.of(reaction).batchExtentMol();
            double capacity = com.chemical.chemistry.EnergyBalance.heatCapacity(container);
            if (batch > 0 && capacity > 0)
            {
                double perTick = -reaction.enthalpyKj() * 1000.0 * batch
                        / reaction.durationTicks() / capacity;
                double next = Math.max(0.0, Math.min(1500.0, container.getTemperature() + perTick));
                container.setTemperature(next);
            }
        }

        // induction time: no product before under_reaction_ticks
        Reaction.TimeBehavior timing = reaction.timeBehavior();
        if (timing != null && timing.underTicks() > 0 && elapsed <= timing.underTicks())
        {
            progress = 0;
            phase = "under";
            return Optional.empty();
        }

        progress++;
        if (progress < totalDuration)
            return Optional.empty();

        phase = "";
        if (reaction.thermalWindow() != null)
            phase = windowState(reaction, container);

        // side reactions pre-empt the main reaction (highest priority trigger)
        Reaction.SideReaction side = triggeredSide(reaction, container);
        if (side != null)
        {
            executeSide(reaction, side);
            progress = 0;
            phase = "side:" + side.trigger();
            return Optional.empty();
        }

        // over-reaction while overheated or past the optimal time
        if (reaction.overReaction() != null && isOverReaction(reaction, container, elapsed))
        {
            executeOver(reaction);
            progress = 0;
            phase = "over";
            return Optional.empty();
        }

        if (!reaction.isMultiStep())
        {
            boolean ok = execute(reaction);
            reset();
            return ok ? Optional.of(reaction) : Optional.empty();
        }

        // serial reaction: run the current step, then continue with the next one
        boolean stepOk = executeStep(reaction, stepIndex);
        progress = 0;
        if (!stepOk)
        {
            reset();
            return Optional.empty();
        }
        stepIndex++;
        if (stepIndex < reaction.steps().size())
            return Optional.empty();
        stepIndex = 0;
        cooldownId = reaction.id();
        cooldown = 20;
        reset();
        return Optional.of(reaction);
    }

    /**
     * Over-pressure venting and superheating ("bumping") feedback, on the
     * server only. The pure logic lives in {@link com.chemical.chemistry.Safety}
     * so it stays unit-testable; here we only add the world effects.
     */
    private void applySafety(IChemicalContainer container)
    {
        double vented = com.chemical.chemistry.Safety.vent(container);
        boolean bumping = com.chemical.chemistry.Safety.isBumping(container, host.isStirring());
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();
        if (level == null || level.isClientSide) return;

        if (vented > 1e-6)
            level.addParticle(ParticleTypes.CLOUD,
                    pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 0, 0.06, 0);
        if (bumping)
            level.addParticle(ParticleTypes.BUBBLE,
                    pos.getX() + 0.3 + level.random.nextDouble() * 0.4,
                    pos.getY() + 0.6,
                    pos.getZ() + 0.3 + level.random.nextDouble() * 0.4, 0, 0.06, 0);
    }

    /**
     * Re-resolves the matching reaction only when contents changed, the
     * temperature moved, or a periodic safety re-check is due (machines like
     * the stirrer can be added/removed without touching the container).
     */
    private Reaction refreshMatch(IChemicalContainer container)
    {
        boolean diluted = normalizeConcentrations(container);
        boolean decomposed = applyDecompositions(container);
        boolean contentChanged = diluted || decomposed
                || (container instanceof com.chemical.container.SimpleChemicalContainer sc
                && sc.consumeDirty());
        double temp = container.getTemperature();
        boolean tempShift = Double.isNaN(matchedAtTemp) || Math.abs(temp - matchedAtTemp) >= 3.0;
        ticksSinceMatch++;
        if (matched == null || contentChanged || tempShift || ticksSinceMatch >= 60)
        {
            matched = findMatching();
            matchedAtTemp = temp;
            ticksSinceMatch = 0;
        }
        return matched;
    }

    /** Runs one step of a serial reaction (no enthalpy/selectivity in this stage). */
    private boolean executeStep(Reaction reaction, int index)
    {
        if (index < 0 || index >= reaction.steps().size()) return false;
        Reaction.Step step = reaction.steps().get(index);
        IChemicalContainer container = host.getContainer();
        for (Reaction.Amount input : step.inputs())
            if (!hasInput(container, input)) return false;
        for (Reaction.Amount input : step.inputs())
            container.extract(input.id(), input.grams());
        for (Reaction.Amount output : step.outputs())
            applyOutput(container, output, 1.0);
        return true;
    }

    private boolean execute(Reaction reaction)
    {
        IChemicalContainer container = host.getContainer();
        ReactionOperation operation = OperationRegistry.get(reaction.op());
        if (operation != null)
            return operation.run(this, reaction);

        IChemicalContainer container2 = host.getContainer();
        boolean ok = true;
        for (Reaction.Amount input : reaction.inputs())
            if (!hasInput(container2, input)) ok = false;
        for (Reaction.Amount catalyst : reaction.catalysts())
            if (!hasInput(container2, catalyst)) ok = false;
        if (!ok) return false;

        double conversion = com.chemical.reaction.KineticSolver.conversionFraction(reaction)
                * conversionCurveFactor(reaction, elapsed);
        conversion = Math.max(0.0, Math.min(1.0, conversion));
        com.chemical.reaction.Stoichiometry stoich = com.chemical.reaction.Stoichiometry.of(reaction);
        double excessScale = 0.0;
        if (reaction.excessBehavior() != null)
        {
            var eb = reaction.excessBehavior();
            double ratio = stoich.molarRatio(container2, eb.substance());
            if (ratio > eb.maxMolarRatio())
            {
                excessScale = Math.min(1.0, ratio - eb.maxMolarRatio());
                conversion *= Math.max(0.0, Math.min(1.0, eb.mainRateFactor()));
            }
        }
        double selectivity = Math.max(0.0, Math.min(1.0, reaction.selectivity()));
        double mainScale = conversion * selectivity;
        double sideScale = conversion * (1.0 - selectivity);
        // temperature change must be computed while the reactants are still there
        double heatDelta = reaction.thermalWindow() != null ? 0.0
                : com.chemical.chemistry.EnergyBalance.temperatureDelta(container2, reaction) * conversion;

        for (Reaction.Amount input : reaction.inputs())
            container2.extract(input.id(), input.grams() * conversion);
        for (Reaction.Amount output : reaction.outputs())
            applyOutput(container2, output, mainScale);
        for (Reaction.Amount side : reaction.sideProducts())
            applyOutput(container2, side, sideScale);
        if (excessScale > 0 && reaction.excessBehavior() != null)
            for (Reaction.Amount side : reaction.excessBehavior().overExcessSideProducts())
                applyOutput(container2, side, excessScale);
        // catalyst deactivation (data driven; 0 = unchanged, legacy default)
        double loss = reaction.kinetics() == null ? 0.0 : reaction.kinetics().catalystLoss();
        if (loss > 0)
            for (Reaction.Amount catalyst : reaction.catalysts())
                container2.extract(catalyst.id(), catalyst.grams() * Math.min(1.0, loss));
        if (heatDelta != 0)
            container2.setTemperature(Math.max(0.0, Math.min(1500.0, container2.getTemperature() + heatDelta)));
        return true;
    }

    /**
     * Thermal decomposition: substances held above their stability temperature
     * break down into the products from the decomposition rule table.
     */
    private boolean applyDecompositions(IChemicalContainer container)
    {
        if (com.chemical.chemistry.DecompositionRegistry.isEmpty()) return false;
        if (container.getContents().isEmpty()) return false;
        boolean changed = false;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            var optional = com.chemical.chemistry.DecompositionRegistry.get(id);
            if (optional.isEmpty()) continue;
            var rule = optional.get();
            double temperature = container.getTemperature();
            if (temperature <= rule.aboveCelsius()) continue;
            if (container.getPurity(id) + 1e-6 < rule.minPurity()) continue;
            double mass = container.getMass(id);
            if (mass <= 1e-6) continue;
            double fraction = Math.min(1.0, mass / rule.amount());
            container.extract(id, rule.amount() * fraction);
            for (var product : rule.outputs())
                applyOutput(container, new Reaction.Amount(product.id(), product.grams() * fraction,
                        1.0, 1.0, "container"));
            changed = true;
        }
        return changed;
    }

    /** Mass and assay check for one reaction ingredient (0.1 % mass tolerance). */
    private static boolean hasInput(IChemicalContainer container, Reaction.Amount amount)
    {
        double tolerance = Math.max(1e-6, amount.grams() * 1e-3);
        if (container.getMass(amount.id()) < amount.grams() - tolerance) return false;
        double purity = container.getPurity(amount.id());
        if (amount.purity() > 0 && purity + 1e-6 < amount.purity()) return false;
        return purity <= amount.maxPurity() + 1e-6;
    }

    /**
     * Assay follows composition for liquids: once water is present, the
     * purity of every other liquid becomes its mass fraction of the mixture,
     * so pouring water into concentrated acid really dilutes it. Solids keep
     * their own assay (impurity content), which is what recrystallisation
     * improves.
     */
    private static boolean normalizeConcentrations(IChemicalContainer container)
    {
        if (container.getMass("water") <= 1e-6) return false;
        if (container.getContents().size() <= 1) return false;
        double total = 0;
        for (double mass : container.getContents().values()) total += mass;
        if (total <= 1e-6) return false;

        boolean changed = false;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            if ("water".equals(id)) continue;
            if (SubstanceManager.getOrFallback(id).state() != SubstanceState.LIQUID) continue;
            double fraction = container.getMass(id) / total;
            // only major components behave like solutions; trace catalysts keep their assay
            if (fraction < 0.05) continue;
            double expected = Math.max(0.01, Math.min(1.0, fraction));
            if (Math.abs(container.getPurity(id) - expected) > 0.01)
            {
                container.setPurity(id, expected);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Hot dissolution: a soluble solid below the saturation point of the hot
     * solvent dissolves completely (flagged as dissolved for cooling later).
     */
    boolean runDissolution()
    {
        IChemicalContainer container = host.getContainer();
        double water = container.getMass("water");
        if (water <= 0 || container.getTemperature() < 60) return false;
        boolean changed = false;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            var s = SubstanceManager.getOrFallback(id);
            if (s.state() != SubstanceState.SOLID) continue;
            var solubility = com.chemical.chemistry.SolubilityRegistry.get(id);
            if (solubility.isEmpty()) continue;
            if (container.isDissolved(id)) continue;
            double saturation = solubility.get().at(container.getTemperature()) * water / 100.0;
            if (container.getMass(id) <= saturation)
            {
                container.setDissolved(id, true);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Cooling crystallisation: when a hot solution cools, everything above the
     * cold saturation point crystallises out and the crystal becomes purer
     * (impurities stay dissolved in the mother liquor).
     */
    boolean runCoolingCrystallisation()
    {
        IChemicalContainer container = host.getContainer();
        double water = container.getMass("water");
        if (water <= 0 || container.getTemperature() > 30) return false;
        boolean changed = false;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            if (!container.isDissolved(id)) continue;
            var solubility = com.chemical.chemistry.SolubilityRegistry.get(id);
            if (solubility.isEmpty()) continue;
            double saturation = solubility.get().at(container.getTemperature()) * water / 100.0;
            double mass = container.getMass(id);
            if (mass > saturation)
            {
                container.setDissolved(id, false);
                container.setPurity(id, Math.min(0.99, container.getPurity(id) + 0.08));
                container.extract("water", Math.min(water, 0.5));
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Electrolytic refining: in an electrolysis cell, impure copper in a
     * copper salt solution is refined towards 99 % purity.
     */
    boolean runRefining()
    {
        IChemicalContainer container = host.getContainer();
        if (container.getMass("copper") <= 0) return false;
        double purity = container.getPurity("copper");
        if (purity >= 0.99) return false;
        container.setPurity("copper", Math.min(0.99, purity + 0.1));
        return true;
    }

    /**
     * Recrystallisation: a crystal that is beyond saturation in water slowly
     * becomes purer at low temperature (impurities stay in the mother liquor).
     * Gated by the solubility table so only supersaturated systems purify.
     */
    boolean runRecrystallisation()
    {
        IChemicalContainer container = host.getContainer();
        if (container.getTemperature() > 25) return false;
        double water = container.getMass("water");
        if (water <= 0) return false;

        String target = null;
        double bestPurity = 1.0;
        for (String id : container.getContents().keySet())
        {
            var s = SubstanceManager.getOrFallback(id);
            if (s.state() != SubstanceState.SOLID) continue;
            var solubility = com.chemical.chemistry.SolubilityRegistry.get(id);
            if (solubility.isEmpty()) continue;
            // grams dissolved per 100 g water at this temperature
            double saturation = solubility.get().at(container.getTemperature()) * water / 100.0;
            double solidMass = container.getMass(id);
            if (solidMass <= saturation) continue; // still fully dissolved: nothing to crystallise
            double purity = container.getPurity(id);
            if (purity < 0.98 && purity < bestPurity)
            {
                bestPurity = purity;
                target = id;
            }
        }
        if (target == null) return false;
        container.setPurity(target, Math.min(0.98, bestPurity + 0.08));
        container.setDissolved(target, false);
        container.extract("water", Math.min(water, 0.5));
        return true;
    }

    /**
     * Boiling-point separation: the lowest-boiling liquid distils into the
     * neighbouring vessel. When water is present and the substance has a
     * minimum-boiling azeotrope, the distillate cannot be richer than the
     * azeotropic fraction (e.g. 95.6 % ethanol, 68 % nitric acid).
     *
     * <p>When two liquids have close boiling points the distillate is a
     * mixture unless a fractionating column is mounted (FRACTIONATES).</p>
     */
    boolean runDistillation()
    {
        IChemicalContainer container = host.getContainer();
        IChemicalContainer neighbor = findNeighborVessel();
        if (neighbor == null || neighbor.getFreeVolume() <= 1e-6) return false;

        String candidate = null;
        double bestBoiling = Double.MAX_VALUE;
        String second = null;
        double secondBoiling = Double.MAX_VALUE;
        for (String id : container.getContents().keySet())
        {
            var s = SubstanceManager.getOrFallback(id);
            if (s.state() != SubstanceState.LIQUID) continue;
            if (s.boilingC() < bestBoiling)
            {
                secondBoiling = bestBoiling;
                second = candidate;
                bestBoiling = s.boilingC();
                candidate = id;
            }
            else if (s.boilingC() < secondBoiling)
            {
                secondBoiling = s.boilingC();
                second = id;
            }
        }
        if (candidate == null) return false;
        if (container.getTemperature() < bestBoiling) return false;

        double take = Math.min(container.getMass(candidate), 20.0);
        double efficiency = host.condenserEfficiency();
        if (efficiency <= 0) efficiency = 1.0;
        efficiency = Math.max(0.0, Math.min(1.0, efficiency));
        double sourcePurity = container.getPurity(candidate); // read before extraction
        var azeotrope = com.chemical.chemistry.AzeotropeRegistry.get(candidate);
        double waterMass = container.getMass("water");
        boolean fractionating = host.supports("FRACTIONATES");
        boolean closeBoiling = second != null && (secondBoiling - bestBoiling) < 25.0 && !fractionating
                && !"water".equals(second);

        if (azeotrope.isPresent() && waterMass > 0)
        {
            double f = azeotrope.get().fraction();
            double waterTake = take * (1 - f) / f;
            if (waterTake > waterMass)
            {
                waterTake = waterMass;
                take = waterTake * f / (1 - f);
            }
            if (take <= 0) return false;
            double got = container.extract(candidate, take);
            if (got > 0)
            {
                double leftover = neighbor.insert(candidate, got * efficiency);
                if (leftover > 1e-6) reportOverflow(candidate, leftover);
                neighbor.setPurity(candidate, f);
            }
            double water = container.extract("water", waterTake);
            if (water > 0) neighbor.insert("water", water);
            return got > 0;
        }

        double got = container.extract(candidate, take);
        if (got <= 0) return false;
        double leftover = neighbor.insert(candidate, got * efficiency);
        if (leftover > 1e-6) reportOverflow(candidate, leftover);
        neighbor.setPurity(candidate, sourcePurity);

        if (closeBoiling)
        {
            // no column: the second liquid co-distils (impure fraction)
            double co = container.extract(second, Math.min(container.getMass(second), take * 0.4));
            if (co > 0)
            {
                neighbor.insert(second, co);
                neighbor.setPurity(second, container.getPurity(second));
            }
            neighbor.setPurity(candidate, Math.min(sourcePurity, 0.8));
        }
        return true;
    }

    /** Moves every liquid into an adjacent vessel; solids stay behind. */
    boolean runFiltration()
    {
        IChemicalContainer container = host.getContainer();
        IChemicalContainer neighbor = findNeighborVessel();
        if (neighbor == null || neighbor.getFreeVolume() <= 1e-6) return false;

        boolean hasSolid = container.getContents().keySet().stream()
                .map(SubstanceManager::getOrFallback)
                .anyMatch(s -> s.state() == SubstanceState.SOLID);
        boolean hasLiquid = container.getContents().keySet().stream()
                .map(SubstanceManager::getOrFallback)
                .anyMatch(s -> s.state() == SubstanceState.LIQUID);
        if (!hasSolid || !hasLiquid) return false;

        double moved = com.chemical.container.ContainerTransfer.move(container, neighbor, true);
        return moved > 0;
    }

    /** Moves every non-water liquid into an adjacent vessel (extraction). */
    boolean runExtraction()
    {
        IChemicalContainer container = host.getContainer();
        IChemicalContainer neighbor = findNeighborVessel();
        if (neighbor == null || neighbor.getFreeVolume() <= 1e-6) return false;

        boolean hasExtractable = container.getContents().keySet().stream()
                .filter(id -> !"water".equals(id))
                .map(SubstanceManager::getOrFallback)
                .anyMatch(s -> s.state() == SubstanceState.LIQUID);
        boolean hasWater = container.getContents().containsKey("water");
        if (!hasExtractable || !hasWater) return false;

        double moved = 0;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            if ("water".equals(id)) continue;
            var s = SubstanceManager.getOrFallback(id);
            if (s.state() != SubstanceState.LIQUID) continue;
            moved += moveOne(container, neighbor, id);
        }
        return moved > 0;
    }

    private double moveOne(IChemicalContainer from, IChemicalContainer to, String id)
    {
        double free = to.getFreeVolume();
        if (free <= 1e-6) return 0;
        double perGram = SubstanceManager.getOrFallback(id).volumeOf(1.0);
        double take = Math.min(from.getMass(id), free / perGram);
        if (take <= 0) return 0;
        double got = from.extract(id, take);
        double leftover = to.insert(id, got);
        if (leftover > 0) from.insert(id, leftover);
        return got - leftover;
    }

    /** Reports a full receiver once, then shows a spill particle on later ticks. */
    private void reportOverflow(String id, double grams)
    {
        if (!overflowLogged)
        {
            overflowLogged = true;
            com.chemical.ChemicalMod.LOGGER.warn(
                    "Receiver overflow: {} g of {} spilled (receiver full)", String.format("%.2f", grams), id);
        }
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();
        if (level != null && !level.isClientSide)
            level.addParticle(ParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 0, 0.06, 0);
    }

    private void applyOutput(IChemicalContainer container, Reaction.Amount output)
    {
        applyOutput(container, output, 1.0);
    }

    private void applyOutput(IChemicalContainer container, Reaction.Amount output, double scale)
    {
        Substance s = SubstanceManager.getOrFallback(output.id());
        double grams = output.grams() * scale;
        IChemicalContainer target = container;
        switch (output.route())
        {
            case "leak" ->
            {
                if (s.state() == SubstanceState.GAS && container.isSealed())
                    target = container;
                else
                {
                    leak(s, grams);
                    return;
                }
            }
            case "neighbor" ->
            {
                IChemicalContainer neighbor = findNeighborVessel();
                if (neighbor != null && neighbor.getFreeVolume() >= s.volumeOf(grams))
                    target = neighbor;
                else if (s.state() == SubstanceState.GAS && !container.isSealed())
                {
                    leak(s, grams);
                    return;
                }
                else if (neighbor != null)
                {
                    reportOverflow(output.id(), grams);
                }
            }
            default ->
            {
                if (s.state() == SubstanceState.GAS && !container.isSealed())
                {
                    leak(s, grams);
                    return;
                }
            }
        }
        target.insert(output.id(), grams);
        // products are not automatically pure
        if (output.purity() < 0.999)
        {
            double existing = target.getMass(output.id());
            double purity = (target.getPurity(output.id()) * existing + output.purity() * grams)
                    / Math.max(1e-9, existing + grams);
            target.setPurity(output.id(), purity);
        }
    }

    /** Finds a vessel next to this one. */
    private IChemicalContainer findNeighborVessel()
    {
        IChemicalContainer supplied = host.neighborContainer();
        if (supplied != null) return supplied;
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();
        if (level == null) return null;
        for (Direction dir : Direction.values())
        {
            BlockEntity be = level.getBlockEntity(pos.relative(dir));
            if (be instanceof com.chemical.blockentity.VesselBlockEntity vessel)
                return vessel.getContainer();
        }
        return null;
    }

    private void leak(Substance gas, double grams)
    {
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();

        // a host-supplied neighbour (tests / plumbing) catches first
        double remaining = grams;
        IChemicalContainer supplied = host.neighborContainer();
        if (supplied != null)
            remaining = captureGas(supplied, gas, remaining);

        if (level == null || level.isClientSide) return; // nowhere to show the leak
        if (remaining <= 1e-6) return;

        for (Direction dir : Direction.values())
        {
            if (remaining <= 1e-6) break;
            BlockEntity be = level.getBlockEntity(pos.relative(dir));
            if (!(be instanceof com.chemical.blockentity.VesselBlockEntity vessel)) continue;
            var type = vessel.getVesselType();
            boolean gasContainer = type != null && (type.hasFlag("GAS_CONTAINER")
                    || vessel.getContainer().isSealed());
            if (!gasContainer) continue;
            remaining = captureGas(vessel.getContainer(), gas, remaining);
            vessel.setChanged();
        }
        if (remaining > 1e-6)
            GasEffects.leak(level, pos, gas, remaining);
    }

    /**
     * Captures as much gas as a container can take. Open vessels that already
     * hold water collect the gas by water displacement (排水法): gas goes in,
     * an equal volume of water is pushed out, freeing room for more gas.
     * Returns the un-captured grams.
     */
    public static double captureGas(IChemicalContainer container, Substance gas, double grams)
    {
        double remaining = grams;
        boolean open = !container.isSealed();
        for (int guard = 0; guard < 64; guard++)
        {
            if (remaining <= 1e-6 || container.getFreeVolume() <= 1e-6) break;
            double fits = Math.min(remaining, container.getFreeVolume() / gas.volumeOf(1.0));
            if (fits <= 1e-6) break;
            double leftover = container.insert(gas.id(), fits);
            remaining -= (fits - leftover);

            double water = container.getMass("water");
            if (!open || water <= 1e-6) break;
            double displaced = Math.min(water,
                    (fits - leftover) * gas.volumeOf(1.0) / SubstanceManager.getOrFallback("water").volumeOf(1.0));
            container.extract("water", displaced);
        }
        return remaining;
    }

    private Reaction findMatching()
    {
        IChemicalContainer container = host.getContainer();
        String passivatingAcid = com.chemical.chemistry.PassivationRegistry
                .passivatingAcid(container, container.getTemperature());
        for (Reaction r : ReactionRegistry.all())
        {
            // every required vessel flag must be present (a reaction that needs an
            // electrolysis cell will not run in a plain beaker)
            boolean vesselOk = r.vesselFlags().isEmpty()
                    || r.vesselFlags().stream().allMatch(host::supports);
            if (!vesselOk) continue;
            if (container.getTemperature() < r.minTemperature()) continue;
            if (container.getTemperature() > r.maxTemperature()) continue;
            if (r.requiresHeat() && !host.isHeated()) continue;
            if (r.requiresStir() && !host.isStirring()) continue;
            if (r.requiresSealed() && !container.isSealed()) continue;

            if (r.conditions() != null)
            {
                var cond = r.conditions();
                if (cond.minPh() > 0 || cond.maxPh() < 14)
                {
                    var ph = com.chemical.chemistry.PhCalculator.estimate(container);
                    if (ph.isEmpty() || ph.getAsDouble() < cond.minPh() || ph.getAsDouble() > cond.maxPh())
                        continue;
                }
                if (cond.minPressureKpa() > 0)
                {
                    double pressure = com.chemical.chemistry.PressureModel.pressureKpa(container);
                    if (pressure < cond.minPressureKpa() || pressure > cond.maxPressureKpa())
                        continue;
                }
            }

            // passivated metal: the concentrated acid does not react
            if (passivatingAcid != null && consumesAcid(r, passivatingAcid)) continue;

            if ("filter".equals(r.op()))
            {
                if (host.supports("NETWORK_FILTER")) continue;
                boolean hasSolid = container.getContents().keySet().stream()
                        .map(SubstanceManager::getOrFallback)
                        .anyMatch(s -> s.state() == SubstanceState.SOLID);
                boolean hasLiquid = container.getContents().keySet().stream()
                        .map(SubstanceManager::getOrFallback)
                        .anyMatch(s -> s.state() == SubstanceState.LIQUID);
                if (hasSolid && hasLiquid) return r;
                continue;
            }
            if ("extract".equals(r.op()))
            {
                if (host.supports("NETWORK_SEPARATE")) continue;
                boolean hasWater = container.getContents().containsKey("water");
                boolean hasOther = container.getContents().keySet().stream()
                        .filter(id -> !"water".equals(id))
                        .map(SubstanceManager::getOrFallback)
                        .anyMatch(s -> s.state() == SubstanceState.LIQUID);
                if (hasWater && hasOther) return r;
                continue;
            }
            if ("distill".equals(r.op()))
            {
                // stage 3: the network node path handles distillation continuously
                if (host.supports("NETWORK_DISTILL")) continue;
                // a reflux condenser returns the condensate: nothing is collected
                if (host.supports("REFLUX")) continue;
                boolean hasLiquid = container.getContents().keySet().stream()
                        .map(SubstanceManager::getOrFallback)
                        .anyMatch(s -> s.state() == SubstanceState.LIQUID);
                if (hasLiquid && host.isHeated()) return r;
                continue;
            }
            if ("recrystallize".equals(r.op()))
            {
                boolean hasWater = container.getMass("water") > 0;
                boolean supersaturated = container.getContents().keySet().stream()
                        .filter(id -> com.chemical.chemistry.SolubilityRegistry.get(id).isPresent())
                        .filter(id -> SubstanceManager.getOrFallback(id).state() == SubstanceState.SOLID)
                        .anyMatch(id -> container.getMass(id)
                                > com.chemical.chemistry.SolubilityRegistry.get(id).get()
                                .at(container.getTemperature()) * container.getMass("water") / 100.0
                                && container.getPurity(id) < 0.98);
                if (hasWater && supersaturated && container.getTemperature() <= 25) return r;
                continue;
            }
            if ("refine".equals(r.op()))
            {
                boolean electrolysis = container.getContents().containsKey("copper")
                        && container.getContents().keySet().stream()
                        .anyMatch(id -> id.contains("copper_sulfate") || id.contains("copper_nitrate"));
                if (electrolysis && container.getPurity("copper") < 0.99) return r;
                continue;
            }
            if ("dissolve".equals(r.op()))
            {
                double water = container.getMass("water");
                boolean dissolves = water > 0 && container.getTemperature() >= 60
                        && container.getContents().keySet().stream()
                        .filter(id -> com.chemical.chemistry.SolubilityRegistry.get(id).isPresent())
                        .filter(id -> SubstanceManager.getOrFallback(id).state() == SubstanceState.SOLID)
                        .anyMatch(id -> !container.isDissolved(id)
                                && container.getMass(id) <= com.chemical.chemistry.SolubilityRegistry.get(id).get()
                                .at(container.getTemperature()) * water / 100.0);
                if (dissolves) return r;
                continue;
            }
            if ("cool_crystallize".equals(r.op()))
            {
                double water = container.getMass("water");
                boolean crystallises = water > 0 && container.getTemperature() <= 30
                        && container.getContents().keySet().stream()
                        .filter(container::isDissolved)
                        .filter(id -> com.chemical.chemistry.SolubilityRegistry.get(id).isPresent())
                        .anyMatch(id -> container.getMass(id)
                                > com.chemical.chemistry.SolubilityRegistry.get(id).get()
                                .at(container.getTemperature()) * water / 100.0);
                if (crystallises) return r;
                continue;
            }

            boolean inputsOk = true;
            if (OdeReactionAdapter.supports(r))
            {
                for (Reaction.Amount input : r.inputs())
                    if (container.getMass(input.id()) <= 1e-12) inputsOk = false;
            }
            else
            {
                List<Reaction.Amount> required = r.isMultiStep()
                        ? r.steps().get(Math.min(stepIndex, r.steps().size() - 1)).inputs()
                        : r.inputs();
                for (Reaction.Amount input : required)
                    if (!hasInput(container, input)) inputsOk = false;
            }
            for (Reaction.Amount catalyst : r.catalysts())
                if (!hasInput(container, catalyst)) inputsOk = false;
            if (inputsOk) return r;
        }
        return null;
    }

    private static boolean consumesAcid(Reaction r, String acidId)
    {
        for (Reaction.Amount input : r.inputs())
            if (input.id().equals(acidId)) return true;
        return false;
    }

    /** Rate factor of the thermal window (1.0 inside optimal, edgeFactor inside safe, very slow below safe). */
    private static double windowRateFactor(Reaction reaction, IChemicalContainer container)
    {
        Reaction.ThermalWindow window = reaction.thermalWindow();
        if (window == null) return 1.0;
        double temperature = container.getTemperature();
        if (window.inOptimal(temperature)) return 1.0;
        if (window.inSafe(temperature)) return Math.max(0.05, Math.min(1.0, window.edgeFactor()));
        if (temperature < window.safeMin()) return Math.max(0.01, window.edgeFactor() * 0.25);
        return 1.0; // above safe_max: rate is fine, the over-reaction handles the outcome
    }

    /** cold / warm / optimal / hot for the status screen. */
    public static String windowState(Reaction reaction, IChemicalContainer container)
    {
        Reaction.ThermalWindow window = reaction.thermalWindow();
        if (window == null) return "";
        double temperature = container.getTemperature();
        if (window.inOptimal(temperature)) return "optimal";
        if (temperature < window.safeMin()) return "cold";
        if (temperature > window.safeMax()) return "hot";
        return "warm";
    }

    private static double conversionCurveFactor(Reaction reaction, int elapsed)
    {
        Reaction.ConversionCurve curve = reaction.conversionCurve();
        if (curve == null) return 1.0;
        if (elapsed <= curve.incompleteBelowTicks()) return 0.0;
        if (curve.fullAtTicks() <= curve.incompleteBelowTicks()) return 1.0;
        if (elapsed >= curve.fullAtTicks()) return 1.0;
        return (elapsed - curve.incompleteBelowTicks())
                / (double) (curve.fullAtTicks() - curve.incompleteBelowTicks());
    }

    private static boolean isOverReaction(Reaction reaction, IChemicalContainer container, int elapsed)
    {
        Reaction.ThermalWindow window = reaction.thermalWindow();
        if (window != null && container.getTemperature() > window.safeMax()) return true;
        Reaction.TimeBehavior timing = reaction.timeBehavior();
        return timing != null && timing.optimalTicks() > 0 && elapsed > timing.optimalTicks();
    }

    /** Highest-priority side reaction whose trigger currently matches, or null. */
    private Reaction.SideReaction triggeredSide(Reaction reaction, IChemicalContainer container)
    {
        if (reaction.sideReactions().isEmpty()) return null;
        Reaction.SideReaction best = null;
        for (Reaction.SideReaction side : reaction.sideReactions())
        {
            if (side.outputs().isEmpty()) continue;
            if (!triggerMatches(reaction, side, container)) continue;
            if (best == null || side.priority() > best.priority()) best = side;
        }
        return best;
    }

    private boolean triggerMatches(Reaction reaction, Reaction.SideReaction side, IChemicalContainer container)
    {
        return switch (side.trigger())
        {
            case "temperature_above" -> container.getTemperature() > side.threshold();
            case "temperature_below" -> container.getTemperature() < side.threshold();
            case "time_over" -> elapsed > side.threshold();
            case "excess" -> {
                var stoich = com.chemical.reaction.Stoichiometry.of(reaction);
                yield stoich.molarRatio(container, side.substance()) > side.threshold();
            }
            case "ph_above", "ph_below" -> {
                var ph = com.chemical.chemistry.PhCalculator.estimate(container);
                if (ph.isEmpty()) yield false;
                yield "ph_above".equals(side.trigger())
                        ? ph.getAsDouble() > side.threshold()
                        : ph.getAsDouble() < side.threshold();
            }
            default -> false;
        };
    }

    /** A side reaction consumes the parent inputs and produces its own outputs. */
    private boolean executeSide(Reaction reaction, Reaction.SideReaction side)
    {
        IChemicalContainer container = host.getContainer();
        double conversion = com.chemical.reaction.KineticSolver.conversionFraction(reaction);
        for (Reaction.Amount input : reaction.inputs())
            if (!hasInput(container, input)) return false;
        for (Reaction.Amount input : reaction.inputs())
            container.extract(input.id(), input.grams() * conversion);
        for (Reaction.Amount output : side.outputs())
            applyOutput(container, output, 1.0);
        return true;
    }

    /** Over-reaction: main product is lost, over products and side products form. */
    private boolean executeOver(Reaction reaction)
    {
        IChemicalContainer container = host.getContainer();
        Reaction.OverReaction over = reaction.overReaction();
        if (over == null) return false;
        double conversion = com.chemical.reaction.KineticSolver.conversionFraction(reaction);
        for (Reaction.Amount input : reaction.inputs())
            if (!hasInput(container, input)) return false;
        double heatDelta = com.chemical.chemistry.EnergyBalance.temperatureDelta(container, reaction) * conversion;
        for (Reaction.Amount input : reaction.inputs())
            container.extract(input.id(), input.grams() * conversion);
        for (Reaction.Amount output : over.outputs())
            applyOutput(container, output, 1.0);
        for (Reaction.Amount side : over.sideProducts())
            applyOutput(container, side, 1.0);
        if (heatDelta != 0)
            container.setTemperature(Math.max(0.0, Math.min(1500.0, container.getTemperature() + heatDelta)));
        return true;
    }

    /** All ODE reactions that pass the environment gates and have every reactant present. */
    private java.util.List<Reaction> eligibleOdeReactions(IChemicalContainer container)
    {
        java.util.List<Reaction> result = new java.util.ArrayList<>();
        String passivatingAcid = com.chemical.chemistry.PassivationRegistry
                .passivatingAcid(container, container.getTemperature());
        for (Reaction r : ReactionRegistry.all())
        {
            if (!OdeReactionAdapter.supports(r)) continue;
            if (!r.vesselFlags().isEmpty() && !r.vesselFlags().stream().allMatch(host::supports)) continue;
            double temperature = container.getTemperature();
            if (temperature < r.minTemperature() || temperature > r.maxTemperature()) continue;
            if (r.requiresHeat() && !host.isHeated()) continue;
            if (r.requiresStir() && !host.isStirring()) continue;
            if (r.requiresSealed() && !container.isSealed()) continue;
            if (r.conditions() != null)
            {
                var cond = r.conditions();
                if (cond.minPh() > 0 || cond.maxPh() < 14)
                {
                    var ph = com.chemical.chemistry.PhCalculator.estimate(container);
                    if (ph.isEmpty() || ph.getAsDouble() < cond.minPh() || ph.getAsDouble() > cond.maxPh())
                        continue;
                }
                if (cond.minPressureKpa() > 0)
                {
                    double pressure = com.chemical.chemistry.PressureModel.pressureKpa(container);
                    if (pressure < cond.minPressureKpa() || pressure > cond.maxPressureKpa()) continue;
                }
            }
            if (passivatingAcid != null && consumesAcid(r, passivatingAcid)) continue;
            boolean present = true;
            for (Reaction.Amount input : r.inputs())
            {
                if (container.getMass(input.id()) <= 1e-12) present = false;
                double purity = container.getPurity(input.id());
                if (input.purity() > 0 && purity + 1e-6 < input.purity()) present = false;
                if (purity > input.maxPurity() + 1e-6) present = false;
            }
            for (Reaction.Amount catalyst : r.catalysts())
                if (!hasInput(container, catalyst)) present = false;
            if (present) result.add(r);
        }
        return result;
    }

    public boolean isOdeActive()
    {
        return odeActive;
    }

    public double getLastOdeDtPerTickK()
    {
        return lastOde == null ? 0 : lastOde.dtPerTickK();
    }

    public String getLastOdePrimaryId()
    {
        return lastOde == null ? "" : lastOde.primaryId();
    }

    public java.util.Map<String, Double> getLastOdeRatesMolPerTick()
    {
        return lastOde == null ? java.util.Map.of() : lastOde.ratesMolPerTick();
    }

    /** Phase for the status screen. */
    public net.minecraft.nbt.CompoundTag save()
    {
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putInt("data_version", 1);
        tag.putString("reaction", lastReactionId == null ? "" : lastReactionId);
        tag.putInt("step", stepIndex);
        tag.putInt("progress", progress);
        tag.putInt("elapsed", elapsed);
        tag.putString("phase", phase);
        tag.putInt("cooldown", cooldown);
        tag.putString("cooldown_id", cooldownId);
        return tag;
    }

    public void load(net.minecraft.nbt.CompoundTag tag)
    {
        if (tag == null) return;
        String id = tag.getString("reaction");
        if (!id.isEmpty() && ReactionRegistry.get(id).isEmpty()) return;
        lastReactionId = id.isEmpty() ? null : id;
        stepIndex = Math.max(0, tag.getInt("step"));
        progress = Math.max(0, tag.getInt("progress"));
        elapsed = Math.max(0, tag.getInt("elapsed"));
        phase = tag.getString("phase");
        cooldown = tag.getInt("cooldown");
        cooldownId = tag.getString("cooldown_id");
        activeReaction = lastReactionId;
        matched = null;
        matchedAtTemp = Double.NaN;
    }

    /** Phase for the status screen. */
    public String getPhase()
    {
        return phase;
    }

    /** Ticks the current reaction instance has been running. */
    public int getElapsedTicks()
    {
        return elapsed;
    }

    /** Current serial step (diagnostics / self-test). */
    public int getStepIndex()
    {
        return stepIndex;
    }

    /** Raw progress ticks (diagnostics / self-test). */
    public int getProgressTicks()
    {
        return progress;
    }

    /** Conversion estimate 0..1 (progress within the current execution). */
    public float getConversion()
    {
        return getProgress();
    }

    private void reset()
    {
        activeReaction = null;
        progress = 0;
        totalDuration = 0;
    }

    /** Gas leak visuals + hazards. Called server-side. */
    public static final class GasEffects
    {
        private GasEffects()
        {
        }

        public static void leak(Level level, BlockPos pos, Substance gas, double grams)
        {
            int particles = (int) Math.min(30, 5 + grams / 10);
            for (int i = 0; i < particles; i++)
            {
                double dx = level.random.nextDouble() * 0.6 - 0.3;
                double dz = level.random.nextDouble() * 0.6 - 0.3;
                level.addParticle(net.minecraft.core.particles.ParticleTypes.CLOUD,
                        pos.getX() + 0.5 + dx, pos.getY() + 1.0, pos.getZ() + 0.5 + dz,
                        dx * 0.2, 0.02 + level.random.nextDouble() * 0.03, dz * 0.2);
            }
            if (gas.hasFlag("toxic") || gas.hasFlag("corrosive"))
            {
                double radius = 4.0;
                for (var player : level.players())
                {
                    if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < radius * radius)
                    {
                        player.hurt(level.damageSources().magic(), (float) Math.min(4.0, 1.0 + grams / 20));
                        if (gas.hasFlag("toxic") && level.random.nextInt(3) == 0)
                            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                    net.minecraft.world.effect.MobEffects.POISON, 100, 0));
                    }
                }
            }
            else if (gas.hasFlag("flammable"))
            {
                for (int i = 0; i < particles; i++)
                    level.addParticle(net.minecraft.core.particles.ParticleTypes.FLAME,
                            pos.getX() + 0.5 + level.random.nextDouble() - 0.5,
                            pos.getY() + 1.0 + level.random.nextDouble() * 0.3,
                            pos.getZ() + 0.5 + level.random.nextDouble() - 0.5,
                            0, 0.01, 0);
            }
        }
    }
}
