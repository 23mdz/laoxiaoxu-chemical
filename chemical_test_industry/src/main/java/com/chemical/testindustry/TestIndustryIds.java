package com.chemical.testindustry;

/**
 * Stable ids and resource locations of the independent V17 test addon.
 *
 * <p>Everything the addon owns is namespaced {@code chemical_test_industry};
 * the only foreign ids it names are the public Chemical ids it consumes
 * ({@code chemical:water} in the ownership layer and the built-in
 * {@code water} species in the flowsheet layer).</p>
 */
public final class TestIndustryIds
{
    /** Forge mod id and ownership namespace of the addon. */
    public static final String MOD_ID = "chemical_test_industry";
    /** Owner string used in every API registration. */
    public static final String OWNER = MOD_ID;

    /** New base substance owned by the addon. */
    public static final String SUBSTANCE_DISTILLATE = MOD_ID + ":retort_distillate";
    /** New device type owned by the addon. */
    public static final String DEVICE_RETORT = MOD_ID + ":retort";
    /** New solver owned by the addon. */
    public static final String SOLVER_SINGLE_PASS = MOD_ID + ":single_pass";

    /** Block/item/block-entity/menu path of the minimal world-device example. */
    public static final String WORLD_DEVICE_EXAMPLE = MOD_ID + ":example_device";
    /** Action id owned by the example world device (same namespace as its device id). */
    public static final String WORLD_DEVICE_ACTION_SET_LEVEL = MOD_ID + ":set_level";

    /** Device model ids (the {@code DeviceModelProvider} grammar has no colon). */
    public static final String MODEL_RETORT = MOD_ID + ".retort";
    /** Feed model id. */
    public static final String MODEL_WATER_FEED = MOD_ID + ".water_feed";
    /** Sink model id. */
    public static final String MODEL_SINK = MOD_ID + ".sink";

    /** Ownership-layer projection of Chemical's built-in {@code water} substance. */
    public static final String CHEMICAL_WATER_OWNERSHIP_ID = "chemical:water";
    /** Built-in runtime species id of Chemical water (data/chemical/substances/builtin.json). */
    public static final String BUILTIN_WATER_SPECIES = "water";

    /** Attribute key/value the addon adds to the Chemical-owned water definition. */
    public static final String EXTENSION_GRADE_KEY = "testindustry_grade";
    /** Grade value of the extension. */
    public static final String EXTENSION_GRADE_VALUE = "retort_feed";
    /** Tag key of the extension. */
    public static final String EXTENSION_TAG_KEY = "testindustry_distillable";
    /** Tag value of the extension. */
    public static final String EXTENSION_TAG_VALUE = "true";

    /** Species property added to Chemical's built-in water by a property provider. */
    public static final String PROPERTY_DISTILLABILITY = "testindustry_distillability";

    /** Port names of the retort; each direction and phase is explicit. */
    public static final String PORT_LIQUID_IN = "liquid_in";
    /** Gas input port. */
    public static final String PORT_GAS_IN = "gas_in";
    /** Liquid output port. */
    public static final String PORT_LIQUID_OUT = "liquid_out";
    /** Gas output port. */
    public static final String PORT_GAS_OUT = "gas_out";
    /** Output port of the water feed model. */
    public static final String FEED_OUT = "liquid_out";

    /** Bundled, data-driven research records (independent of Chemical's research system). */
    public static final String RESEARCH_RECORDS = "data/chemical_test_industry/research/records.json";

    private TestIndustryIds()
    {
    }
}
