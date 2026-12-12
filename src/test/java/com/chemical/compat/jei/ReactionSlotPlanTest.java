package com.chemical.compat.jei;

import com.chemical.reaction.Reaction;
import com.chemical.reaction.Reaction.Amount;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V5.2: the JEI reaction page now has real input/catalyst/output slots. The
 * mapping from {@link Reaction} to slots is a pure record read, so these
 * assertions run without a Minecraft client and without game bootstrap; only
 * the display-stack fallback test boots the vanilla registry, because it needs
 * to prove that a missing item returns text instead of throwing.
 */
class ReactionSlotPlanTest
{
    private static final double EPS = 1.0e-9;

    @Test
    void inputsBecomeInputSlotsInJsonOrder()
    {
        ReactionSlotPlan.Plan plan = ReactionSlotPlan.of(reaction(
                List.of(amount("ethanol", 46.0, 0.8), amount("acetic_acid", 60.0, 0.0)),
                List.of(amount("sulfuric_acid", 1.0, 0.9)),
                List.of(amount("ethyl_acetate", 88.0, 0.9), amount("water", 18.0, 0.95))));

        assertEquals(2, plan.inputs().size());
        assertEquals(List.of("ethanol", "acetic_acid"), ids(plan.inputs()));
        assertEquals("ethanol", plan.inputs().get(0).id());
        assertEquals(46.0, plan.inputs().get(0).grams(), EPS);
        assertEquals(0.8, plan.inputs().get(0).purity(), EPS);
        assertEquals(ReactionSlotPlan.Role.INPUT, plan.inputs().get(0).role());
        assertEquals(ReactionSlotPlan.Role.INPUT, plan.inputs().get(1).role());
    }

    @Test
    void multipleCatalystsKeepTheirOrderAndRole()
    {
        ReactionSlotPlan.Plan plan = ReactionSlotPlan.of(reaction(
                List.of(amount("ethanol", 46.0, 0.0)),
                List.of(amount("sulfuric_acid", 1.0, 0.9),
                        amount("phosphoric_acid", 2.0, 0.5),
                        amount("sodium_hydroxide", 3.0, 0.0)),
                List.of(amount("ethyl_acetate", 88.0, 0.9))));

        assertEquals(3, plan.catalysts().size());
        assertEquals(List.of("sulfuric_acid", "phosphoric_acid", "sodium_hydroxide"),
                ids(plan.catalysts()));
        assertEquals(3, plan.slots(ReactionSlotPlan.Role.CATALYST).size());
        assertEquals(ReactionSlotPlan.Role.CATALYST, plan.catalysts().get(2).role());
        assertEquals(3.0, plan.catalysts().get(2).grams(), EPS);
    }

    @Test
    void outputsBecomeOutputSlotsInJsonOrder()
    {
        ReactionSlotPlan.Plan plan = ReactionSlotPlan.of(reaction(
                List.of(amount("sodium_hypochlorite", 74.44, 0.05),
                        amount("hydrochloric_acid", 72.92, 0.05)),
                List.of(),
                List.of(amount("chlorine", 70.9, 0.9),
                        amount("sodium_chloride", 58.44, 0.9),
                        amount("water", 18.0, 0.9))));

        assertEquals(3, plan.outputs().size());
        assertEquals(List.of("chlorine", "sodium_chloride", "water"), ids(plan.outputs()));
        assertEquals(ReactionSlotPlan.Role.OUTPUT, plan.outputs().get(0).role());
        assertEquals(0.9, plan.outputs().get(0).purity(), EPS);
        assertEquals(3, plan.slots(ReactionSlotPlan.Role.OUTPUT).size());
    }

    @Test
    void reactionWithoutAmountsHasEmptySlotGroups()
    {
        ReactionSlotPlan.Plan plan = ReactionSlotPlan.of(reaction(
                List.of(), List.of(), List.of()));

        assertTrue(plan.inputs().isEmpty());
        assertTrue(plan.catalysts().isEmpty());
        assertTrue(plan.outputs().isEmpty());
        assertTrue(plan.slots(ReactionSlotPlan.Role.INPUT).isEmpty());
        assertTrue(ReactionSlotPlan.of(null).inputs().isEmpty());
    }

    @Test
    void slotLabelAndDisplayPurityFallBackToTextDefaults()
    {
        ReactionSlotPlan.Slot noMinimum = new ReactionSlotPlan.Slot(
                ReactionSlotPlan.Role.INPUT, "ethanol", 46.0, 0.0);
        assertEquals("ethanol 46.0 g", noMinimum.label());
        assertEquals(1.0, noMinimum.displayPurity(), EPS);

        ReactionSlotPlan.Slot declared = new ReactionSlotPlan.Slot(
                ReactionSlotPlan.Role.OUTPUT, "ethyl_acetate", 88.0, 0.9);
        assertEquals(0.9, declared.displayPurity(), EPS);
    }

    @Test
    void missingDisplayItemFallsBackToTextWithoutThrowing() throws ReflectiveOperationException
    {
        // A plain JUnit JVM has no chemical items registered; make the vanilla
        // registry usable and prove the display path returns "no item" instead
        // of throwing on the JEI page.
        com.chemical.TestBootstrap.bootstrapOnce();
        ReactionSlotPlan.Slot slot = new ReactionSlotPlan.Slot(
                ReactionSlotPlan.Role.OUTPUT, "ethyl_acetate", 88.0, 0.9);

        ItemStack stack = assertDoesNotThrow(() -> ReactionSlotPlan.itemStack(slot));
        assertTrue(stack.isEmpty(), "chemical:reagent_bottle is not registered in a plain test JVM");
        assertFalse(slot.label().isEmpty());

        ItemStack nullSlot = assertDoesNotThrow(() -> ReactionSlotPlan.itemStack(null));
        assertTrue(nullSlot.isEmpty());
        ItemStack emptyId = assertDoesNotThrow(() -> ReactionSlotPlan.itemStack(
                new ReactionSlotPlan.Slot(ReactionSlotPlan.Role.INPUT, "", 1.0, 0.0)));
        assertTrue(emptyId.isEmpty());
    }

    private static List<String> ids(List<ReactionSlotPlan.Slot> slots)
    {
        return slots.stream().map(ReactionSlotPlan.Slot::id).toList();
    }

    private static Amount amount(String id, double grams, double purity)
    {
        return new Amount(id, grams, purity, 1.0, "container");
    }

    private static Reaction reaction(List<Amount> inputs, List<Amount> catalysts,
                                     List<Amount> outputs)
    {
        return new Reaction("v52_slot_test", "Slot test", "Slot test", "none",
                inputs, catalysts, List.of("REACTOR"), 20.0, 200.0,
                false, false, false, 100, 0.0, null, null, outputs, 0,
                List.of(), List.of());
    }
}
