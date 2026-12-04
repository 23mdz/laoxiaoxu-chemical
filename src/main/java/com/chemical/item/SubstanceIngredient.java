package com.chemical.item;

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
    private final double grams;
    /** Lazy JEI display stack: building an ItemStack needs the game registry. */
    private volatile ItemStack[] displayItems;

    private SubstanceIngredient(String substance, double grams)
    {
        // The representative display stack is built lazily in getItems(): a
        // custom ingredient must also be constructible while recipe JSON is
        // parsed before the item registry is available (unit tests).
        super();
        this.substance = substance;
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

    public double grams()
    {
        return grams;
    }

    /** Representative filled-bottle stack shown by JEI; built on first use. */
    @Override
    public ItemStack[] getItems()
    {
        ItemStack[] cached = displayItems;
        if (cached == null)
        {
            cached = new ItemStack[] { filledBottle(substance, grams) };
            displayItems = cached;
        }
        return cached.clone();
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

    /** True when a parsed {@code container} tag holds at least {@code grams}. */
    public static boolean matches(@Nullable CompoundTag container, String substance, double grams)
    {
        return heldGrams(container, substance) + 1.0e-9 >= grams;
    }

    @Override
    public boolean test(@Nullable ItemStack input)
    {
        return input != null && !input.isEmpty()
                && matches(input.getTagElement(CONTAINER_TAG), substance, grams);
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
        json.addProperty("substance", substance);
        json.addProperty("grams", grams);
        return json;
    }

    @Override
    public String toString()
    {
        return "SubstanceIngredient[" + substance + " >= "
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
            if (substance.isEmpty())
                throw new JsonSyntaxException("chemical:substance ingredient needs a 'substance' id");
            double grams = GsonHelper.getAsDouble(json, "grams", 1.0);
            if (!Double.isFinite(grams) || grams <= 0.0)
                throw new JsonSyntaxException("chemical:substance 'grams' must be a positive number");
            return new SubstanceIngredient(substance, grams);
        }

        @Override
        public SubstanceIngredient parse(FriendlyByteBuf buffer)
        {
            String substance = buffer.readUtf(128);
            double grams = buffer.readDouble();
            return new SubstanceIngredient(substance, grams);
        }

        @Override
        public void write(FriendlyByteBuf buffer, SubstanceIngredient ingredient)
        {
            buffer.writeUtf(ingredient.substance, 128);
            buffer.writeDouble(ingredient.grams);
        }
    }
}
