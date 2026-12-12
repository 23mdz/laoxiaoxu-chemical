package com.chemical.chemistry.hazard;

import com.chemical.chemistry.GasHazards;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.SafetyRegistry;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * V1.2 toxic-class effect dispatcher (long-term plan §3 1.2).
 *
 * <p>The classifier produces a {@link ToxicClass}; this class turns that class
 * plus the game level (0..5) into one concrete {@link Plan}: instant damage,
 * armour wear, potion-style effects and an optional delayed phase. The
 * world-facing application (chat hints, particles, {@code MobEffectInstance})
 * lives in {@code ReactionEngine.GasEffects}; this table is pure Java so the
 * headless JUnit suite can assert every parameter of every class.</p>
 *
 * <p>Classes are game abstractions, not a substitute for real toxicology: the
 * {@code nerve_agent} entry is an abstract "slowness then harm" demonstration
 * with no substance names or synthesis data anywhere in this file.</p>
 *
 * <p>The {@link ToxicClass#UNKNOWN} row is the compatibility fallback: it keeps
 * the pre-V1.2 generic poison behaviour of the substance's toxic level instead
 * of guessing a class. {@link SafetyRegistry} owns the per-class server switch
 * and level cap; both are applied in {@link #plan(ToxicClass, int, boolean)}.</p>
 *
 * <p><strong>Problem:</strong> map one toxic class plus one game level to the
 * concrete damage/effect plan a caller can apply, with all parameters in one
 * reviewable table.</p>
 *
 * <p><strong>Invariants:</strong> the returned {@link Plan} is immutable and
 * already clamped (level within {@code 0..HazardRegistry.MAX_LEVEL}, non-negative
 * damage/duration, amplifiers {@code 0..4}); a disabled class or an exhausted
 * cap yields the neutral/fallback plan instead of an exception; the table is
 * pure Java and contains no substance names, recipes or measured constants.</p>
 *
 * <p><strong>Callers:</strong> {@code ReactionEngine.GasEffects} applies the plan
 * to a player; {@link SafetyRegistry} supplies the switch/cap inputs; the
 * headless self-test suite asserts every class parameter.</p>
 */
public final class ToxicityEffects
{
    /** Potion-style effect families the dispatcher may request. */
    public enum Kind
    {
        SLOWNESS,
        WEAKNESS,
        DARKNESS,
        MINING_FATIGUE,
        NAUSEA,
        POISON,
        /** Instant magic damage; {@code durationTicks} is ignored by the game. */
        HARM
    }

    /**
     * One potion-style instruction.
     *
     * @param kind          effect family
     * @param durationTicks duration in ticks (at least 1; HARM applies instantly)
     * @param amplifier     0-based amplifier, clamped into 0..4
     */
    public record Potion(Kind kind, int durationTicks, int amplifier)
    {
        public Potion
        {
            kind = kind == null ? Kind.NAUSEA : kind;
            durationTicks = Math.max(1, durationTicks);
            amplifier = Math.max(0, Math.min(4, amplifier));
        }
    }

    /**
     * One resolved exposure: everything the game needs for one player.
     *
     * @param toxicClass       originating class ({@link ToxicClass#UNKNOWN} in fallback mode)
     * @param level            effective level after the class cap and carbon adsorption
     * @param damageHp         immediate magic damage, HP
     * @param armorDamage      armour durability removed immediately
     * @param immediate        effects applied at exposure time
     * @param delayed          effects applied after {@code delayedTicks} (may be empty)
     * @param delayedTicks     latency in ticks, 0 when there is no delayed phase
     * @param delayedDamageHp  extra magic damage delivered with the delayed phase
     * @param redParticles     true for the corrosive-gas red haze
     */
    public record Plan(ToxicClass toxicClass, int level, double damageHp, int armorDamage,
                       List<Potion> immediate, List<Potion> delayed, int delayedTicks,
                       double delayedDamageHp, boolean redParticles)
    {
        public Plan
        {
            toxicClass = toxicClass == null ? ToxicClass.UNKNOWN : toxicClass;
            level = Math.max(0, Math.min(HazardRegistry.MAX_LEVEL, level));
            damageHp = finiteNonNegative(damageHp);
            armorDamage = Math.max(0, armorDamage);
            immediate = immediate == null ? List.of() : List.copyOf(immediate);
            delayed = delayed == null ? List.of() : List.copyOf(delayed);
            delayedTicks = Math.max(0, delayedTicks);
            delayedDamageHp = finiteNonNegative(delayedDamageHp);
        }

        /** True when the server policy removed every effect. */
        public boolean isNone()
        {
            return level <= 0;
        }

        /** True when a second phase must be scheduled. */
        public boolean hasDelayed()
        {
            return delayedTicks > 0 && (!delayed.isEmpty() || delayedDamageHp > 0.0);
        }

        /** True when the plan is the generic pre-V1.2 poison fallback. */
        public boolean isLegacyFallback()
        {
            return toxicClass == ToxicClass.UNKNOWN && level > 0;
        }

        private static double finiteNonNegative(double value)
        {
            return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
        }
    }

    /**
     * Substance ids whose asphyxiant exposure shows no chat hint: carbon
     * monoxide is odourless, so the game must not announce it. This is a
     * presentation list only; classification never reads it.
     */
    public static final Set<String> SILENT_ASPHYXIANTS = Set.of("carbon_monoxide");

    /** Generic exposure hint for asphyxiants other than the silent ones. */
    public static final String ASPHYXIANT_HINT = "You cannot breathe.";

    private ToxicityEffects()
    {
    }

    /** The empty plan (level 0) for a class. */
    public static Plan none(ToxicClass toxicClass)
    {
        ToxicClass cls = toxicClass == null ? ToxicClass.UNKNOWN : toxicClass;
        return new Plan(cls, 0, 0.0, 0, List.of(), List.of(), 0, 0.0, false);
    }

    /**
     * Applies the server toxic-class policy to a raw toxic level.
     * A disabled class yields 0; an enabled one is clamped to its cap.
     */
    public static int effectiveLevel(ToxicClass toxicClass, int rawLevel)
    {
        ToxicClass cls = toxicClass == null ? ToxicClass.UNKNOWN : toxicClass;
        int safe = Math.max(0, Math.min(HazardRegistry.MAX_LEVEL, rawLevel));
        return SafetyRegistry.clampToxicClassLevel(cls.key(), safe);
    }

    /** Convenience overload: no carbon adsorption. */
    public static Plan plan(ToxicClass toxicClass, int rawLevel)
    {
        return plan(toxicClass, rawLevel, false);
    }

    /**
     * Resolves one exposure.
     *
     * <p>Activated carbon / charcoal removes one level and halves every
     * duration. For the {@link ToxicClass#UNKNOWN} fallback the duration is
     * halved from the original level, which is exactly
     * {@link GasHazards#inhalation(String, boolean)}'s long-standing rule.</p>
     *
     * @param toxicClass classifier output; null is treated as UNKNOWN
     * @param rawLevel   toxic dimension level from {@link HazardRegistry#level}
     * @param carbon     true when the player carries an adsorbent
     * @return the resolved plan, never null; {@link Plan#isNone()} when off
     */
    public static Plan plan(ToxicClass toxicClass, int rawLevel, boolean carbon)
    {
        ToxicClass cls = toxicClass == null ? ToxicClass.UNKNOWN : toxicClass;
        int capped = effectiveLevel(cls, rawLevel);
        if (capped <= 0) return none(cls);
        if (cls == ToxicClass.UNKNOWN) return legacyFallback(capped, carbon);

        int level = carbon ? capped - 1 : capped;
        if (level <= 0) return none(cls);
        Plan base = classPlan(cls, level);
        return carbon ? adsorbed(base) : base;
    }

    /** The generic pre-V1.2 poison plan, kept for UNKNOWN substances. */
    private static Plan legacyFallback(int capped, boolean carbon)
    {
        int level = carbon ? capped - 1 : capped;
        if (level <= 0) return none(ToxicClass.UNKNOWN);
        int duration = carbon
                ? (int) Math.ceil(GasHazards.poisonDurationTicks(capped) * 0.5)
                : GasHazards.poisonDurationTicks(level);
        double damage = HazardRegistry.effect(HazardRegistry.Dimension.TOXIC, level).damageHp();
        int amplifier = GasHazards.poisonAmplifier(level);
        return new Plan(ToxicClass.UNKNOWN, level, damage, 0,
                List.of(new Potion(Kind.POISON, duration, amplifier)), List.of(), 0, 0.0, false);
    }

    private static Plan classPlan(ToxicClass toxicClass, int level)
    {
        return switch (toxicClass)
        {
            case CORROSIVE_GAS -> new Plan(toxicClass, level,
                    0.5 + 0.5 * level, 2 * level,
                    List.of(), List.of(), 0, 0.0, true);
            case ASPHYXIANT -> new Plan(toxicClass, level,
                    0.5 + 0.5 * level, 0,
                    List.of(new Potion(Kind.WEAKNESS, 100 + 40 * level, level >= 4 ? 1 : 0),
                            new Potion(Kind.DARKNESS, 80 + 40 * level, 0)),
                    List.of(), 0, 0.0, false);
            case NERVE_AGENT -> new Plan(toxicClass, level,
                    0.0, 0,
                    List.of(new Potion(Kind.SLOWNESS, 40, level >= 5 ? 2 : level >= 3 ? 1 : 0)),
                    List.of(new Potion(Kind.HARM, 1, Math.max(0, level - 2))),
                    Math.max(60, 220 - 30 * level), 0.0, false);
            case FLUORIDE -> new Plan(toxicClass, level,
                    0.5 * level, 0,
                    List.of(new Potion(Kind.WEAKNESS, 200 + 100 * level, level >= 4 ? 1 : 0),
                            new Potion(Kind.MINING_FATIGUE, 200 + 100 * level, level >= 3 ? 1 : 0)),
                    List.of(), 0, 0.0, false);
            case PULMONARY_IRRITANT -> new Plan(toxicClass, level,
                    0.25 * level, 0,
                    List.of(new Potion(Kind.NAUSEA, 60, 0),
                            new Potion(Kind.SLOWNESS, 60, 0)),
                    List.of(new Potion(Kind.POISON, 100 + 40 * level, level >= 4 ? 1 : 0),
                            new Potion(Kind.HARM, 1, Math.max(0, (level - 1) / 2)),
                            new Potion(Kind.SLOWNESS, 200 + 40 * level, 0)),
                    // Approximate 10..20 s latency: level 1 = 18 s, level 5 = 10 s.
                    400 - 40 * level, 0.0, false);
            case SYSTEMIC_POISON -> new Plan(toxicClass, level,
                    0.25 * level, 0,
                    List.of(new Potion(Kind.NAUSEA, 100 + 40 * level, 0),
                            new Potion(Kind.WEAKNESS, 100 + 40 * level, level >= 4 ? 1 : 0),
                            new Potion(Kind.POISON, 120 + 80 * level,
                                    level >= 5 ? 2 : level >= 3 ? 1 : 0)),
                    List.of(), 0, 0.0, false);
            case UNKNOWN -> legacyFallback(level, false);
        };
    }

    /**
     * Carbon adsorption halves every duration. The one-level drop has already
     * happened in {@link #plan(ToxicClass, int, boolean)}, so damage and armour
     * wear follow the lower level instead of being halved a second time.
     */
    private static Plan adsorbed(Plan plan)
    {
        return new Plan(plan.toxicClass(), plan.level(),
                plan.damageHp(), plan.armorDamage(),
                halve(plan.immediate()), halve(plan.delayed()),
                plan.delayedTicks(), plan.delayedDamageHp(), plan.redParticles());
    }

    private static List<Potion> halve(List<Potion> potions)
    {
        if (potions.isEmpty()) return List.of();
        return potions.stream()
                .map(potion -> new Potion(potion.kind(),
                        Math.max(1, (int) Math.ceil(potion.durationTicks() * 0.5)), potion.amplifier()))
                .toList();
    }

    /**
     * Chat/action-bar hint shown with the 1 s pre-accident warning. The warning
     * names the class (the plan says "warning sound / incident report carry the
     * class field"); {@link ToxicClass#UNKNOWN} stays silent because the
     * classifier must not guess. Carbon monoxide, being odourless, also stays
     * silent even though its class is known.
     *
     * @return a short non-localised line, or "" when no hint should be shown
     */
    public static String warningHint(ToxicClass toxicClass, String substanceId)
    {
        if (toxicClass == null || toxicClass == ToxicClass.UNKNOWN) return "";
        if (toxicClass == ToxicClass.ASPHYXIANT && isSilentAsphyxiant(substanceId)) return "";
        return switch (toxicClass)
        {
            case CORROSIVE_GAS -> "Warning: corrosive gas";
            case ASPHYXIANT -> "Warning: asphyxiant gas";
            case NERVE_AGENT -> "Warning: nerve-agent hazard";
            case FLUORIDE -> "Warning: fluoride hazard";
            case PULMONARY_IRRITANT -> "Warning: pulmonary irritant";
            case SYSTEMIC_POISON -> "Warning: systemic poison";
            case UNKNOWN -> "";
        };
    }

    /**
     * Exposure-time hint for the asphyxiant class. Carbon monoxide is silent
     * ("CO 无 chat 提示"); the other classes do not use a chat hint.
     */
    public static String exposureHint(ToxicClass toxicClass, String substanceId)
    {
        if (toxicClass != ToxicClass.ASPHYXIANT) return "";
        if (isSilentAsphyxiant(substanceId)) return "";
        return ASPHYXIANT_HINT;
    }

    /** True for the odourless asphyxiants that must not announce themselves. */
    public static boolean isSilentAsphyxiant(String substanceId)
    {
        if (substanceId == null) return false;
        String path = substanceId.trim().toLowerCase(Locale.ROOT);
        int colon = path.indexOf(':');
        if (colon >= 0) path = path.substring(colon + 1);
        return SILENT_ASPHYXIANTS.contains(path);
    }
}
