package com.chemical.item;

import com.chemical.ChemicalMod;
import com.chemical.block.PuddleBlock;
import com.chemical.chemistry.InfectionDamage;
import com.chemical.chemistry.InfectionRules;
import com.chemical.chemistry.SafetyRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Map;

/**
 * V1.3b per-player infection state and the Minecraft-facing half of the
 * infection system (the pure table and maths live in
 * {@link InfectionRules}).
 *
 * <p>The five contract values are stored in {@code player.getPersistentData()}
 * under {@code chemical_infection}:</p>
 * <ul>
 *   <li>{@code infection} — 0..100 accumulated infection</li>
 *   <li>{@code level} — 0..3 symptom level derived from the thresholds</li>
 *   <li>{@code immune_until} — game tick until which new wounds cannot infect
 *       (set when antibiotics fully clear the infection, 30 s)</li>
 *   <li>{@code last_damage_tick} — game tick of the last infection roll; it
 *       also makes several wounds in one tick count once with the highest
 *       probability (design §3.6)</li>
 *   <li>{@code disinfected_until} — game tick until which a disinfectant
 *       (H2O2 / iodine / hypochlorite) prevents new infection (120 s)</li>
 * </ul>
 *
 * <p>Everything is server-authoritative: the class is registered on the Forge
 * event bus for both sides but every handler exits on the logical client. The
 * server switches and the level cap come from {@link SafetyRegistry}; PvP can
 * be disabled separately from PvE. Wounds are only judged from the damage
 * source (mob attack, sword/axe hit, {@code chemical:chemical_burn} or magic
 * damage taken in an acid puddle); damage-over-time message ids are ignored so
 * a burning or poisoned player does not re-roll infection every tick.</p>
 */
@Mod.EventBusSubscriber(modid = ChemicalMod.MODID)
public final class InfectionState
{
    /** Root NBT key inside the player's Forge persistent data. */
    public static final String TAG_ROOT = "chemical_infection";

    /** Infection value, 0..100. */
    public static final String TAG_INFECTION = "infection";
    /** Derived symptom level, 0..3. */
    public static final String TAG_LEVEL = "level";
    /** Game tick until which new wounds cannot infect. */
    public static final String TAG_IMMUNE_UNTIL = "immune_until";
    /** Game tick of the last infection roll (same-tick max + cooldown). */
    public static final String TAG_LAST_DAMAGE_TICK = "last_damage_tick";
    /** Game tick until which a disinfectant window is active. */
    public static final String TAG_DISINFECTED_UNTIL = "disinfected_until";

    private static final String TAG_LAST_DECAY_TICK = "last_decay_tick";
    private static final String TAG_LAST_SYMPTOM_TICK = "last_symptom_tick";
    private static final String TAG_LAST_CHANCE = "last_chance";
    private static final String TAG_LAST_SUCCESS = "last_success";
    private static final String TAG_LAST_KIND = "last_kind";
    private static final String TAG_DAMAGE_BUFFER = "damage_buffer";

    /** Refresh the symptom debuffs every 5 s so they survive tick jitter. */
    private static final int EFFECT_REFRESH_TICKS = 100;
    /** Longest elapsed window credited to one symptom application (catch-up cap). */
    private static final long MAX_SYMPTOM_CATCH_UP_TICKS = 200L;
    /** Radius of the acid-puddle check that classifies magic damage as a burn. */
    private static final int PUDDLE_SCAN_RADIUS = 2;

    private InfectionState()
    {
    }

    /** Current infection value (0..100); 0 for a player that never was infected. */
    public static double infection(Player player)
    {
        CompoundTag root = root(player);
        return root == null ? 0.0 : InfectionRules.clampInfection(root.getDouble(TAG_INFECTION));
    }

    /** Current symptom level (0..3), clamped by the server cap. */
    public static int level(Player player)
    {
        CompoundTag root = root(player);
        if (root == null) return 0;
        return levelOf(root.getDouble(TAG_INFECTION));
    }

    /** Game tick until which the player cannot be infected again; 0 when none. */
    public static long immuneUntil(Player player)
    {
        CompoundTag root = root(player);
        return root == null ? 0L : root.getLong(TAG_IMMUNE_UNTIL);
    }

    /** Game tick until which the disinfectant window lasts; 0 when none. */
    public static long disinfectedUntil(Player player)
    {
        CompoundTag root = root(player);
        return root == null ? 0L : root.getLong(TAG_DISINFECTED_UNTIL);
    }

    /** True while antibiotic immunity is active. */
    public static boolean isImmune(Player player)
    {
        long until = immuneUntil(player);
        return until > 0L && player != null && player.level().getGameTime() < until;
    }

    /** True while the preventive disinfectant window is active. */
    public static boolean isDisinfected(Player player)
    {
        long until = disinfectedUntil(player);
        return until > 0L && player != null && player.level().getGameTime() < until;
    }

    /**
     * One antibiotic course: if the antibiotic drug dimension is currently
     * effective, the infection drops one level (level 1 clears immediately) and
     * a full clear grants 30 s of immunity. This is called by
     * {@link MedicationItem} after a successful antibiotic dose.
     *
     * @return true when a course was applied
     */
    public static boolean treatWithAntibiotic(ServerPlayer player)
    {
        if (player == null || !SafetyRegistry.enableInfection()) return false;
        if (DrugState.activeLevel(player, "antibiotic") <= 0) return false;
        CompoundTag data = player.getPersistentData();
        if (!data.contains(TAG_ROOT, Tag.TAG_COMPOUND)) return false;
        CompoundTag root = data.getCompound(TAG_ROOT);
        double infection = InfectionRules.clampInfection(root.getDouble(TAG_INFECTION));
        int level = levelOf(infection);
        if (level <= 0) return false;

        long now = player.level().getGameTime();
        double after = InfectionRules.afterAntibioticCourse(infection);
        int afterLevel = levelOf(after);
        root.putDouble(TAG_INFECTION, after);
        root.putInt(TAG_LEVEL, afterLevel);
        if (after <= 0.0)
        {
            root.putLong(TAG_IMMUNE_UNTIL, now + InfectionRules.immuneTicks());
            root.putLong(TAG_LAST_SYMPTOM_TICK, 0L);
            root.putDouble(TAG_DAMAGE_BUFFER, 0.0);
        }
        data.put(TAG_ROOT, root);
        player.displayClientMessage(Component.translatable("chemical.infection.treated",
                level, afterLevel), true);
        return true;
    }

    /**
     * Applies one disinfectant dose: sets the preventive window (120 s by
     * default). Returns false when the infection system is disabled or the
     * data pack configured a zero-length window.
     */
    public static boolean applyDisinfectant(ServerPlayer player)
    {
        if (player == null || !SafetyRegistry.enableInfection()) return false;
        long window = InfectionRules.disinfectWindowTicks();
        if (window <= 0L) return false;
        CompoundTag data = player.getPersistentData();
        CompoundTag root = data.contains(TAG_ROOT, Tag.TAG_COMPOUND)
                ? data.getCompound(TAG_ROOT) : new CompoundTag();
        root.putLong(TAG_DISINFECTED_UNTIL, player.level().getGameTime() + window);
        data.put(TAG_ROOT, root);
        player.displayClientMessage(Component.translatable("chemical.infection.disinfected",
                Math.round(window / 20.0)), true);
        return true;
    }

    /**
     * Adds infection points (server side) and updates the level and debuffs.
     * Used by the wound handler and exposed for commands/self-tests.
     */
    public static int addInfection(ServerPlayer player, double amount)
    {
        if (player == null || !SafetyRegistry.enableInfection() || !(amount > 0.0)) return 0;
        CompoundTag data = player.getPersistentData();
        CompoundTag root = data.contains(TAG_ROOT, Tag.TAG_COMPOUND)
                ? data.getCompound(TAG_ROOT) : new CompoundTag();
        double infection = InfectionRules.clampInfection(
                root.getDouble(TAG_INFECTION) + amount);
        root.putDouble(TAG_INFECTION, infection);
        int level = levelOf(infection);
        root.putInt(TAG_LEVEL, level);
        if (level > 0)
        {
            long now = player.level().getGameTime();
            root.putLong(TAG_LAST_SYMPTOM_TICK, now);
            root.putDouble(TAG_DAMAGE_BUFFER, 0.0);
            applyLevelEffects(player, level);
        }
        data.put(TAG_ROOT, root);
        return level;
    }

    // -------------------------------------------------------------- events ----

    /**
     * Server tick: self-decay (one step per 60 s), symptom refresh and the
     * hit-point drain of the current level. A poisoned player's infection
     * damage uses the {@code chemical:infection} source, which the wound
     * handler ignores, so symptoms can never re-trigger infection.
     */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event)
    {
        if (event.phase != TickEvent.Phase.END) return;
        if (event.player instanceof ServerPlayer serverPlayer) tick(serverPlayer);
    }

    /** Pure tick body, callable from the self-test with a real server player. */
    public static void tick(ServerPlayer player)
    {
        if (player == null || !player.isAlive()) return;
        CompoundTag data = player.getPersistentData();
        if (!data.contains(TAG_ROOT, Tag.TAG_COMPOUND)) return;
        CompoundTag root = data.getCompound(TAG_ROOT);
        InfectionRules.loadBuiltin();
        long now = player.level().getGameTime();
        boolean changed = false;

        long lastDecay = root.getLong(TAG_LAST_DECAY_TICK);
        if (lastDecay <= 0L)
        {
            root.putLong(TAG_LAST_DECAY_TICK, now);
            changed = true;
        }
        else if (now - lastDecay >= InfectionRules.decayIntervalTicks())
        {
            double before = root.getDouble(TAG_INFECTION);
            double after = InfectionRules.applyDecay(before, now - lastDecay);
            root.putDouble(TAG_INFECTION, after);
            root.putLong(TAG_LAST_DECAY_TICK, now);
            changed = true;
        }

        if (SafetyRegistry.enableInfection())
        {
            double infection = InfectionRules.clampInfection(root.getDouble(TAG_INFECTION));
            int level = levelOf(infection);
            if (root.getInt(TAG_LEVEL) != level)
            {
                root.putInt(TAG_LEVEL, level);
                changed = true;
            }
            if (level > 0)
            {
                long lastSymptom = root.getLong(TAG_LAST_SYMPTOM_TICK);
                if (lastSymptom <= 0L)
                {
                    root.putLong(TAG_LAST_SYMPTOM_TICK, now);
                    changed = true;
                }
                else if (now - lastSymptom >= InfectionRules.symptomIntervalTicks())
                {
                    applySymptoms(player, root, level, now - lastSymptom);
                    root.putLong(TAG_LAST_SYMPTOM_TICK, now);
                    changed = true;
                }
            }
            else if (root.getLong(TAG_LAST_SYMPTOM_TICK) != 0L
                    || root.getDouble(TAG_DAMAGE_BUFFER) != 0.0)
            {
                root.putLong(TAG_LAST_SYMPTOM_TICK, 0L);
                root.putDouble(TAG_DAMAGE_BUFFER, 0.0);
                changed = true;
            }
        }

        if (changed) data.put(TAG_ROOT, root);
    }

    /**
     * Wound classifier. Only real player wounds reach this point: DoT message
     * ids are ignored, chemical burns are recognised from the canonical
     * {@code chemical:chemical_burn} source or from magic damage taken while
     * standing in an acid puddle (P3.5 puddles use the magic source), sword and
     * axe melee hits are {@code blade}, everything else is {@code other}.
     */
    @SubscribeEvent
    public static void onLivingDamage(LivingDamageEvent event)
    {
        if (event.getAmount() <= 0.0f) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (player.level().isClientSide()) return;
        InfectionRules.loadBuiltin();
        if (!SafetyRegistry.enableInfection()) return;

        DamageSource source = event.getSource();
        String kind = classify(player, source);
        if (kind == null) return;

        CompoundTag data = player.getPersistentData();
        CompoundTag root = data.contains(TAG_ROOT, Tag.TAG_COMPOUND)
                ? data.getCompound(TAG_ROOT) : new CompoundTag();
        long now = player.level().getGameTime();
        if (root.getLong(TAG_IMMUNE_UNTIL) > now) return;

        boolean pvp = source.getEntity() instanceof Player;
        double chance = InfectionRules.effectiveChance(kind,
                isDisinfected(player), SafetyRegistry.infectionPvp(), pvp);
        if (chance <= 0.0) return;

        long last = root.getLong(TAG_LAST_DAMAGE_TICK);
        if (last == now && now != 0L)
        {
            // Several wounds in one tick count once with the highest chance:
            // a conditional re-roll keeps the total probability equal to it.
            if (root.getBoolean(TAG_LAST_SUCCESS)) return;
            double previous = root.getDouble(TAG_LAST_CHANCE);
            double upgrade = InfectionRules.upgradeChance(previous, chance);
            if (upgrade <= 0.0) return;
            root.putDouble(TAG_LAST_CHANCE, Math.max(previous, chance));
            if (player.getRandom().nextDouble() < upgrade)
            {
                root.putBoolean(TAG_LAST_SUCCESS, true);
                trigger(player, root, now);
            }
            data.put(TAG_ROOT, root);
            return;
        }

        if (!InfectionRules.canRoll(kind, now, last)
                && kind.equals(root.getString(TAG_LAST_KIND))) return;
        root.putLong(TAG_LAST_DAMAGE_TICK, now);
        root.putString(TAG_LAST_KIND, kind);
        root.putDouble(TAG_LAST_CHANCE, chance);
        boolean success = player.getRandom().nextDouble() < chance;
        root.putBoolean(TAG_LAST_SUCCESS, success);
        if (success) trigger(player, root, now);
        data.put(TAG_ROOT, root);
    }

    /**
     * Using a container whose contents include a disinfectant applies the
     * preventive window and consumes one dose (H2O2 / iodine / hypochlorite
     * by substance id or {@code disinfectant} flag).
     */
    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event)
    {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        ItemStack stack = event.getItemStack();
        if (stack.isEmpty()) return;
        IChemicalContainer container = stack.getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve().orElse(null);
        if (container == null || container.isEmpty()) return;
        String substance = firstDisinfectant(container.getContents());
        if (substance == null) return;
        if (!applyDisinfectant(player)) return;
        double dose = Math.min(InfectionRules.disinfectDoseG(), container.getMass(substance));
        if (dose > 0.0) container.extract(substance, dose);
        event.setCanceled(true);
    }

    // ------------------------------------------------------------ internals ----

    private static String classify(ServerPlayer player, DamageSource source)
    {
        String messageId = source.getMsgId();
        if (InfectionRules.isIgnoredSource(messageId)) return null;
        if (InfectionRules.isChemicalBurnMessage(messageId)) return InfectionRules.CHEMICAL_BURN;
        if ("magic".equals(messageId) && nearAcidPuddle(player)) return InfectionRules.CHEMICAL_BURN;
        return isBlade(source) ? InfectionRules.BLADE : InfectionRules.OTHER;
    }

    private static boolean isBlade(DamageSource source)
    {
        Entity attacker = source.getEntity();
        if (!(attacker instanceof LivingEntity living)) return false;
        if (source.getDirectEntity() != attacker) return false;
        ItemStack held = living.getMainHandItem();
        return held.getItem() instanceof SwordItem || held.getItem() instanceof AxeItem;
    }

    private static boolean nearAcidPuddle(ServerPlayer player)
    {
        BlockPos origin = player.blockPosition();
        for (int dx = -PUDDLE_SCAN_RADIUS; dx <= PUDDLE_SCAN_RADIUS; dx++)
            for (int dz = -PUDDLE_SCAN_RADIUS; dz <= PUDDLE_SCAN_RADIUS; dz++)
                for (int dy = -1; dy <= 1; dy++)
                {
                    BlockState state = player.level().getBlockState(
                            origin.offset(dx, dy, dz));
                    if (state.getBlock() instanceof PuddleBlock
                            && state.getValue(PuddleBlock.TYPE) == PuddleBlock.Type.ACID)
                        return true;
                }
        return false;
    }

    private static void trigger(ServerPlayer player, CompoundTag root, long now)
    {
        double infection = InfectionRules.clampInfection(root.getDouble(TAG_INFECTION)
                + InfectionRules.gainFor(player.getRandom().nextDouble()));
        root.putDouble(TAG_INFECTION, infection);
        int level = levelOf(infection);
        root.putInt(TAG_LEVEL, level);
        if (level > 0)
        {
            root.putLong(TAG_LAST_SYMPTOM_TICK, now);
            root.putDouble(TAG_DAMAGE_BUFFER, 0.0);
            applyLevelEffects(player, level);
        }
        player.displayClientMessage(Component.translatable("chemical.infection.triggered",
                Math.round(infection), level), true);
    }

    private static void applySymptoms(ServerPlayer player, CompoundTag root, int level,
                                      long elapsedTicks)
    {
        InfectionRules.level(level).ifPresent(row ->
        {
            applyLevelEffects(player, level);
            if (!row.dealsDamage()) return;
            long capped = Math.min(elapsedTicks, MAX_SYMPTOM_CATCH_UP_TICKS);
            double seconds = capped / 20.0;
            double buffer = root.getDouble(TAG_DAMAGE_BUFFER)
                    + row.damageHpPerSecond() * seconds;
            int hits = (int) buffer;
            if (hits > 0)
            {
                buffer -= hits;
                player.hurt(InfectionDamage.infection(player.level()), hits);
            }
            root.putDouble(TAG_DAMAGE_BUFFER, buffer);
            if (row.blindnessChancePerSymptom() > 0.0 && row.blindnessDurationS() > 0.0
                    && player.getRandom().nextDouble() < row.blindnessChancePerSymptom())
                player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS,
                        ticks(row.blindnessDurationS()), 0));
        });
    }

    private static void applyLevelEffects(ServerPlayer player, int level)
    {
        InfectionRules.level(level).ifPresent(row ->
        {
            for (InfectionRules.MobEffectRef ref : row.effects())
            {
                MobEffect effect = effect(ref.effect());
                if (effect != null)
                    player.addEffect(new MobEffectInstance(effect, EFFECT_REFRESH_TICKS,
                            ref.amplifier()));
            }
        });
    }

    private static String firstDisinfectant(Map<String, Double> contents)
    {
        for (String substanceId : contents.keySet())
        {
            var substance = SubstanceManager.get(substanceId);
            if (InfectionRules.isDisinfectant(substanceId,
                    substance.map(value -> value.flags()).orElse(java.util.Set.of())))
                return substanceId;
        }
        return null;
    }

    private static int levelOf(double infection)
    {
        return SafetyRegistry.clampInfectionLevel(InfectionRules.levelFor(infection));
    }

    private static CompoundTag root(Player player)
    {
        if (player == null) return null;
        CompoundTag data = player.getPersistentData();
        return data.contains(TAG_ROOT, Tag.TAG_COMPOUND)
                ? data.getCompound(TAG_ROOT) : null;
    }

    private static int ticks(double seconds)
    {
        if (!Double.isFinite(seconds) || seconds <= 0.0) return 0;
        return Math.max(1, (int) Math.round(seconds * 20.0));
    }

    private static MobEffect effect(String effectId)
    {
        if (effectId == null || effectId.isBlank()) return null;
        ResourceLocation id = ResourceLocation.tryParse(effectId);
        if (id == null)
        {
            ChemicalMod.LOGGER.warn("Ignoring invalid infection mob effect id '{}'", effectId);
            return null;
        }
        return ForgeRegistries.MOB_EFFECTS.getValue(id);
    }
}
