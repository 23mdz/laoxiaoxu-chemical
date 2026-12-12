package com.chemical.chemistry;

import com.chemical.chemistry.hazard.ToxicClass;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Locale;

/**
 * V2.3 (long-term plan 2.3): the chemical damage-source factory.
 *
 * <p>Each hazard now kills with its own datapack entry under
 * {@code data/chemical/damage_type/} so the death message names the accident
 * (chemical burn, poison, nerve agent, fluoride, irritant, pressure explosion
 * or infection) instead of the old catch-all {@code minecraft:magic}. The
 * entries carry {@code message_id = chemical.<id>}, therefore the death message
 * key is {@code death.attack.chemical.<id>}.</p>
 *
 * <p>The holder always comes from the level's damage-type registry, which is
 * synced from the server data pack; a requested type that is not registered
 * (a typo, a removed add-on data pack, a blank id) falls back to
 * {@code minecraft:generic} instead of throwing. Damage is never inspected or
 * filtered here: this class only names it, every vanilla damage path keeps
 * running normally.</p>
 */
public final class ChemicalDamage
{
    /** Acid puddles, corrosive gas and dangerous dilution splashes. */
    public static final String CHEMICAL_BURN = "chemical_burn";
    /** Asphyxiants, systemic poisons and the unknown-class fallback. */
    public static final String CHEMICAL_POISON = "chemical_poison";
    /** Organophosphate cholinesterase inhibitors (game abstraction). */
    public static final String NERVE_AGENT = "nerve_agent";
    /** High-fluoride gases and dusts. */
    public static final String FLUORIDE = "fluoride";
    /** Airway / lung irritants. */
    public static final String IRRITANT = "irritant";
    /** Vessel overpressure blast (P2.3 / V2.1 detonation path). */
    public static final String EXPLOSION_PRESSURE = "explosion_pressure";
    /** Infection symptom damage (V1.3b). */
    public static final String INFECTION = "infection";

    /** Every shipped chemical damage type, in alphabetical order. */
    public static final List<String> ALL_IDS = List.of(
            CHEMICAL_BURN, CHEMICAL_POISON, EXPLOSION_PRESSURE,
            FLUORIDE, INFECTION, IRRITANT, NERVE_AGENT);

    /** Fallback used for an unknown / blank / unregistered id. */
    public static final String GENERIC = "minecraft:generic";

    /**
     * The damage-type registry key. Spelled locally instead of reading
     * {@link Registries#DAMAGE_TYPE} so this class initialises in a plain JUnit
     * JVM; the two keys are equal (both are {@code minecraft:damage_type}).
     */
    private static final ResourceKey<Registry<DamageType>> DAMAGE_TYPE_REGISTRY =
            ResourceKey.createRegistryKey(ResourceLocation.tryParse("minecraft:damage_type"));

    /** Key of the vanilla generic type, the fallback target. */
    public static final ResourceKey<DamageType> GENERIC_KEY = keyFor(GENERIC);

    private ChemicalDamage()
    {
    }

    /**
     * Maps a toxic class to the damage type that carries its fatalities.
     *
     * <p>Corrosive gas burns; asphyxiants, systemic poisons and the honest
     * {@link ToxicClass#UNKNOWN} fallback use the generic chemical-poison
     * entry; the three class-specific kinds keep their own entry. This is the
     * one place where "class" becomes "death message".</p>
     *
     * @param toxicClass classifier output; null means UNKNOWN
     * @return one id from {@link #ALL_IDS}
     */
    public static String idFor(ToxicClass toxicClass)
    {
        ToxicClass cls = toxicClass == null ? ToxicClass.UNKNOWN : toxicClass;
        return switch (cls)
        {
            case CORROSIVE_GAS -> CHEMICAL_BURN;
            case NERVE_AGENT -> NERVE_AGENT;
            case FLUORIDE -> FLUORIDE;
            case PULMONARY_IRRITANT -> IRRITANT;
            case ASPHYXIANT, SYSTEMIC_POISON, UNKNOWN -> CHEMICAL_POISON;
        };
    }

    /**
     * Normalises a caller-supplied id: bare paths get the {@code chemical}
     * namespace, surrounding whitespace is ignored and an invalid resource
     * location becomes {@link #GENERIC}. The registry lookup still decides
     * whether a syntactically valid id actually exists.
     */
    public static String canonicalId(String id)
    {
        if (id == null) return GENERIC;
        String value = id.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) return GENERIC;
        if (value.indexOf(':') < 0) value = "chemical:" + value;
        ResourceLocation location = ResourceLocation.tryParse(value);
        if (location == null || location.getPath().isEmpty()) return GENERIC;
        return location.toString();
    }

    /**
     * The key requested by an id (already normalised, so a garbage id asks for
     * the generic key instead of an invalid one).
     */
    public static ResourceKey<DamageType> keyFor(String id)
    {
        return ResourceKey.create(DAMAGE_TYPE_REGISTRY,
                ResourceLocation.tryParse(canonicalId(id)));
    }

    /**
     * The registry fallback rule, split out so the JUnit suite can assert it
     * without a live server: a requested key whose registry entry is missing
     * becomes {@link #GENERIC_KEY}.
     */
    public static ResourceKey<DamageType> registeredOrGeneric(ResourceKey<DamageType> requested,
                                                              boolean registered)
    {
        return requested != null && registered ? requested : GENERIC_KEY;
    }

    /**
     * Builds the damage source from the level's damage-type registry.
     *
     * @param level live level (server or client registry access)
     * @param id    bare chemical id ({@code chemical_poison}) or a full
     *              resource location ({@code chemical:chemical_poison});
     *              unknown ids fall back to {@code minecraft:generic}
     * @param cause entity credited for the kill, or null for an accident
     * @return the damage source, never null
     */
    public static DamageSource source(Level level, String id, Entity cause)
    {
        if (level == null)
            throw new IllegalArgumentException("a level is required to resolve a damage type");
        ResourceKey<DamageType> requested = keyFor(id);
        var registry = level.registryAccess().registryOrThrow(DAMAGE_TYPE_REGISTRY);
        ResourceKey<DamageType> resolved = registeredOrGeneric(
                requested, registry.getHolder(requested).isPresent());
        return new DamageSource(registry.getHolderOrThrow(resolved), cause);
    }

    /** Convenience overload for damage with no credited attacker. */
    public static DamageSource source(Level level, String id)
    {
        return source(level, id, null);
    }

    /** Class-based convenience overload. */
    public static DamageSource source(Level level, ToxicClass toxicClass, Entity cause)
    {
        return source(level, idFor(toxicClass), cause);
    }

    /** Class-based convenience overload with no credited attacker. */
    public static DamageSource source(Level level, ToxicClass toxicClass)
    {
        return source(level, idFor(toxicClass), null);
    }

    /** Canonical chemical-burn source (acid puddles, corrosive splashes). */
    public static DamageSource chemicalBurn(Level level)
    {
        return source(level, CHEMICAL_BURN, null);
    }
}
