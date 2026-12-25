package com.chemical.item;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.util.ContainerItemBehavior;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.common.crafting.AbstractIngredient;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.IIngredientSerializer;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.stream.Stream;

/**
 * Crafting ingredient that matches any chemical container item holding at
 * least {@code grams} of one substance.
 *
 * <p>The mod stores fluid contents in the item NBT written by
 * {@link ContainerItemBehavior} ({@code container -> contents[] -> id/mass}), so
 * a normal vanilla/Forge ingredient cannot express "a beaker with 10 g of ethyl
 * acetate in it". This ingredient reads that NBT directly:</p>
 *
 * <pre>{ "type": "chemical:substance", "substance": "ethyl_acetate", "grams": 10 }</pre>
 *
 * <p>It is used by the survival recipe of {@code chemical:protective_coating}:
 * the coating is cured from ethyl acetate made by the P3.4 ethyl-acetate
 * production line. The representative stack handed to JEI is a filled reagent
 * bottle, so the recipe page shows the substance requirement.</p>
 */
public final class SubstanceIngredient extends AbstractIngredient
{
    /** Registry id of the ingredient serializer / JSON type. */
    public static final ResourceLocation ID = new ResourceLocation("chemical", "substance");
    private static final String CONTAINER_TAG = "container";
    private static final String CONTENTS_TAG = "contents";
    private static final String REPRESENTATIVE_APPARATUS = "reagent_bottle";
    private static final int REPRESENTATIVE_CAPACITY_ML = 1000;

    private final String substance;
    /** V7.2b: when set, any substance the use layer lists under this use id matches. */
    private final String use;
    private final double grams;
    /** Lazy JEI display stack: building an ItemStack needs the game registry. */
    private volatile ItemStack[] displayItems;

    private SubstanceIngredient(String substance, String use, double grams)
    {
        // The representative display stack is built lazily in getItems(): a
        // custom ingredient must also be constructible while recipe JSON is
        // parsed before the item registry is available (unit tests).
        super();
        this.substance = substance == null ? "" : substance.trim();
        this.use = use == null ? "" : use.trim().toLowerCase(Locale.ROOT);
        this.grams = grams;
    }

    /** Registers the JSON/network serializer (called once per mod instance). */
    public static void registerSerializer()
    {
        CraftingHelper.register(ID, Serializer.INSTANCE);
    }

    public String substance()
    {
        return substance;
    }

    /** V7.2b use id filter ({@code "explosive"}), empty when matching one substance. */
    public String use()
    {
        return use;
    }

    public double grams()
    {
        return grams;
    }

    /** Representative filled-bottle stack shown by JEI; built on first use. */
    @Override
    public ItemStack[] getItems()
    {
        // P3b-2: the representative filled reagent bottle only exists while
        // that apparatus has an active definition; otherwise show no item.
        if (com.chemical.apparatus.ApparatusRegistry.get(REPRESENTATIVE_APPARATUS).isEmpty())
            return new ItemStack[0];
        ItemStack[] cached = displayItems;
        if (cached == null)
        {
            String representative = use.isEmpty() ? substance : firstSubstanceWithUse(use);
            cached = representative.isEmpty()
                    ? new ItemStack[0]
                    : new ItemStack[] { filledBottle(representative, grams) };
            displayItems = cached;
        }
        return cached.clone();
    }

    /** First loaded substance (sorted id) whose inferred uses contain {@code useId}. */
    private static String firstSubstanceWithUse(String useId)
    {
        for (com.chemical.api.Substance candidate : SubstanceManager.sorted())
        {
            if (com.chemical.core.usecase.UseInference.infer(candidate).hasUse(useId))
                return candidate.id();
        }
        return "";
    }

    /** A reagent bottle whose NBT holds the requested substance, for JEI. */
    private static ItemStack filledBottle(String substance, double grams)
    {
        ItemStack stack = ContainerItemBehavior.makeStack(REPRESENTATIVE_APPARATUS,
                REPRESENTATIVE_CAPACITY_ML);
        CompoundTag container = stack.getOrCreateTagElement(CONTAINER_TAG);
        ListTag contents = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("id", substance);
        entry.putDouble("mass", grams);
        entry.putDouble("purity", 1.0);
        entry.putBoolean("dissolved", false);
        entry.putBoolean("ground", false);
        contents.add(entry);
        container.put(CONTENTS_TAG, contents);
        return stack;
    }

    /** Total mass (g) of {@code substance} held by the item NBT; 0 when absent. */
    public static double heldGrams(@Nullable ItemStack stack, String substance)
    {
        return stack == null ? 0.0 : heldGrams(stack.getTagElement(CONTAINER_TAG), substance);
    }

    /** Total mass (g) of {@code substance} held by a {@code container} NBT tag. */
    public static double heldGrams(@Nullable CompoundTag container, String substance)
    {
        if (container == null || substance == null) return 0.0;
        ListTag contents = container.getList(CONTENTS_TAG, CompoundTag.TAG_COMPOUND);
        double total = 0.0;
        for (int index = 0; index < contents.size(); index++)
        {
            CompoundTag entry = contents.getCompound(index);
            if (!substance.equals(entry.getString("id"))) continue;
            double mass = entry.getDouble("mass");
            if (Double.isFinite(mass) && mass > 0.0) total += mass;
        }
        return total;
    }

    /**
     * Total mass (g) of every substance whose V7.2b inferred uses contain
     * {@code useId}. This is the "any explosive component" side of the
     * ingredient: the container can hold one or more qualifying substances and
     * their masses are summed.
     */
    public static double heldUseGrams(@Nullable CompoundTag container, String useId)
    {
        if (container == null || useId == null || useId.isBlank()) return 0.0;
        ListTag contents = container.getList(CONTENTS_TAG, CompoundTag.TAG_COMPOUND);
        double total = 0.0;
        for (int index = 0; index < contents.size(); index++)
        {
            CompoundTag entry = contents.getCompound(index);
            String id = entry.getString("id");
            if (id == null || id.isBlank()) continue;
            double mass = entry.getDouble("mass");
            if (!Double.isFinite(mass) || mass <= 0.0) continue;
            var found = SubstanceManager.get(id);
            if (found.isEmpty()) continue;
            if (com.chemical.core.usecase.UseInference.infer(found.get()).hasUse(useId))
                total += mass;
        }
        return total;
    }

    /** True when a parsed {@code container} tag holds at least {@code grams}. */
    public static boolean matches(@Nullable CompoundTag container, String substance, double grams)
    {
        return heldGrams(container, substance) + 1.0e-9 >= grams;
    }

    /** True when the container holds at least {@code grams} of a use-matching substance. */
    public static boolean matchesUse(@Nullable CompoundTag container, String useId, double grams)
    {
        return heldUseGrams(container, useId) + 1.0e-9 >= grams;
    }

    @Override
    public boolean test(@Nullable ItemStack input)
    {
        if (input == null || input.isEmpty()) return false;
        CompoundTag container = input.getTagElement(CONTAINER_TAG);
        return use.isEmpty() ? matches(container, substance, grams)
                : matchesUse(container, use, grams);
    }

    @Override
    public boolean isSimple()
    {
        return false;
    }

    @Override
    public IIngredientSerializer<? extends Ingredient> getSerializer()
    {
        return Serializer.INSTANCE;
    }

    @Override
    public com.google.gson.JsonElement toJson()
    {
        JsonObject json = new JsonObject();
        json.addProperty("type", ID.toString());
        if (use.isEmpty()) json.addProperty("substance", substance);
        else json.addProperty("use", use);
        json.addProperty("grams", grams);
        return json;
    }

    @Override
    public String toString()
    {
        String requirement = use.isEmpty() ? substance : "use=" + use;
        return "SubstanceIngredient[" + requirement + " >= "
                + String.format(Locale.ROOT, "%.3f", grams) + " g]";
    }

    /** JSON + network serializer of the ingredient. */
    public static final class Serializer implements IIngredientSerializer<SubstanceIngredient>
    {
        public static final Serializer INSTANCE = new Serializer();

        @Override
        public SubstanceIngredient parse(JsonObject json)
        {
            String substance = GsonHelper.getAsString(json, "substance", "").trim();
            String use = GsonHelper.getAsString(json, "use", "").trim();
            if (substance.isEmpty() && use.isEmpty())
                throw new JsonSyntaxException(
                        "chemical:substance ingredient needs a 'substance' id or a 'use' filter");
            if (!substance.isEmpty() && !use.isEmpty())
                throw new JsonSyntaxException(
                        "chemical:substance ingredient must use either 'substance' or 'use', not both");
            double grams = GsonHelper.getAsDouble(json, "grams", 1.0);
            if (!Double.isFinite(grams) || grams <= 0.0)
                throw new JsonSyntaxException("chemical:substance 'grams' must be a positive number");
            return new SubstanceIngredient(substance, use, grams);
        }

        @Override
        public SubstanceIngredient parse(FriendlyByteBuf buffer)
        {
            String substance = buffer.readUtf(128);
            String use = buffer.readUtf(128);
            double grams = buffer.readDouble();
            return new SubstanceIngredient(substance, use, grams);
        }

        @Override
        public void write(FriendlyByteBuf buffer, SubstanceIngredient ingredient)
        {
            buffer.writeUtf(ingredient.substance, 128);
            buffer.writeUtf(ingredient.use, 128);
            buffer.writeDouble(ingredient.grams);
        }
    }
}
