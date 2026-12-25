package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.ChemicalDamage;
import com.chemical.chemistry.GasHazards;
import com.chemical.chemistry.LossLedger;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.hazard.ToxicClass;
import com.chemical.chemistry.hazard.ToxicityEffects;
import com.chemical.chemistry.quality.BudgetGovernor;
import com.chemical.chemistry.quality.BudgetRegistry;
import com.chemical.reaction.sandbox.VesselSandboxRunner;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.Optional;

/**
 * Runs data-driven chemistry inside a vessel.
 *
 * <p>P2 removed the legacy one-shot settlement path (progress/elapsed
 * conversion, selectivity/side products, thermal windows, over-reactions,
 * serial steps, priority preemption and cooldowns). Chemistry is now always
 * integrated continuously by the ODE kernel, which advances every eligible
 * reaction in the vessel together. Unit operations ({@code op != none}) keep
 * their own tick path: the engine accumulates {@code duration_ticks} and runs
 * the operation once per period.</p>
 *
 * <p>The host supplies the container, environment facts (heat, stir, flags) and
 * a place where gases escape when the vessel is not sealed.</p>
 */
public class ReactionEngine
{
    /** World-facing side of the vessel. */
    public interface Host
    {
        IChemicalContainer getContainer();

        Level getLevel();

        BlockPos getBlockPos();

        /**
         * V2.1: apparatus id owning the vessel shell, used to resolve the
         * material (pressure rating, failure mode) of an accident. Hosts with
         * no apparatus keep the default material; null / blank is accepted.
         */
        default String apparatusId()
        {
            return "";
        }

        /** True when the host supports this flag (apparatus flag / attachment / machine below). */
        boolean supports(String flag);

        /** True when the host is actively heated. */
        boolean isHeated();

        /** True when the host is actively stirred. */
        boolean isStirring();

        /**
         * True when the generic sandbox fallback may run automatically for this
         * host. Off by default so legacy equipment keeps its old behaviour; a
         * vessel opts in explicitly.
         */
        default boolean sandboxEnabled()
        {
            return false;
        }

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
         * vessel (0 = none, so full recovery applies).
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
            return com.chemical.ChemConstants.STANDARD_TEMPERATURE_K;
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
    /** V10-05: product mass that was physically spilled since the last batch close. */
    private double spilledSinceBatch;
    /** Last matched reaction id (ODE limiting-reactant reference reset / diagnostics). */
    private String lastReactionId;
    /** Set once so a persistent sandbox-fallback failure is logged, not spammed every tick. */
    private boolean sandboxFailureLogged;
    /** Initial limiting-reactant moles for the ODE conversion diagnostic. */
    private double odeLimitingInitial;
    /** Compiled ODE kernel of this reactor (rebuilt only when its content set changes). */
    private final OdeReactionAdapter.KernelCache odeKernel = new OdeReactionAdapter.KernelCache();
    /** Last ODE network result (rates for the panel). */
    private OdeReactionAdapter.OdeResult lastOde;
    private boolean odeActive;
    /** Current phase for the status screen: ode / finished / operating / "". */
    private String phase = "";
    /** Ticks accumulated on the current unit operation. */
    private int opTicks;
    /** Operation id the accumulated {@link #opTicks} belong to. */
    private String opReactionId;
    /** Progress of the current unit operation (ODE conversion is reported separately). */
    private int progress;
    private int totalDuration;
    /** Cached match: re-evaluated only on content/temperature changes. */
    private Reaction matched;
    private double matchedAtTemp = Double.NaN;
    private int ticksSinceMatch;

    /**
     * Channels that took part in the last ODE step (declaration order). Used by
     * {@link #channelMetrics()} so the GUI/metrics can show one entry per
     * channel; a legacy single-channel reaction contributes no entry.
     */
    private List<ActiveChannel> lastActiveChannels = List.of();
    /** Net extent rate of each channel in the last ODE step, mol/tick, keyed by channel spec id. */
    private final java.util.Map<String, Double> lastChannelRates = new java.util.LinkedHashMap<>();
    /** Cumulative net extent of each channel since {@link #load}, mol, keyed by channel spec id. */
    private final java.util.Map<String, Double> channelCumulativeMol = new java.util.LinkedHashMap<>();
    /** Last primary channel spec id, so a channel switch resets the conversion reference. */
    private String lastPrimaryChannelKey = "";
    /**
     * P3.9: hazardous substances actually produced by the last ODE step
     * (substance id -&gt; grams). Filled from the net species rates, so the
     * trigger follows the reaction network's real products.
     */
    private final java.util.Map<String, Double> lastAccidentProducts = new java.util.LinkedHashMap<>();
    /** P3.11: consecutive ticks the imminent-accident warning has been active. */
    private int warningTicks;
    /** P3.9: ticks until the next accident effect may hit (one hit per warning window). */
    private int accidentCooldownTicks;
    /** V1.2: class effects whose delayed phase (pulmonary latency, ...) is still pending. */
    private final java.util.List<GasEffects.Delayed> pendingToxicity = new java.util.ArrayList<>();
    /** Hard cap so a long leak cannot grow the pending list without bound. */
    private static final int MAX_PENDING_TOXICITY = 256;
    /** V10.7: minimum gap between two leak hisses of this engine, game ticks. */
    public static final int LEAK_SOUND_INTERVAL_TICKS = 40;
    /** V10.7: game tick of the last leak hiss; starts one interval in the past. */
    private long lastLeakSoundTick = -LEAK_SOUND_INTERVAL_TICKS;

    /**
     * One channel that was compiled into the last ODE network.
     *
     * @param reactionId parent reaction id
     * @param channel    the channel itself
     */
    public record ActiveChannel(String reactionId, Reaction.Channel channel)
    {
    }

    /**
     * Per-channel metric snapshot. Channel rates are net extents (forward minus
     * reverse) in mol per engine tick; the cumulative values integrate those
     * per-tick rates over the run since the engine loaded (a deterministic
     * production total, not a solver-internal extent).
     * {@code cumulativeProductGrams} is the mass those extents correspond to
     * using the channel's declared output amounts (clamped at zero for a
     * net-reverse channel), {@code cumulativeProductsGrams} breaks that mass
     * down by product id, {@code catalystActivity} is the smallest remaining
     * fraction of the channel's declared catalyst charges (1 when it declares
     * none / fresh).
     */
    public record ChannelMetric(String reactionId, String channelId, String nameEn, String nameZh,
                                double rateMolPerTick, double cumulativeExtentMol,
                                double cumulativeProductGrams,
                                java.util.Map<String, Double> cumulativeProductsGrams,
                                double catalystActivity)
    {
    }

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

    /** Advance one tick. Returns the reaction/operation that finished, if any. */
    public Optional<Reaction> tick()
    {
        // transient per-tick channel diagnostics; cumulative extents survive
        lastChannelRates.clear();
        lastActiveChannels = List.of();
        // P3.9: only products of this tick count; the accessor keeps the last
        // populated step for diagnostics until the next tick overwrites it.
        lastAccidentProducts.clear();
        // V1.2: deliver delayed class symptoms (pulmonary oedema latency, ...).
        processPendingToxicity();

        IChemicalContainer container = host.getContainer();
        if (container.isEmpty())
        {
            reset();
            matched = null;
            lastReactionId = null;
            phase = "";
            odeActive = false;
            lastOde = null;
            odeLimitingInitial = 0;
            opTicks = 0;
            opReactionId = null;
            warningTicks = 0;
            accidentCooldownTicks = 0;
            return Optional.empty();
        }

        applySafety(container);

        Reaction reaction = refreshMatch(container);
        if (reaction == null)
        {
            // P3b-3: the internal official-content filter gates both the runner
            // entry points and this per-tick fallback check, so a filtered
            // official sandbox can never be reached from the engine.
            if (!host.sandboxEnabled() || !VesselSandboxRunner.isAvailable())
            {
                reset();
                lastReactionId = null;
                phase = "";
                odeActive = false;
                lastOde = null;
                odeLimitingInitial = 0;
                opTicks = 0;
                opReactionId = null;
                warningTicks = 0;
                accidentCooldownTicks = 0;
                return Optional.empty();
            }
            // Opt-in per vessel: the generic sandbox gets one step only when the
            // host enabled it. Fixed reaction and operation paths keep priority.
            VesselSandboxRunner.Result sandbox = null;
            try
            {
                sandbox = VesselSandboxRunner.stepOnce(container);
                sandboxFailureLogged = false;
            }
            catch (RuntimeException e)
            {
                if (!sandboxFailureLogged)
                {
                    sandboxFailureLogged = true;
                    com.chemical.ChemicalMod.LOGGER.warn("sandbox fallback failed at {}",
                            host.getBlockPos(), e);
                }
            }
            reset();
            lastReactionId = null;
            phase = "";
            odeActive = false;
            lastOde = null;
            odeLimitingInitial = 0;
            opTicks = 0;
            opReactionId = null;
            warningTicks = 0;
            accidentCooldownTicks = 0;
            if (sandbox != null && (sandbox.extentTotal() > 0.0
                    || !sandbox.producedGrams().isEmpty()
                    || !sandbox.consumedGrams().isEmpty()))
            {
                lastReactionId = "sandbox";
                activeReaction = "sandbox";
            }
            return Optional.empty();
        }

        if (reaction.isOperation()) return tickOperation(reaction);
        return tickOde(container, reaction);
    }

    /**
     * Continuous chemistry: integrate every eligible ODE reaction of the vessel
     * in one network. The matched reaction only decides whether anything runs
     * and which conversion drives the progress bar.
     */
    private Optional<Reaction> tickOde(IChemicalContainer container, Reaction reaction)
    {
        if (!OdeReactionAdapter.supports(reaction))
        {
            // A programmatically built reaction without ODE kinetics is inert:
            // the legacy one-shot settlement no longer exists, so there is no
            // fallback path that could execute it.
            reset();
            return Optional.empty();
        }
        List<Reaction> odeReactions = eligibleOdeReactions(container);
        if (odeReactions.isEmpty())
        {
            // matched by presence but rejected by an assay/catalyst gate (for
            // example dilute nitric acid cannot start a nitration): nothing runs
            reset();
            phase = "";
            opTicks = 0;
            opReactionId = null;
            warningTicks = 0;
            accidentCooldownTicks = 0;
            return Optional.empty();
        }
        Reaction primary = odeReactions.contains(reaction) ? reaction : odeReactions.get(0);
        activeReaction = primary.id();
        if (!primary.id().equals(lastReactionId))
        {
            lastReactionId = primary.id();
            odeLimitingInitial = 0;
        }
        // The progress bar follows the primary reaction's first eligible channel.
        // A channel switch (temperature/solvent/pH moved the window) restarts the
        // limiting-reactant reference instead of comparing against another channel.
        Reaction.Channel primaryChannel = OdeReactionAdapter.primaryChannel(primary, container).orElse(null);
        String primaryKey = primaryChannel == null
                ? primary.id()
                : primary.id() + OdeReactionAdapter.CHANNEL_SEPARATOR + primaryChannel.id();
        if (!primaryKey.equals(lastPrimaryChannelKey))
        {
            lastPrimaryChannelKey = primaryKey;
            odeLimitingInitial = 0;
        }
        odeActive = true;
        // P3.11: sizzle/smoke warning while the next step is about to emit a
        // hazardous product or a sealed vessel is close to its pressure limit.
        updateWarning(container, odeReactions);
        double[] reference = {odeLimitingInitial};
        long reactionStartNanos = System.nanoTime();
        try
        {
            lastOde = OdeReactionAdapter.step(container, odeReactions, primary,
                    host.heaterPowerWatts(), host.coolantTemperatureK(), host.coolantFlowLPerS(),
                    host.dosingSource(), host.doseMlPerTick(), reference, odeKernel);
        }
        finally
        {
            // Measurement only (design-platform-quality §4 C): the solve itself is
            // unchanged, the sample just feeds /chemical budgets.
            BudgetGovernor.recordNanos(BudgetRegistry.REACTION, System.nanoTime() - reactionStartNanos);
        }
        odeLimitingInitial = reference[0];
        if (lastOde == null)
        {
            odeActive = false;
            reset();
            warningTicks = 0;
            return Optional.empty();
        }
        accumulateChannelMetrics();
        // P3.9: the accident fires on the network's real products, after the
        // P3.11 warning window so the hiss precedes the effect.
        collectAccidentProducts(odeReactions);
        applyAccidentEffects(container);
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

    /**
     * P3.11: one-second sizzle warning. It checks the sealed pressure against
     * the configured limit and the products the eligible network is about to
     * emit; a hazardous product keeps the warning alive for
     * {@link GasHazards#WARNING_TICKS} ticks before the accident effect fires.
     */
    private void updateWarning(IChemicalContainer container, List<Reaction> odeReactions)
    {
        double pressure = container.isSealed()
                ? com.chemical.chemistry.PressureModel.pressureKpa(container) : 0.0;
        // A sealed vessel is warned about pressure; an open vessel is warned
        // about the hazardous products that are about to escape it.
        java.util.Map<String, Double> imminent = container.isSealed()
                ? java.util.Map.of() : imminentProducts(odeReactions);
        if (!GasHazards.warningRequired(pressure,
                com.chemical.chemistry.SafetyRegistry.pressureLimitKpa(), imminent))
        {
            warningTicks = 0;
            return;
        }
        warningTicks++;
        GasHazards.ImminentToxic imminentToxic = GasHazards.imminentToxic(imminent).orElse(null);
        ToxicClass warningClass = imminentToxic == null ? ToxicClass.UNKNOWN : imminentToxic.toxicClass();
        String warningSubstance = imminentToxic == null ? "" : imminentToxic.substanceId();
        if (host.getLevel() != null)
            GasEffects.warn(host.getLevel(), host.getBlockPos(),
                    warningTicks == 1 || warningTicks % GasHazards.WARNING_TICKS == 0,
                    warningTicks == 1, warningClass, warningSubstance);
    }

    /** Declared products of the reactions eligible this tick, grams. */
    private static java.util.Map<String, Double> imminentProducts(List<Reaction> reactions)
    {
        java.util.Map<String, Double> grams = new java.util.LinkedHashMap<>();
        for (Reaction reaction : reactions)
        {
            addOutputs(grams, reaction.outputs());
            for (Reaction.Channel channel : reaction.channels())
                addOutputs(grams, channel.outputs());
        }
        return grams;
    }

    private static void addOutputs(java.util.Map<String, Double> grams, List<Reaction.Amount> outputs)
    {
        for (Reaction.Amount output : outputs)
            if (output.grams() > 0) grams.merge(output.id(), output.grams(), Double::sum);
    }

    /**
     * P3.9: hazardous substances net-produced by the last ODE step, grams.
     * The ODE result rates are reaction extents (mol per step) keyed by the
     * compiled spec id; the declared outputs turn each extent into grams.
     */
    private void collectAccidentProducts(List<Reaction> odeReactions)
    {
        lastAccidentProducts.clear();
        if (lastOde == null) return;
        java.util.Map<String, Double> extents = lastOde.ratesMolPerTick();
        for (Reaction reaction : odeReactions)
        {
            if (!reaction.hasChannels())
            {
                double extent = extents.getOrDefault(reaction.id(), 0.0)
                        - extents.getOrDefault(reaction.id() + "_reverse", 0.0);
                addProduced(extent, reaction.outputs());
                continue;
            }
            for (Reaction.Channel channel : reaction.channels())
            {
                String specId = reaction.id() + OdeReactionAdapter.CHANNEL_SEPARATOR + channel.id();
                double extent = extents.getOrDefault(specId, 0.0)
                        - extents.getOrDefault(specId + OdeReactionAdapter.CHANNEL_REVERSE_SUFFIX, 0.0);
                addProduced(extent, channel.outputs());
            }
        }
    }

    private void addProduced(double extentMol, List<Reaction.Amount> outputs)
    {
        if (!(extentMol > 0.0)) return;
        for (Reaction.Amount output : outputs)
        {
            if (!GasHazards.carriesAccidentHazard(output.id())) continue;
            double grams = extentMol * output.grams();
            if (grams >= GasHazards.MIN_ACCIDENT_GRAMS)
                lastAccidentProducts.merge(output.id(), grams, Double::sum);
        }
    }

    /**
     * P3.9: applies the produced hazards to players near the vessel. Only the
     * product ids matter, so the trigger is data-driven. The effect hits at
     * most once per warning window, and only after the P3.11 warning has run.
     */
    private void applyAccidentEffects(IChemicalContainer container)
    {
        if (accidentCooldownTicks > 0)
        {
            accidentCooldownTicks--;
            return;
        }
        if (lastAccidentProducts.isEmpty() || container.isSealed()) return;
        if (warningTicks < GasHazards.WARNING_TICKS) return;
        scheduleToxicity(GasEffects.accident(host.getLevel(), host.getBlockPos(),
                lastAccidentProducts));
        accidentCooldownTicks = GasHazards.WARNING_TICKS;
    }

    /** V1.2: queue delayed class symptoms; drops the oldest half if the list caps out. */
    private void scheduleToxicity(java.util.List<GasEffects.Delayed> delayed)
    {
        if (delayed == null || delayed.isEmpty()) return;
        if (pendingToxicity.size() + delayed.size() > MAX_PENDING_TOXICITY)
            pendingToxicity.subList(0, pendingToxicity.size() / 2).clear();
        pendingToxicity.addAll(delayed);
    }

    /**
     * V1.2: applies every pending delayed phase that is due. Re-checks that the
     * player is still alive and in the same level, so a despawning vessel or a
     * respawned player cannot receive a stale effect.
     */
    private void processPendingToxicity()
    {
        if (pendingToxicity.isEmpty()) return;
        Level level = host.getLevel();
        if (level == null)
        {
            pendingToxicity.clear();
            return;
        }
        long now = level.getGameTime();
        var iterator = pendingToxicity.iterator();
        while (iterator.hasNext())
        {
            GasEffects.Delayed delayed = iterator.next();
            if (now < delayed.dueGameTick()) continue;
            iterator.remove();
            GasEffects.applyDelayed(level, delayed);
        }
    }

    /** P3.9: hazardous products of the last ODE step, grams (diagnostics/tests). */
    public java.util.Map<String, Double> getLastAccidentProducts()
    {
        return java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(lastAccidentProducts));
    }

    /**
     * Unit operations (filter/extract/distill/...) accumulate their own ticks
     * and run the registered operation exactly once per period, then restart.
     * They never consume or produce stoichiometric products themselves.
     */
    private Optional<Reaction> tickOperation(Reaction reaction)
    {
        odeActive = false;
        lastOde = null;
        activeReaction = reaction.id();
        lastReactionId = reaction.id();
        if (!reaction.id().equals(opReactionId))
        {
            opReactionId = reaction.id();
            opTicks = 0;
        }
        int duration = Math.max(1, reaction.durationTicks());
        totalDuration = duration;
        opTicks++;
        progress = Math.min(opTicks, duration);
        phase = "operating";
        if (opTicks < duration) return Optional.empty();

        opTicks = 0;
        progress = 0;
        ReactionOperation operation = OperationRegistry.get(reaction.op());
        boolean ok = operation != null && operation.run(this, reaction);
        phase = ok ? "operating" : "idle";
        return ok ? Optional.of(reaction) : Optional.empty();
    }

    /**
     * Over-pressure venting and superheating ("bumping") feedback, on the
     * server only. The pure logic lives in {@link com.chemical.chemistry.Safety}
     * so it stays unit-testable; here we only add the world effects.
     */
    private void applySafety(IChemicalContainer container)
    {
        Level level = host.getLevel();
        BlockPos pos = host.getBlockPos();
        String apparatusId = host.apparatusId();

        // Ignition chain first: flammable gas next to an open flame detonates
        // even in an open vessel, which is the point of a leak hazard. The
        // over-pressure blast below is the alternative path, never a second
        // blast in the same tick.
        boolean exploded = false;
        if (level instanceof net.minecraft.server.level.ServerLevel serverLevel)
        {
            com.chemical.chemistry.Safety.GasEquivalent flammable =
                    com.chemical.chemistry.Safety.flammableGasEquivalent(container);
            double flammableKg = flammable.kg();
            if (flammableKg >= com.chemical.chemistry.Safety.MIN_IGNITION_TNT_KG
                    && com.chemical.chemistry.ExplosionSafety.hasIgnitionSource(serverLevel, pos))
                exploded = detonate(serverLevel, pos, container, flammableKg, "ignition",
                        apparatusId, flammable.source());

            // A sealed vessel far above its pressure limit also detonates on
            // the server; the blast consumes the contents, so the ordinary
            // vent is skipped instead of releasing the same gas twice. Without
            // combustion data the equivalent is 0 and the vent stays in charge.
            if (!exploded)
            {
                com.chemical.chemistry.Safety.GasEquivalent overpressure =
                        com.chemical.chemistry.Safety.overpressureExplosionEquivalent(container);
                double equivalentKg = overpressure.kg();
                // V2.1: the shell material has to fail before the gas equivalent
                // becomes a blast. Glass (100 kPa) and ceramic (150) shatter,
                // while a steel (1000) or teflon (500) hull holds under the same
                // overpressure and only the ordinary vent below stays active.
                boolean shellFails = equivalentKg > 0.0
                        && com.chemical.chemistry.MaterialRegistry.failsUnderPressure(
                                apparatusId, com.chemical.chemistry.PressureModel.pressureKpa(container));
                if (shellFails)
                    exploded = detonate(serverLevel, pos, container, equivalentKg, "overpressure",
                            apparatusId, overpressure.source());
            }
            if (exploded) container.clear();
        }

        double vented = exploded ? 0.0 : com.chemical.chemistry.Safety.vent(container);
        boolean bumping = com.chemical.chemistry.Safety.isBumping(container, host.isStirring());
        if (level == null || level.isClientSide) return;

        if (vented > 1e-6)
            com.chemical.chemistry.Effects.particle(level, ParticleTypes.CLOUD,
                    pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 0, 0.06, 0);
        if (bumping)
            com.chemical.chemistry.Effects.particle(level, ParticleTypes.BUBBLE,
                    pos.getX() + 0.3 + level.random.nextDouble() * 0.4,
                    pos.getY() + 0.6,
                    pos.getZ() + 0.3 + level.random.nextDouble() * 0.4, 0, 0.06, 0);
    }

    /**
     * P2.8: one accident detonation with its incident report. The vessel state
     * has to be frozen <em>before</em> {@code ExplosionSafety.explode} removes
     * the block entity, and the report is only spawned when a blast really
     * happened, so a disabled or failed explosion leaves no stray document.
     */
    private boolean detonate(net.minecraft.server.level.ServerLevel level, BlockPos pos,
                             IChemicalContainer container, double equivalentKg, String cause,
                             String apparatusId, String combustionSource)
    {
        net.minecraft.world.item.ItemStack report =
                com.chemical.chemistry.ExplosionSafety.createIncidentReport(
                        level, pos, container, cause, combustionSource);
        if (!com.chemical.chemistry.ExplosionSafety.explode(level, pos, equivalentKg, apparatusId))
            return false;
        com.chemical.chemistry.ExplosionSafety.dropIncidentReport(level, pos, report);
        return true;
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
                        1.0, 1.0, "container"), 1.0);
            changed = true;
        }
        return changed;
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
        if (water <= 0) return false;
        boolean changed = false;
        for (String id : new java.util.ArrayList<>(container.getContents().keySet()))
        {
            var s = SubstanceManager.getOrFallback(id);
            if (s.state() != SubstanceState.SOLID) continue;
            var solubility = com.chemical.chemistry.SolubilityRegistry.get(id);
            if (solubility.isEmpty()) continue;
            if (container.isDissolved(id)) continue;
            // a powder is much faster to dissolve: ground solids only need a warm
            // room, coarse grains need hot solvent
            double threshold = container.isGround(id) ? 20.0 : 60.0;
            if (container.getTemperature() < threshold) continue;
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
            double gotWater = container.extract("water", waterTake);
            // an imperfect condenser sends the uncondensed part back to the boiler
            // instead of deleting it, and both components condense by the same factor
            double condensed = got * efficiency;
            double condensedWater = gotWater * efficiency;
            if (got - condensed > 1e-9) container.insert(candidate, got - condensed);
            if (gotWater - condensedWater > 1e-9) container.insert("water", gotWater - condensedWater);
            double inCandidate = condensed - neighbor.insert(candidate, condensed);
            double inWater = condensedWater - neighbor.insert("water", condensedWater);
            if (inCandidate + inWater > 1e-9)
                neighbor.setPurity(candidate, inCandidate / (inCandidate + inWater));
            return inCandidate > 0;
        }

        double got = container.extract(candidate, take);
        if (got <= 0) return false;
        double condensed = got * efficiency;
        if (got - condensed > 1e-9) container.insert(candidate, got - condensed);
        double leftover = neighbor.insert(candidate, condensed);
        if (leftover > 1e-6) reportOverflow(candidate, leftover);
        neighbor.setPurity(candidate, sourcePurity);

        if (closeBoiling)
        {
            // no column: the second liquid co-distils (impure fraction)
            double co = container.extract(second, Math.min(container.getMass(second), take * 0.4));
            if (co > 0)
            {
                double coCondensed = co * efficiency;
                if (co - coCondensed > 1e-9) container.insert(second, co - coCondensed);
                neighbor.insert(second, coCondensed);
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

    /** V10-05: take the spilled mass accumulated for the current batch. */
    public double drainSpilledMass()
    {
        double spilled = spilledSinceBatch;
        spilledSinceBatch = 0.0;
        return spilled;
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
            com.chemical.chemistry.Effects.particle(level, ParticleTypes.CLOUD,
                    pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 0, 0.06, 0);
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
        double leftover = target.insert(output.id(), grams);
        double added = grams - leftover;
        double returned = 0.0;
        if (leftover > 1e-6)
        {
            // a full vessel must not delete the product: put what does not fit
            // back into the reactor and only report the true loss
            double back = container.insert(output.id(), leftover);
            returned = back;
            reportOverflow(output.id(), leftover - back);
            if (leftover - back > 0.0) spilledSinceBatch += leftover - back;
        }
        // V10.5: book the reaction output, the receiver, the material returned
        // to the reactor and the visible spill. A gap is reported, never
        // dropped; the ledger cannot change the chemistry, only its accounting.
        LossLedger ledger = new LossLedger()
                .addInput("reaction:" + output.id(), grams)
                .addOutput("receiver:" + output.id(), added)
                .addInventory("reactor_return:" + output.id(), returned)
                .addVisibleSink("overflow:" + output.id(), leftover - returned);
        if (!ledger.balanced(LossLedger.DEFAULT_TOLERANCE))
            com.chemical.ChemicalMod.LOGGER.warn("Mass ledger not balanced: {}",
                    ledger.describe());
        // products are not automatically pure
        if (output.purity() < 0.999 && added > 1e-9)
        {
            double existing = Math.max(0.0, target.getMass(output.id()) - added);
            double purity = (target.getPurity(output.id()) * existing + output.purity() * added)
                    / Math.max(1e-9, existing + added);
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

        // V10.7: an unsealed vessel can leak every tick and one tick can leak
        // several species; the hiss is throttled per engine to one per 40 ticks
        long now = level.getGameTime();
        if (now - lastLeakSoundTick >= LEAK_SOUND_INTERVAL_TICKS)
        {
            lastLeakSoundTick = now;
            level.playSound(null, pos, com.chemical.ChemicalRegistries.LEAK_HISS.get(),
                    net.minecraft.sounds.SoundSource.BLOCKS, 0.45f, 1.0f);
        }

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
        {
            long hazardStartNanos = System.nanoTime();
            java.util.List<GasEffects.Delayed> leakDelayed = java.util.List.of();
            try
            {
                leakDelayed = GasEffects.leak(level, pos, gas, remaining);
            }
            finally
            {
                // Measurement only (design-platform-quality §4 C): the leak still
                // runs in full, the sample just feeds /chemical budgets.
                BudgetGovernor.recordNanos(BudgetRegistry.HAZARD, System.nanoTime() - hazardStartNanos);
            }
            scheduleToxicity(leakDelayed);
        }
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
            if (remaining <= 1e-6) break;
            // an open, water-filled collection bottle has no head space, but the
            // water can be displaced; the old free-volume check captured nothing
            double waterVolume = open ? container.getVolume("water") : 0.0;
            double headroom = container.getFreeVolume() + waterVolume;
            if (headroom <= 1e-6) break;
            double fits = Math.min(remaining, headroom / gas.volumeOf(1.0));
            if (fits <= 1e-6) break;
            double leftover = container.insert(gas.id(), fits);
            double added = fits - leftover;
            if (added <= 1e-9) break;
            remaining -= added;
            if (!open) break;
            double displaced = Math.min(container.getMass("water"),
                    added * gas.volumeOf(1.0)
                            / Math.max(1e-12, SubstanceManager.getOrFallback("water").volumeOf(1.0)));
            container.extract("water", displaced);
        }
        return remaining;
    }

    private Reaction findMatching()
    {
        IChemicalContainer container = host.getContainer();
        var passivation = com.chemical.chemistry.PassivationRegistry
                .activeRule(container, container.getTemperature());
        for (Reaction r : ReactionRegistry.candidatesFor(container.getContents().keySet()))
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
                if (cond.minPressureKpa() > 0 || cond.maxPressureKpa() < Double.MAX_VALUE)
                {
                    double pressure = com.chemical.chemistry.PressureModel.pressureKpa(container);
                    if (pressure < cond.minPressureKpa() || pressure > cond.maxPressureKpa())
                        continue;
                }
            }

            // passivated metal: the concentrated acid does not attack that metal.
            // Only a reaction that actually consumes the metal *and* the acid is
            // blocked; an unrelated acid consumption still works.
            if (passivation != null && consumesAcid(r, passivation.acid())
                    && consumes(r, passivation.metal())) continue;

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
                // the network node path handles distillation continuously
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
                boolean dissolves = water > 0 && container.getContents().keySet().stream()
                        .filter(id -> com.chemical.chemistry.SolubilityRegistry.get(id).isPresent())
                        .filter(id -> SubstanceManager.getOrFallback(id).state() == SubstanceState.SOLID)
                        .anyMatch(id ->
                        {
                            if (container.isDissolved(id)) return false;
                            // ground powder dissolves in a warm room, coarse grains
                            // still need hot solvent
                            double threshold = container.isGround(id) ? 20.0 : 60.0;
                            if (container.getTemperature() < threshold) return false;
                            return container.getMass(id)
                                    <= com.chemical.chemistry.SolubilityRegistry.get(id).get()
                                    .at(container.getTemperature()) * water / 100.0;
                        });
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

            // Continuous ODE chemistry: a reaction can start when either its
            // forward reactants or (when reversible) its product side is present.
            // A fresh charge must also honour the declared assay gates; once the
            // reaction is running the "assay follows composition" model would
            // otherwise stop it as soon as it produces a solvent.
            //
            // P3.6-2: a channel reaction is matched only when at least one of its
            // channels passes the channel conditions (solvent/pH/functional
            // groups/temperature/catalyst state/phase) and has its reactants.
            if (!r.channels().isEmpty())
            {
                if (OdeReactionAdapter.eligibleChannels(r, container).isEmpty()) continue;
                return r;
            }
            if (!inputsPresent(r, container)) continue;
            if (!assayGatesSatisfied(r, container)) continue;
            boolean catalystsOk = true;
            for (Reaction.Catalyst catalyst : r.catalystSpecs())
                if (!catalystPresent(container, catalyst)) catalystsOk = false;
            if (catalystsOk) return r;
        }
        return null;
    }

    private static boolean consumesAcid(Reaction r, String acidId)
    {
        return consumes(r, acidId);
    }

    /** True when the reaction uses {@code id} as an input. */
    private static boolean consumes(Reaction r, String id)
    {
        for (Reaction.Amount input : r.inputs())
            if (input.id().equals(id)) return true;
        return false;
    }

    /**
     * Reactants present: every forward input or, for a reversible reaction, the
     * whole product side (the reverse elementary step then has its reactants).
     */
    private static boolean inputsPresent(Reaction r, IChemicalContainer container)
    {
        return r.forwardInputsPresent(container.getContents())
                || r.productSidePresent(container.getContents());
    }

    /**
     * Assay gates of a fresh charge. The engine only applies them when none of
     * the declared products are present yet: once the reaction runs, "assay
     * follows composition" turns the purity of a liquid into its mass fraction,
     * which would otherwise stop the reaction as soon as it produces water.
     */
    private static boolean assayGatesSatisfied(Reaction r, IChemicalContainer container)
    {
        for (Reaction.Amount output : r.outputs())
            if (container.getMass(output.id()) > 1e-12) return true;
        for (Reaction.Amount input : r.inputs())
        {
            double purity = container.getPurity(input.id());
            if (input.purity() > 0 && purity + 1e-6 < input.purity()) return false;
            if (purity > input.maxPurity() + 1e-6) return false;
        }
        for (Reaction.Catalyst catalyst : r.catalystSpecs())
        {
            double purity = container.getPurity(catalyst.id());
            if (catalyst.purity() > 0 && purity + 1e-6 < catalyst.purity()) return false;
            Reaction.Amount amount = null;
            for (Reaction.Amount entry : r.catalysts())
                if (entry.id().equals(catalyst.id())) amount = entry;
            if (amount != null && purity > amount.maxPurity() + 1e-6) return false;
        }
        return true;
    }

    /** All ODE reactions that pass the environment gates and have their reactants present. */
    private java.util.List<Reaction> eligibleOdeReactions(IChemicalContainer container)
    {
        java.util.List<Reaction> result = new java.util.ArrayList<>();
        java.util.List<ActiveChannel> activeChannels = new java.util.ArrayList<>();
        var passivation = com.chemical.chemistry.PassivationRegistry
                .activeRule(container, container.getTemperature());
        for (Reaction r : ReactionRegistry.candidatesFor(container.getContents().keySet()))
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
                if (cond.minPressureKpa() > 0 || cond.maxPressureKpa() < Double.MAX_VALUE)
                {
                    double pressure = com.chemical.chemistry.PressureModel.pressureKpa(container);
                    if (pressure < cond.minPressureKpa() || pressure > cond.maxPressureKpa()) continue;
                }
            }
            if (passivation != null && consumesAcid(r, passivation.acid())
                    && consumes(r, passivation.metal())) continue;
            if (!r.channels().isEmpty())
            {
                // P3.6-2 channel screening: only reactions with at least one
                // currently eligible channel enter the network, and every eligible
                // channel is compiled as its own competing kinetic step.
                var eligible = OdeReactionAdapter.eligibleChannels(r, container);
                if (eligible.isEmpty()) continue;
                for (Reaction.Channel channel : eligible)
                    activeChannels.add(new ActiveChannel(r.id(), channel));
                result.add(r);
                continue;
            }
            if (!inputsPresent(r, container)) continue;
            if (!assayGatesSatisfied(r, container)) continue;
            boolean catalystsOk = true;
            for (Reaction.Catalyst catalyst : r.catalystSpecs())
                if (!catalystPresent(container, catalyst)) catalystsOk = false;
            if (catalystsOk) result.add(r);
        }
        lastActiveChannels = java.util.List.copyOf(activeChannels);
        return result;
    }

    /**
     * Updates the per-channel rate/cumulative metrics from the last ODE step.
     * Channel specs use {@code reactionId#channelId}; the reverse step of a
     * reversible channel is netted into the same channel entry, so
     * {@code rateMolPerTick} is the channel's net extent rate.
     */
    private void accumulateChannelMetrics()
    {
        lastChannelRates.clear();
        if (lastOde == null) return;
        String reverseSuffix = OdeReactionAdapter.CHANNEL_REVERSE_SUFFIX;
        for (var entry : lastOde.ratesMolPerTick().entrySet())
        {
            String id = entry.getKey();
            if (id.indexOf(OdeReactionAdapter.CHANNEL_SEPARATOR) < 0) continue;
            boolean reverse = id.endsWith(reverseSuffix);
            String base = reverse ? id.substring(0, id.length() - reverseSuffix.length()) : id;
            double signed = reverse ? -entry.getValue() : entry.getValue();
            lastChannelRates.merge(base, signed, Double::sum);
            channelCumulativeMol.merge(base, signed, Double::sum);
        }
    }

    /**
     * Per-channel rate/cumulative metrics for the last ODE tick, one entry per
     * channel that was compiled into the network (legacy single-channel
     * reactions contribute no entry and keep using
     * {@link #getLastOdeRatesMolPerTick()}). This is the API the GUI/metrics can
     * poll; the generic {@code PlantIndicators} four-indicator computation is
     * unaffected (it works on streams, not on channels).
     */
    public java.util.List<ChannelMetric> channelMetrics()
    {
        IChemicalContainer container = host.getContainer();
        java.util.List<ChannelMetric> metrics = new java.util.ArrayList<>(lastActiveChannels.size());
        for (ActiveChannel active : lastActiveChannels)
        {
            String specId = active.reactionId() + OdeReactionAdapter.CHANNEL_SEPARATOR
                    + active.channel().id();
            double rate = lastChannelRates.getOrDefault(specId, 0.0);
            double cumulative = channelCumulativeMol.getOrDefault(specId, 0.0);
            // net extents beyond zero are the mass actually produced by the channel
            double productGrams = cumulative > 0 ? cumulative * active.channel().totalOutputGrams() : 0.0;
            java.util.Map<String, Double> byProduct = new java.util.LinkedHashMap<>();
            if (cumulative > 0)
                for (Reaction.Amount output : active.channel().outputs())
                    byProduct.merge(output.id(), cumulative * output.grams(), Double::sum);
            metrics.add(new ChannelMetric(active.reactionId(), active.channel().id(),
                    active.channel().nameEn(), active.channel().nameZh(),
                    rate, cumulative, productGrams, java.util.Collections.unmodifiableMap(byProduct),
                    catalystActivity(container, active.channel())));
        }
        return java.util.List.copyOf(metrics);
    }

    /** Smallest remaining fraction of the channel's declared catalyst charges (1 = fresh/none). */
    private static double catalystActivity(IChemicalContainer container, Reaction.Channel channel)
    {
        if (container == null) return 1.0;
        double activity = 1.0;
        for (Reaction.Catalyst catalyst : channel.catalysts())
            if (catalyst.grams() > 0)
                activity = Math.min(activity,
                        Math.max(0.0, container.getMass(catalyst.id()) / catalyst.grams()));
        return activity;
    }

    /** Net channel extent rates of the last ODE step, mol/tick, keyed by {@code reactionId#channelId}. */
    public java.util.Map<String, Double> getChannelRatesMolPerTick()
    {
        return java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(lastChannelRates));
    }

    /** Cumulative net channel extents since load, mol, keyed by {@code reactionId#channelId}. */
    public java.util.Map<String, Double> getChannelCumulativeMol()
    {
        return java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(channelCumulativeMol));
    }

    /**
     * Presence gate of a catalyst after deactivation: the charge may have
     * decayed, so only a fraction (1 % of the declared mass) is required. The
     * rate already scales with the catalyst activity, so the reaction simply
     * slows down as the catalyst is consumed instead of stopping abruptly when
     * it drops below the stoichiometric mass.
     */
    static boolean catalystPresent(IChemicalContainer container, Reaction.Catalyst catalyst)
    {
        double threshold = Math.max(1e-9, catalyst.grams() * 0.01);
        return container.getMass(catalyst.id()) > threshold;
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

    /**
     * Persists the engine. The ODE kernel is stateless across ticks: every step
     * re-reads the container, so there is no state machine left to save. Old
     * saves that still carry the legacy engine tag are reset on load.
     */
    public net.minecraft.nbt.CompoundTag save()
    {
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putInt("data_version", 2);
        return tag;
    }

    /**
     * P2 save compatibility: a tag written by the legacy engine (reaction id,
     * step, progress, elapsed, cooldown) is deliberately ignored and the engine
     * resets; the continuous kernel re-derives everything from the container.
     */
    public void load(net.minecraft.nbt.CompoundTag tag)
    {
        reset();
        lastReactionId = null;
        phase = "";
        opTicks = 0;
        opReactionId = null;
        matched = null;
        matchedAtTemp = Double.NaN;
        ticksSinceMatch = 0;
        odeLimitingInitial = 0;
        odeActive = false;
        lastOde = null;
        lastActiveChannels = List.of();
        lastChannelRates.clear();
        channelCumulativeMol.clear();
        lastPrimaryChannelKey = "";
    }

    /** Phase for the status screen. */
    public String getPhase()
    {
        return phase;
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

        /**
         * P3.8 + V1.2: gas leak visuals + toxic-class inhalation. The class
         * table in {@link ToxicityEffects} decides what the exposure does; the
         * cloud radius still comes from the toxic effect curve (scaled by the
         * hazard budget factor while degraded), and activated
         * carbon / charcoal in the offhand or inventory removes one class level
         * and halves every duration. Delayed phases are returned to the engine,
         * which schedules them on its own tick.
         *
         * @return delayed class phases that must be scheduled, empty when none
         */
        public static java.util.List<Delayed> leak(Level level, BlockPos pos, Substance gas, double grams)
        {
            if (level == null || level.isClientSide) return java.util.List.of();
            // design-platform-quality §4 C: while the hazard budget is degraded the
            // leak still runs, but its radius and toxic class level shrink by the
            // configured factor so the effect costs less (never a full skip).
            double hazardScale = BudgetGovernor.isDegraded(BudgetRegistry.HAZARD)
                    ? BudgetGovernor.factor(BudgetRegistry.HAZARD)
                    : 1.0;
            int particles = (int) Math.min(30, 5 + grams / 10);
            for (int i = 0; i < particles; i++)
            {
                double dx = level.random.nextDouble() * 0.6 - 0.3;
                double dz = level.random.nextDouble() * 0.6 - 0.3;
                com.chemical.chemistry.Effects.particle(level,
                        net.minecraft.core.particles.ParticleTypes.CLOUD,
                        pos.getX() + 0.5 + dx, pos.getY() + 1.0, pos.getZ() + 0.5 + dz,
                        dx * 0.2, 0.02 + level.random.nextDouble() * 0.03, dz * 0.2);
            }
            ToxicClass toxicClass = com.chemical.chemistry.HazardRegistry.toxicClass(gas.id());
            int toxicLevel = com.chemical.chemistry.HazardRegistry.level(
                    gas.id(), com.chemical.chemistry.HazardRegistry.Dimension.TOXIC);
            int classLevel = ToxicityEffects.effectiveLevel(toxicClass, toxicLevel);
            if (hazardScale < 1.0 && classLevel > 0)
                // a scaled-down class still exists: 0.5 level rounds to at least 1
                classLevel = Math.max(1, (int) Math.round(classLevel * hazardScale));
            int corrosiveLevel = com.chemical.chemistry.HazardRegistry.level(
                    gas.id(), com.chemical.chemistry.HazardRegistry.Dimension.CORROSIVE);
            boolean toxic = classLevel > 0
                    && com.chemical.chemistry.SafetyRegistry.enableToxicGas();
            boolean corrosive = corrosiveLevel > 0
                    && com.chemical.chemistry.SafetyRegistry.enableCorrosion();
            java.util.List<Delayed> delayed = new java.util.ArrayList<>();
            if (toxic || corrosive)
            {
                // one shared cloud: the larger of the toxic / corrosive radii
                double radius = Math.max(1.0, Math.max(
                        toxic ? GasHazards.inhalationRadiusBlocks(classLevel) : 0.0,
                        corrosive ? GasHazards.corrosiveRadiusBlocks(corrosiveLevel) : 0.0));
                if (hazardScale < 1.0)
                    radius = Math.max(1.0, radius * hazardScale);
                double corrosiveDamage = corrosive
                        ? com.chemical.chemistry.HazardRegistry.effect(
                                com.chemical.chemistry.HazardRegistry.Dimension.CORROSIVE,
                                corrosiveLevel).damageHp()
                        : 0.0;
                int corrosiveArmor = corrosive
                        ? (int) Math.round(com.chemical.chemistry.HazardRegistry.effect(
                                com.chemical.chemistry.HazardRegistry.Dimension.CORROSIVE,
                                corrosiveLevel).armorDamage())
                        : 0;
                boolean redHaze = toxic && ToxicityEffects.plan(toxicClass, classLevel).redParticles();
                for (var player : new java.util.ArrayList<>(level.players()))
                {
                    if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                            >= radius * radius) continue;
                    ToxicityEffects.Plan plan = toxic
                            ? ToxicityEffects.plan(toxicClass, classLevel, hasAdsorbent(player))
                            : ToxicityEffects.none(toxicClass);
                    double damage = Math.max(plan.damageHp(), corrosiveDamage);
                    if (damage > 0)
                    {
                        // V2.3: name the accident by its dominant hazard: a
                        // corrosive cloud is a chemical burn, the toxic classes
                        // use their own death message.
                        String damageId = corrosiveDamage > plan.damageHp()
                                ? ChemicalDamage.CHEMICAL_BURN
                                : ChemicalDamage.idFor(plan.toxicClass());
                        player.hurt(ChemicalDamage.source(level, damageId, null), (float) damage);
                    }
                    applyPotions(player, plan.immediate());
                    int armor = Math.max(plan.armorDamage(), corrosiveArmor);
                    if (armor > 0) damageArmor(player, armor);
                    String hint = ToxicityEffects.exposureHint(plan.toxicClass(), gas.id());
                    if (!hint.isEmpty())
                        player.displayClientMessage(net.minecraft.network.chat.Component.literal(hint), true);
                    if (plan.hasDelayed())
                        delayed.add(new Delayed(player, level.getGameTime() + plan.delayedTicks(), plan));
                }
                if (redHaze) redHaze(level, pos, classLevel);
            }
            else if (gas.hasFlag("flammable"))
            {
                for (int i = 0; i < particles; i++)
                    com.chemical.chemistry.Effects.particle(level,
                            net.minecraft.core.particles.ParticleTypes.FLAME,
                            pos.getX() + 0.5 + level.random.nextDouble() - 0.5,
                            pos.getY() + 1.0 + level.random.nextDouble() * 0.3,
                            pos.getZ() + 0.5 + level.random.nextDouble() - 0.5,
                            0, 0.01, 0);
            }
            return delayed;
        }

        /**
         * One delayed class phase owned by the engine until it is due.
         *
         * @param player      exposed player
         * @param dueGameTick {@link Level#getGameTime()} at which to deliver it
         * @param plan        plan carrying the delayed potion list
         */
        public record Delayed(net.minecraft.world.entity.player.Player player, long dueGameTick,
                              ToxicityEffects.Plan plan)
        {
        }

        /** V1.2: delivers the delayed phase of a plan (pulmonary oedema, ...). */
        public static void applyDelayed(Level level, Delayed delayed)
        {
            if (level == null || delayed == null) return;
            var player = delayed.player();
            if (player == null || !player.isAlive() || player.level() != level) return;
            ToxicityEffects.Plan plan = delayed.plan();
            if (plan.delayedDamageHp() > 0)
                player.hurt(ChemicalDamage.source(level, plan.toxicClass()),
                        (float) plan.delayedDamageHp());
            applyPotions(player, plan.delayed());
        }

        private static void applyPotions(net.minecraft.world.entity.player.Player player,
                                         java.util.List<ToxicityEffects.Potion> potions)
        {
            for (ToxicityEffects.Potion potion : potions)
                player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        mobEffect(potion.kind()), potion.durationTicks(), potion.amplifier()));
        }

        private static net.minecraft.world.effect.MobEffect mobEffect(ToxicityEffects.Kind kind)
        {
            return switch (kind)
            {
                case SLOWNESS -> net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN;
                case WEAKNESS -> net.minecraft.world.effect.MobEffects.WEAKNESS;
                case DARKNESS -> net.minecraft.world.effect.MobEffects.DARKNESS;
                case MINING_FATIGUE -> net.minecraft.world.effect.MobEffects.DIG_SLOWDOWN;
                case NAUSEA -> net.minecraft.world.effect.MobEffects.CONFUSION;
                case POISON -> net.minecraft.world.effect.MobEffects.POISON;
                case HARM -> net.minecraft.world.effect.MobEffects.HARM;
            };
        }

        /** V1.2: the corrosive-gas red haze, emitted once per leak. */
        private static void redHaze(Level level, BlockPos pos, int strength)
        {
            var red = new net.minecraft.core.particles.DustParticleOptions(
                    new org.joml.Vector3f(1.0F, 0.1F, 0.05F), 1.0F);
            int puffs = 6 + strength * 2;
            for (int i = 0; i < puffs; i++)
                com.chemical.chemistry.Effects.particle(level, red,
                        pos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 1.6,
                        pos.getY() + 0.8 + level.random.nextDouble() * 0.8,
                        pos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 1.6,
                        0, 0.01, 0);
        }

        /**
         * P3.11: the pre-accident sizzle. A low-volume fire-extinguish hiss
         * plus a little smoke; the engine calls it every warning tick and
         * only asks for the sound on the first/second boundaries. V1.2 adds the
         * toxic-class hint once, when the warning starts (the 1 s warning names
         * the class; carbon monoxide stays silent because it is odourless).
         */
        public static void warn(Level level, BlockPos pos, boolean hiss, boolean firstWarning,
                                ToxicClass toxicClass, String substanceId)
        {
            if (level == null || level.isClientSide) return;
            if (hiss)
            {
                level.playSound(null, pos,
                        net.minecraft.sounds.SoundEvents.FIRE_EXTINGUISH,
                        net.minecraft.sounds.SoundSource.BLOCKS, 0.35f, 1.4f);
            }
            if (firstWarning)
            {
                String hint = ToxicityEffects.warningHint(toxicClass, substanceId);
                if (!hint.isEmpty())
                    for (var player : level.players())
                    {
                        if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                                > 256.0) continue;
                        player.displayClientMessage(
                                net.minecraft.network.chat.Component.literal(hint), true);
                    }
            }
            for (int i = 0; i < 2; i++)
            {
                if (!level.random.nextBoolean()) continue;
                com.chemical.chemistry.Effects.particle(level,
                        net.minecraft.core.particles.ParticleTypes.SMOKE,
                        pos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 0.6,
                        pos.getY() + 1.0,
                        pos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 0.6,
                        0, 0.03, 0);
            }
        }

        /**
         * P3.9 + V1.2: applies the hazards of freshly produced products. The
         * products and their dimensions come from the substance ids only, so
         * the same code covers chlorine, hydrogen, sulfuric acid, ... without
         * naming any reaction or substance. The toxic dimension is dispatched
         * through {@link ToxicityEffects} and keeps delayed phases for the
         * engine to schedule.
         *
         * @return delayed class phases, empty when none
         */
        public static java.util.List<Delayed> accident(Level level, BlockPos pos,
                                                       java.util.Map<String, Double> products)
        {
            if (level == null || level.isClientSide || products == null || products.isEmpty())
                return java.util.List.of();
            java.util.List<Delayed> delayed = new java.util.ArrayList<>();
            for (GasHazards.Accident accident : GasHazards.accidents(products))
                applyAccident(level, pos, accident, delayed);
            return delayed;
        }

        private static void applyAccident(Level level, BlockPos pos, GasHazards.Accident accident,
                                          java.util.List<Delayed> delayed)
        {
            double radius = Math.max(1.0, accident.radiusBlocks());
            for (var player : new java.util.ArrayList<>(level.players()))
            {
                if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                        >= radius * radius) continue;
                boolean carbon = hasAdsorbent(player);
                switch (accident.dimension())
                {
                    case TOXIC ->
                    {
                        ToxicClass toxicClass =
                                com.chemical.chemistry.HazardRegistry.toxicClass(accident.substanceId());
                        ToxicityEffects.Plan plan = ToxicityEffects.plan(
                                toxicClass, accident.level(), carbon);
                        if (plan.damageHp() > 0)
                            player.hurt(ChemicalDamage.source(level, plan.toxicClass()),
                                    (float) plan.damageHp());
                        applyPotions(player, plan.immediate());
                        String hint = ToxicityEffects.exposureHint(plan.toxicClass(), accident.substanceId());
                        if (!hint.isEmpty())
                            player.displayClientMessage(
                                    net.minecraft.network.chat.Component.literal(hint), true);
                        if (plan.hasDelayed())
                            delayed.add(new Delayed(player,
                                    level.getGameTime() + plan.delayedTicks(), plan));
                    }
                    case CORROSIVE ->
                    {
                        if (accident.damageHp() > 0)
                            player.hurt(ChemicalDamage.chemicalBurn(level),
                                    (float) accident.damageHp());
                        int armor = (int) Math.round(com.chemical.chemistry.HazardRegistry.effect(
                                com.chemical.chemistry.HazardRegistry.Dimension.CORROSIVE,
                                accident.level()).armorDamage());
                        if (armor > 0) damageArmor(player, armor);
                    }
                    case FLAMMABLE ->
                    {
                        if (accident.damageHp() > 0)
                            player.hurt(ChemicalDamage.chemicalBurn(level),
                                    (float) accident.damageHp());
                        if (accident.level() >= 4)
                            player.setSecondsOnFire(
                                    Math.min(8, Math.max(1, accident.durationTicks() / 20)));
                    }
                    default ->
                    {
                        // REACTIVE has no player effect yet; it only participates
                        // in the data table and the ignition/explosion paths.
                    }
                }
            }
            int puffs = 3 + accident.level();
            for (int i = 0; i < puffs; i++)
                com.chemical.chemistry.Effects.particle(level,
                        net.minecraft.core.particles.ParticleTypes.SMOKE,
                        pos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 0.8,
                        pos.getY() + 0.9,
                        pos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 0.8,
                        0, 0.04, 0);
        }

        /** P3.8: offhand or inventory holds activated carbon / charcoal. */
        private static boolean hasAdsorbent(net.minecraft.world.entity.player.Player player)
        {
            if (GasHazards.isAdsorbent(itemId(player.getOffhandItem()))) return true;
            for (net.minecraft.world.item.ItemStack stack : player.getInventory().items)
                if (GasHazards.isAdsorbent(itemId(stack))) return true;
            return false;
        }

        private static String itemId(net.minecraft.world.item.ItemStack stack)
        {
            if (stack == null || stack.isEmpty()) return "";
            return net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getKey(stack.getItem()).getPath();
        }

        /** P3.8/P3.9: corrosive wear on the worn armour (helmet..boots). */
        private static void damageArmor(net.minecraft.world.entity.player.Player player, int durability)
        {
            if (durability <= 0) return;
            for (net.minecraft.world.entity.EquipmentSlot slot :
                    new net.minecraft.world.entity.EquipmentSlot[]{
                            net.minecraft.world.entity.EquipmentSlot.HEAD,
                            net.minecraft.world.entity.EquipmentSlot.CHEST,
                            net.minecraft.world.entity.EquipmentSlot.LEGS,
                            net.minecraft.world.entity.EquipmentSlot.FEET})
            {
                net.minecraft.world.item.ItemStack stack = player.getItemBySlot(slot);
                if (stack.isEmpty() || !stack.isDamageableItem()) continue;
                stack.hurtAndBreak(durability, player, entity -> { });
            }
        }
    }
}
