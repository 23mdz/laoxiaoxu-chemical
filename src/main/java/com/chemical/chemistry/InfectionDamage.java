package com.chemical.chemistry;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.level.Level;

/**
 * V1.3b damage sources backed by the shipped datapack entries
 * {@code data/chemical/damage_type/infection.json} and
 * {@code data/chemical/damage_type/chemical_burn.json}.
 *
 * <p>The infection source carries {@code message_id = chemical.infection}, so
 * the death message is the standard {@code death.attack.chemical.infection}
 * translation key (design §3.6). The chemical-burn source is the canonical
 * {@code chemical:chemical_burn} source that wound classification looks for;
 * ordinary acid puddles still deal {@code minecraft:magic} damage in P3.5, so
 * {@code item.InfectionState} also recognises magic damage taken while standing
 * in an acid puddle.</p>
 */
public final class InfectionDamage
{
    /** Datapack damage type behind infection symptom damage (death message source). */
    public static final ResourceKey<DamageType> INFECTION = key("infection");
    /** Datapack damage type behind chemical burns. */
    public static final ResourceKey<DamageType> CHEMICAL_BURN = key("chemical_burn");

    private InfectionDamage()
    {
    }

    /** Infection symptom damage; this never re-triggers infection itself. */
    public static DamageSource infection(Level level)
    {
        return source(level, INFECTION);
    }

    /** Canonical chemical-burn wound. */
    public static DamageSource chemicalBurn(Level level)
    {
        return source(level, CHEMICAL_BURN);
    }

    private static DamageSource source(Level level, ResourceKey<DamageType> key)
    {
        Holder<DamageType> holder = level.registryAccess()
                .registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(key);
        return new DamageSource(holder);
    }

    private static ResourceKey<DamageType> key(String path)
    {
        return ResourceKey.create(Registries.DAMAGE_TYPE,
                ResourceLocation.tryParse("chemical:" + path));
    }
}
