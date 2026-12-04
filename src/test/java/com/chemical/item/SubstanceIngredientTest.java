package com.chemical.item;

import com.google.gson.JsonObject;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests of the {@code chemical:substance} crafting ingredient used by the
 * survival recipe of the protective coating (P3.4-C).
 *
 * <p>Only the NBT/JSON layer is exercised: the item itself is a plain item and
 * the container contents live in the same {@code container -> contents[]} tag
 * that {@code ContainerItemBehavior} writes, so the matcher can be tested
 * without a running game.</p>
 */
class SubstanceIngredientTest
{
    private static CompoundTag containerHolding(String substanceId, double grams)
    {
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", 1_000);
        container.putDouble("temperature", 20.0);
        container.putBoolean("sealed", false);
        ListTag contents = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("id", substanceId);
        entry.putDouble("mass", grams);
        entry.putDouble("purity", 1.0);
        entry.putBoolean("dissolved", false);
        entry.putBoolean("ground", false);
        contents.add(entry);
        container.put("contents", contents);
        return container;
    }

    @Test
    void readsTheMassOfTheRequestedSubstanceFromTheContainerTag()
    {
        CompoundTag container = containerHolding("ethyl_acetate", 42.5);
        assertEquals(42.5, SubstanceIngredient.heldGrams(container, "ethyl_acetate"), 1.0e-9);
    }

    @Test
    void missingContainerOrSubstanceHoldsNothing()
    {
        CompoundTag container = containerHolding("ethyl_acetate", 42.5);
        assertEquals(0.0, SubstanceIngredient.heldGrams((CompoundTag) null, "ethyl_acetate"), 0.0);
        assertEquals(0.0, SubstanceIngredient.heldGrams(container, "water"), 0.0);
        assertEquals(0.0, SubstanceIngredient.heldGrams(new CompoundTag(), "ethyl_acetate"), 0.0);
    }

    @Test
    void multipleEntriesOfTheSameSubstanceAreSummed()
    {
        CompoundTag container = containerHolding("ethyl_acetate", 6.0);
        ListTag contents = container.getList("contents", CompoundTag.TAG_COMPOUND);
        CompoundTag second = new CompoundTag();
        second.putString("id", "ethyl_acetate");
        second.putDouble("mass", 4.0);
        contents.add(second);
        container.put("contents", contents);
        assertEquals(10.0, SubstanceIngredient.heldGrams(container, "ethyl_acetate"), 1.0e-9);
    }

    @Test
    void matchesOnlyWhenTheHeldMassReachesTheRequirement()
    {
        CompoundTag container = containerHolding("ethyl_acetate", 10.0);
        assertTrue(SubstanceIngredient.matches(container, "ethyl_acetate", 10.0));
        assertTrue(SubstanceIngredient.matches(container, "ethyl_acetate", 9.5));
        assertFalse(SubstanceIngredient.matches(container, "ethyl_acetate", 10.5));
        assertFalse(SubstanceIngredient.matches(container, "water", 1.0));
    }

    @Test
    void jsonSerializerRoundTripsSubstanceAndMass()
    {
        JsonObject json = new JsonObject();
        json.addProperty("substance", "ethyl_acetate");
        json.addProperty("grams", 10.0);
        SubstanceIngredient ingredient = SubstanceIngredient.Serializer.INSTANCE.parse(json);
        assertEquals("ethyl_acetate", ingredient.substance());
        assertEquals(10.0, ingredient.grams(), 1.0e-9);
        assertFalse(ingredient.isSimple());
        JsonObject written = ingredient.toJson().getAsJsonObject();
        assertEquals("chemical:substance", written.get("type").getAsString());
        assertEquals("ethyl_acetate", written.get("substance").getAsString());
        assertEquals(10.0, written.get("grams").getAsDouble(), 1.0e-9);
    }

    @Test
    void jsonSerializerRejectsInvalidRequirements()
    {
        JsonObject missingSubstance = new JsonObject();
        missingSubstance.addProperty("grams", 10.0);
        assertThrows(RuntimeException.class,
                () -> SubstanceIngredient.Serializer.INSTANCE.parse(missingSubstance));
        JsonObject negativeGrams = new JsonObject();
        negativeGrams.addProperty("substance", "ethyl_acetate");
        negativeGrams.addProperty("grams", -1.0);
        assertThrows(RuntimeException.class,
                () -> SubstanceIngredient.Serializer.INSTANCE.parse(negativeGrams));
    }
}
