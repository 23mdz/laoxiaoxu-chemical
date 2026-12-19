package com.chemical.compat.jei;

import java.util.ArrayList;
import java.util.List;

/**
 * V21.1: pure-Java description of how the Chemical Substances JEI category is
 * reached.
 *
 * <p>JEI only offers a recipe category for an item when that item is
 * registered as a recipe catalyst (or appears as an ingredient of one of the
 * category's recipes). The substance page is slot-less text, so without a
 * catalyst the category was unreachable in JEI 15 and the V16 routes row was
 * never visible.</p>
 *
 * <p>V21.2: JEI keeps only the 36 apparatus <em>family</em> items in the
 * ingredient list; the legacy variant items are removed at runtime, so the
 * single legacy {@code chemical:reagent_bottle} catalyst from V21.1 was not a
 * reliable entry point. Every real container family is registered instead
 * (beaker, flask, test tube, bottle, gas collecting bottle, ...), plus the
 * legacy reagent bottle that players still hold in older saves and that
 * commands give out.</p>
 *
 * <p>Kept free of JEI and Minecraft types so JUnit can assert the entry point
 * without JEI on the test classpath.</p>
 */
public final class SubstancePageAccess
{
    /** Recipe type id registered as {@code SUBSTANCE_TYPE}. */
    public static final String CATEGORY_ID = "chemical:substance";
    /** Apparatus id of the legacy item whose JEI uses list opens the substance pages. */
    public static final String CATALYST_APPARATUS_ID = "reagent_bottle";
    /** Registry id of that legacy catalyst item. */
    public static final String CATALYST_ITEM_ID = "chemical:" + CATALYST_APPARATUS_ID;
    /**
     * V21.2: every real substance container registered as a catalyst of the
     * category. Family ids stay visible in JEI; {@code reagent_bottle} is the
     * legacy variant that commands and old saves still hand out.
     */
    public static final List<String> CATALYST_APPARATUS_IDS = List.of(
            "beaker", "flask", "test_tube", "bottle", "gas_bottle", "reagent_bottle",
            "retort", "dish", "cylinder");

    private SubstancePageAccess()
    {
    }

    public static String categoryTypeId()
    {
        return CATEGORY_ID;
    }

    public static String catalystItemId()
    {
        return CATALYST_ITEM_ID;
    }

    /** V21.2: registry id of the item for an apparatus id. */
    public static String catalystItemId(String apparatusId)
    {
        return "chemical:" + apparatusId;
    }

    /** V21.2: apparatus ids whose items are registered as substance catalysts, in order. */
    public static List<String> catalystApparatusIds()
    {
        return CATALYST_APPARATUS_IDS;
    }

    /** V21.2: registry ids of the catalyst items, same order as {@link #catalystApparatusIds()}. */
    public static List<String> catalystItemIds()
    {
        List<String> ids = new ArrayList<>(CATALYST_APPARATUS_IDS.size());
        for (String apparatusId : CATALYST_APPARATUS_IDS) ids.add(catalystItemId(apparatusId));
        return List.copyOf(ids);
    }

    /** Developer-facing description used in tests and the V21.2 report. */
    public static String entryPointDescription()
    {
        return "JEI: press U on " + CATALYST_ITEM_ID + " (or another substance container) to open "
                + CATEGORY_ID;
    }
}
