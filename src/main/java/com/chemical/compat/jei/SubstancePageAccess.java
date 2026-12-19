package com.chemical.compat.jei;

/**
 * V21.1: pure-Java description of how the Chemical Substances JEI category is
 * reached.
 *
 * <p>JEI only offers a recipe category for an item when that item is
 * registered as a recipe catalyst (or appears as an ingredient of one of the
 * category's recipes). The substance page is slot-less text, so without a
 * catalyst the category was unreachable in JEI 15 and the V16 routes row was
 * never visible. A full reagent bottle is the mod's substance container, so
 * pressing U on it lists the substance pages.</p>
 *
 * <p>Kept free of JEI and Minecraft types so JUnit can assert the entry point
 * without JEI on the test classpath.</p>
 */
public final class SubstancePageAccess
{
    /** Recipe type id registered as {@code SUBSTANCE_TYPE}. */
    public static final String CATEGORY_ID = "chemical:substance";
    /** Apparatus id of the item whose JEI uses list opens the substance pages. */
    public static final String CATALYST_APPARATUS_ID = "reagent_bottle";
    /** Registry id of that catalyst item. */
    public static final String CATALYST_ITEM_ID = "chemical:" + CATALYST_APPARATUS_ID;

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

    /** Developer-facing description used in tests and the V21.1 report. */
    public static String entryPointDescription()
    {
        return "JEI: press U on " + CATALYST_ITEM_ID + " to open " + CATEGORY_ID;
    }
}
