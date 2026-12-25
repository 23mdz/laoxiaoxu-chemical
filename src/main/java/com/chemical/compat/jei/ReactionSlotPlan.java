package com.chemical.compat.jei;

import com.chemical.ChemicalRegistries;
import com.chemical.reaction.Reaction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V5.2: pure reaction -> JEI slot mapping.
 *
 * <p>{@link #of(Reaction)} only reads the reaction record, so the slot list can
 * be asserted without a Minecraft client (or even a bootstrapped game
 * registry). {@link #itemStack(Slot)} is the display side: every amount is shown
 * as the {@code reagent_bottle} apparatus whose {@code container -> contents[]}
 * NBT holds the substance id, mass and purity. That NBT shape is the same one
 * {@link com.chemical.item.SubstanceIngredient} writes for its crafting
 * ingredient display stack, so the JEI page and the crafting page describe a
 * substance requirement the same way.</p>
 *
 * <p>An amount without a display item (item registry unavailable, e.g. in a
 * unit test or with a broken pack) is not an error: {@link #itemStack(Slot)}
 * returns {@link ItemStack#EMPTY} and the category draws
 * {@link Slot#label()} as text instead, so an information page can never crash
 * the game.</p>
 */
public final class ReactionSlotPlan
{
    /** Apparatus id used to display a substance that has no dedicated item. */
    public static final String REPRESENTATIVE_APPARATUS = "reagent_bottle";
    /** Capacity of the representative display bottle, in mL. */
    public static final int REPRESENTATIVE_CAPACITY_ML = 1000;

    private static final String CONTAINER_TAG = "container";
    private static final String CONTENTS_TAG = "contents";

    /** JEI role of one slot group; the JSON order inside a group is preserved. */
    public enum Role
    {
        INPUT,
        CATALYST,
        OUTPUT
    }

    /** One reaction amount, ready to be displayed in a slot. */
    public record Slot(Role role, String id, double grams, double purity)
    {
        /** Short text fallback ("ethanol 46.0 g"), also used when no item exists. */
        public String label()
        {
            return id + " " + String.format(Locale.ROOT, "%.1f g", grams);
        }

        /**
         * Assay written into the display NBT. {@code purity == 0} means "no
         * minimum declared" (inputs/catalysts), so the sample is shown as pure
         * rather than as a 0 % mixture.
         */
        public double displayPurity()
        {
            return purity > 0.0 ? purity : 1.0;
        }
    }

    /** Ordered slot groups of one reaction. */
    public record Plan(List<Slot> inputs, List<Slot> catalysts, List<Slot> outputs)
    {
        public Plan
        {
            inputs = inputs == null ? List.of() : List.copyOf(inputs);
            catalysts = catalysts == null ? List.of() : List.copyOf(catalysts);
            outputs = outputs == null ? List.of() : List.copyOf(outputs);
        }

        /** The slots of one group in reaction (JSON) order. */
        public List<Slot> slots(Role role)
        {
            return switch (role)
            {
                case INPUT -> inputs;
                case CATALYST -> catalysts;
                case OUTPUT -> outputs;
            };
        }
    }

    private ReactionSlotPlan()
    {
    }

    /** Maps the reaction inputs/catalysts/outputs to slot groups, order preserved. */
    public static Plan of(Reaction reaction)
    {
        if (reaction == null) return new Plan(List.of(), List.of(), List.of());
        return new Plan(convert(Role.INPUT, reaction.inputs()),
                convert(Role.CATALYST, reaction.catalysts()),
                convert(Role.OUTPUT, reaction.outputs()));
    }

    private static List<Slot> convert(Role role, List<Reaction.Amount> amounts)
    {
        if (amounts == null || amounts.isEmpty()) return List.of();
        List<Slot> slots = new ArrayList<>(amounts.size());
        for (Reaction.Amount amount : amounts)
        {
            if (amount == null) continue;
            slots.add(new Slot(role, amount.id(), amount.grams(), amount.purity()));
        }
        return slots;
    }

    /**
     * Display stack for a slot: a reagent bottle carrying the substance in its
     * container NBT. Returns {@link ItemStack#EMPTY} when no apparatus item is
     * registered (or building the stack fails for any other reason); callers
     * must then show {@link Slot#label()} as text instead of crashing.
     */
    public static ItemStack itemStack(Slot slot)
    {
        if (slot == null || slot.id() == null || slot.id().isEmpty())
            return ItemStack.EMPTY;
        // P3b-2: the representative reagent bottle is an official apparatus;
        // when it is not in the active catalog the page degrades to text.
        if (com.chemical.apparatus.ApparatusRegistry.get(REPRESENTATIVE_APPARATUS).isEmpty())
            return ItemStack.EMPTY;
        try
        {
            // Existing helper: per-id item when registered, generic apparatus otherwise.
            ItemStack stack = ChemicalRegistries.apparatusStack(REPRESENTATIVE_APPARATUS,
                    REPRESENTATIVE_CAPACITY_ML);
            if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;

            CompoundTag container = stack.getOrCreateTagElement(CONTAINER_TAG);
            ListTag contents = new ListTag();
            CompoundTag entry = new CompoundTag();
            entry.putString("id", slot.id());
            entry.putDouble("mass", Math.max(0.0, slot.grams()));
            entry.putDouble("purity", slot.displayPurity());
            entry.putBoolean("dissolved", false);
            entry.putBoolean("ground", false);
            contents.add(entry);
            container.put(CONTENTS_TAG, contents);
            return stack;
        }
        catch (RuntimeException | LinkageError e)
        {
            // The JEI page is display-only: a missing item registry (unit test,
            // broken pack) must fall back to text, never take the game down.
            return ItemStack.EMPTY;
        }
    }
}
