package com.chemical.testindustry;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceSpi;
import com.chemical.api.NamespacedId;
import com.chemical.api.SubstanceOwnership;
import com.chemical.testindustry.device.RetortDevice;
import com.chemical.testindustry.device.RetortModelProvider;
import com.chemical.testindustry.device.SinkModelProvider;
import com.chemical.testindustry.device.WaterFeedModelProvider;
import com.chemical.testindustry.extension.RetortPropertyProvider;
import com.chemical.testindustry.solver.SinglePassSolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Registers every public-API contribution of the addon.
 *
 * <p>All calls go through the V17 public surface:
 * {@code ChemicalApi.substances()}, {@code devices()}, {@code solvers()},
 * {@code ApiExtensions.registerDeviceModel} / {@code registerPropertyProvider}
 * and the ownership {@code extend} call. The method is idempotent so a
 * reload/duplicate common-setup cannot throw duplicate-id errors.</p>
 */
public final class TestIndustryContent
{
    private static final RetortDevice RETORT_DEVICE = new RetortDevice();
    private static final SinglePassSolver SOLVER = new SinglePassSolver();
    private static final RetortModelProvider RETORT_MODEL = new RetortModelProvider();
    private static final WaterFeedModelProvider WATER_FEED_MODEL = new WaterFeedModelProvider();
    private static final SinkModelProvider SINK_MODEL = new SinkModelProvider();
    private static final RetortPropertyProvider PROPERTY_PROVIDER = new RetortPropertyProvider();

    private static final Map<String, String> SUBSTANCE_ATTRIBUTES = Map.of(
            "formula", "H2O",
            "name_en", "Retort distillate",
            "role", "distilled-water",
            "state", "liquid",
            "tags", "solvent,purified");

    private static final Map<String, String> CHEMICAL_WATER_EXTENSION = Map.of(
            TestIndustryIds.EXTENSION_GRADE_KEY, TestIndustryIds.EXTENSION_GRADE_VALUE,
            TestIndustryIds.EXTENSION_TAG_KEY, TestIndustryIds.EXTENSION_TAG_VALUE);

    private static final List<String> MODEL_IDS = List.of(
            TestIndustryIds.MODEL_RETORT,
            TestIndustryIds.MODEL_WATER_FEED,
            TestIndustryIds.MODEL_SINK);

    /**
     * Outcome of one ensure-registered pass.
     *
     * @param substanceId             addon substance id
     * @param deviceId               addon device id
     * @param solverId               addon solver id
     * @param modelIds               registered device-model ids
     * @param chemicalBaseExtended   true when the Chemical-owned base was extended
     * @param propertyProviderPresent true when the property provider is registered
     * @param warnings               non-fatal notes (for example a skipped extension when the
     *                               Chemical base is missing on an older API build)
     */
    public record Registration(String substanceId, String deviceId, String solverId,
                               List<String> modelIds, boolean chemicalBaseExtended,
                               boolean propertyProviderPresent, List<String> warnings)
    {
    }

    private TestIndustryContent()
    {
    }

    /** Registers (or verifies) every addon contribution. Idempotent. */
    public static Registration ensureRegistered()
    {
        ChemicalApi.requireVersion("1.1.0");
        List<String> warnings = new ArrayList<>();

        NamespacedId substanceId = NamespacedId.parse(TestIndustryIds.SUBSTANCE_DISTILLATE);
        if (ChemicalApi.substances().find(substanceId).isEmpty())
            ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                    TestIndustryIds.SUBSTANCE_DISTILLATE, TestIndustryIds.OWNER, SUBSTANCE_ATTRIBUTES));

        NamespacedId solverId = NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS);
        if (ChemicalApi.solvers().find(solverId).isEmpty())
            ChemicalApi.solvers().register(SOLVER);

        if (ApiExtensions.deviceModel(TestIndustryIds.MODEL_RETORT).isEmpty()
                && !ApiExtensions.registerDeviceModel(RETORT_MODEL))
            warnings.add("device model '" + TestIndustryIds.MODEL_RETORT + "' was already registered");
        if (ApiExtensions.deviceModel(TestIndustryIds.MODEL_WATER_FEED).isEmpty()
                && !ApiExtensions.registerDeviceModel(WATER_FEED_MODEL))
            warnings.add("device model '" + TestIndustryIds.MODEL_WATER_FEED + "' was already registered");
        if (ApiExtensions.deviceModel(TestIndustryIds.MODEL_SINK).isEmpty()
                && !ApiExtensions.registerDeviceModel(SINK_MODEL))
            warnings.add("device model '" + TestIndustryIds.MODEL_SINK + "' was already registered");

        // V17.1: RetortDevice.modelId() binds this device type to
        // MODEL_RETORT, so the provider must be registered first.
        NamespacedId deviceId = NamespacedId.parse(TestIndustryIds.DEVICE_RETORT);
        if (ChemicalApi.devices().find(deviceId).isEmpty())
            ChemicalApi.devices().register(RETORT_DEVICE);

        if (!ApiExtensions.propertyProviders().contains(PROPERTY_PROVIDER))
            ApiExtensions.registerPropertyProvider(PROPERTY_PROVIDER);

        boolean extended = extendChemicalWater(warnings);
        return new Registration(TestIndustryIds.SUBSTANCE_DISTILLATE, TestIndustryIds.DEVICE_RETORT,
                TestIndustryIds.SOLVER_SINGLE_PASS, MODEL_IDS, extended,
                ApiExtensions.propertyProviders().contains(PROPERTY_PROVIDER), List.copyOf(warnings));
    }

    /**
     * Explicit cross-mod extension of the Chemical-owned ownership base.
     *
     * <p>Since V17.1 the base mod pre-registers its 208 shipped substances,
     * including {@code chemical:water}, so this call finds the base and adds
     * the addon's grade and tag keys under the addon's owner name. A missing
     * base is still reported as a warning rather than failing mod loading, so
     * the addon also works against an older API build.</p>
     */
    private static boolean extendChemicalWater(List<String> warnings)
    {
        NamespacedId base = NamespacedId.parse(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID);
        if (ChemicalApi.substances().find(base).isEmpty())
        {
            warnings.add("cross-mod extension skipped: '" + base
                    + "' is not registered in ChemicalApi.substances(); this Chemical build"
                    + " does not publish a namespaced ownership base for the built-in water");
            return false;
        }
        if (ChemicalApi.substances().extension(base, TestIndustryIds.OWNER).isPresent())
            return true;
        try
        {
            ChemicalApi.substances().extend(base, TestIndustryIds.OWNER, CHEMICAL_WATER_EXTENSION);
            return true;
        }
        catch (ApiContractException error)
        {
            warnings.add("cross-mod extension failed: " + error.getMessage());
            return false;
        }
    }

    /** The registered device type instance (also used by the block-entity ticker). */
    public static RetortDevice retortDevice()
    {
        return RETORT_DEVICE;
    }

    /** Device-model ids registered by the addon. */
    public static List<String> modelIds()
    {
        return MODEL_IDS;
    }

    /** Read-only base attributes of the addon substance. */
    public static Map<String, String> substanceAttributes()
    {
        return SUBSTANCE_ATTRIBUTES;
    }

    /** Read-only attributes the addon extends {@code chemical:water} with. */
    public static Map<String, String> chemicalWaterExtension()
    {
        return CHEMICAL_WATER_EXTENSION;
    }
}
