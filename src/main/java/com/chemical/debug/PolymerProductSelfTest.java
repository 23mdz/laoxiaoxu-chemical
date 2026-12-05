package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.api.Substance;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.polymer.PolymerCatalog;
import com.chemical.core.polymer.PolymerDescriptor;
import com.chemical.core.polymer.PolymerCategory;
import com.chemical.core.polymer.RecyclingRoute;
import com.chemical.item.PolymerProductItem;
import com.chemical.item.PolymerProducts;
import com.chemical.item.RawMaterials;
import com.chemical.item.SubstanceIngredient;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.registries.RegistryObject;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * P3.7 self-test for the polymer model, the polymer products and the recycling
 * chain, on a real {@link ServerLevel}.
 *
 * <p>Coverage:</p>
 * <ol>
 *   <li>the shipped polymer descriptors load into {@link PolymerCatalog};
 *       DP / Mn / Mw / PDI are arithmetically consistent and flagged as model
 *       estimates, and the audit against the substance registry is clean;</li>
 *   <li>all product items and the insulation block are registered and exposed
 *       by the creative-tab list;</li>
 *   <li>every product-making recipe loads, matches its polymer input and
 *       yields the declared item count;</li>
 *   <li>the products are actually consumed by machine / building / automation
 *       recipes (not decorative trophies) and the pyrolysis fuel has a real
 *       furnace burn time;</li>
 *   <li>the recycling loop is closed: mechanical regrind, pyrolysis and
 *       solvent recovery all conserve mass and every element;</li>
 *   <li>the block drops itself through its loot table and the three
 *       advancements are loaded.</li>
 * </ol>
 *
 * <p>Runs from {@link ContainerSelfTest} in the headless server self-test
 * ({@code CHEMICAL_SELFTEST=1}).</p>
 */
public final class PolymerProductSelfTest
{
    private static final double ELEMENT_TOLERANCE = 0.01;
    private static final double MASS_TOLERANCE = 1.0e-6;

    /** recipe id -> {result item, result count} of the product-making recipes. */
    private static final String[][] PRODUCT_RECIPES = {
            {"polymer_sheet", "polymer_sheet", "2"},
            {"polymer_pipe", "polymer_pipe", "1"},
            {"synthetic_fiber", "synthetic_fiber", "1"},
            {"filter_membrane", "filter_membrane", "2"},
            {"polymer_adhesive", "polymer_adhesive", "1"},
            {"polymer_coating", "polymer_coating", "1"},
            {"polymer_grease", "polymer_grease", "2"},
            {"polymer_insulation_block", "polymer_insulation_block", "1"},
    };

    /** Recipes whose declared inputs and outputs must balance exactly. */
    private static final String[] BALANCED_RECIPES = {
            "polymer_sheet",
            "polymer_pipe",
            "synthetic_fiber",
            "filter_membrane",
            "polymer_adhesive",
            "polymer_coating",
            "polymer_grease",
            "polymer_insulation_block",
            "plastic_fuel",
            "plastic_waste_from_sheet",
            "plastic_waste_from_fiber",
            "plastic_waste_from_membrane",
            "plastic_waste_from_pipe",
            "polystyrene_waste_from_coating",
            "polymer_sheet_from_waste",
            "polymer_adhesive_from_waste",
    };

    /** {recipe id, produced machine/building item, product used as ingredient}. */
    private static final String[][] USES = {
            {"pump_polymer", "pump", "polymer_pipe"},
            {"process_tank_polymer", "process_tank", "polymer_sheet"},
            {"heat_exchanger_polymer", "heat_exchanger", "polymer_pipe"},
            {"extractor_polymer", "extractor", "filter_membrane"},
            {"distillation_column_polymer", "distillation_column", "polymer_insulation_block"},
            {"cstr_reactor_polymer", "cstr_reactor", "polymer_coating"},
            {"magnetic_stirrer_polymer", "magnetic_stirrer", "polymer_grease"},
            {"flash_drum_polymer", "flash_drum", "polymer_coating"},
            {"dryer_polymer", "dryer", "polymer_pipe"},
    };

    private static final String[] ADVANCEMENTS = {
            "polymer_sheet", "polymer_adhesive", "polymer_recycling",
    };

    private static ServerLevel level;
    private static int failures;
    private static int checks;

    private PolymerProductSelfTest()
    {
    }

    /** Runs the whole suite; returns the number of failed checks. */
    public static int run(ServerLevel serverLevel)
    {
        level = serverLevel;
        int before = failures;
        checks = 0;
        ChemicalMod.LOGGER.info("=== Chemical P3.7 polymer product self-test ===");
        try
        {
            descriptors();
            registration();
            productRecipes();
            usageRecipes();
            recycling();
            blockAndAdvancements();
        }
        catch (Exception e)
        {
            failures++;
            ChemicalMod.LOGGER.error("P3.7 polymer self-test threw", e);
        }
        ChemicalMod.LOGGER.info("=== P3.7 polymer self-test done: {} checks, {} failure(s) ===",
                checks, failures - before);
        return failures - before;
    }

    // ---------------------------------------------------------- descriptors

    private static void descriptors()
    {
        check("polymer catalog holds the shipped descriptors (got "
                + PolymerCatalog.size() + ")", PolymerCatalog.size() >= 2);

        PolymerDescriptor polyethylene = PolymerCatalog.get("polyethylene").orElse(null);
        check("polyethylene polymer descriptor loaded", polyethylene != null);
        if (polyethylene != null)
        {
            check("polyethylene is a thermoplastic",
                    polyethylene.category() == PolymerCategory.THERMOPLASTIC);
            check("polyethylene monomer is ethene", "ethene".equals(polyethylene.monomerId()));
            check("polyethylene repeat unit is C2H4",
                    "C2H4".equals(polyethylene.repeatUnitFormula()));
            check("polyethylene DP is finite and >= 1",
                    polyethylene.averageDegreeOfPolymerization() >= 1.0);
            check("polyethylene Mn = DP * repeat-unit mass",
                    close(polyethylene.numberAverageMolarMassGPerMol(),
                            polyethylene.averageDegreeOfPolymerization()
                                    * polyethylene.repeatUnitMolarMassGPerMol()));
            check("polyethylene Mw = Mn * PDI",
                    close(polyethylene.weightAverageMolarMassGPerMol(),
                            polyethylene.numberAverageMolarMassGPerMol()
                                    * polyethylene.polydispersityIndex()));
            check("polyethylene PDI is recomputed as Mw / Mn",
                    close(polyethylene.computedPolydispersityIndex(),
                            polyethylene.polydispersityIndex()));
            check("polyethylene molecular weight is marked as a model estimate",
                    polyethylene.molecularWeightsEstimated());
            check("polyethylene estimate carries a provenance note",
                    !polyethylene.note().isBlank());
            check("polyethylene declares mechanical recycling",
                    polyethylene.recycling().supports(RecyclingRoute.MECHANICAL));
            check("polyethylene declares pyrolysis",
                    polyethylene.recycling().supports(RecyclingRoute.PYROLYSIS));
            check("polyethylene density agrees with the substance data ("
                            + polyethylene.densityGPerCm3() + " g/cm3)",
                    SubstanceManager.get("polyethylene")
                            .map(substance -> close(substance.density(),
                                    polyethylene.densityGPerCm3(), 0.05))
                            .orElse(false));
            ChemicalMod.LOGGER.info(
                    "[P3.7] polyethylene: DP={} Mn={} g/mol Mw={} g/mol PDI={} Tg={} C",
                    format(polyethylene.averageDegreeOfPolymerization()),
                    format(polyethylene.numberAverageMolarMassGPerMol()),
                    format(polyethylene.weightAverageMolarMassGPerMol()),
                    format(polyethylene.polydispersityIndex()),
                    format(polyethylene.glassTransitionCelsius()));
        }

        PolymerDescriptor polystyrene = PolymerCatalog.get("polystyrene").orElse(null);
        check("polystyrene polymer descriptor loaded", polystyrene != null);
        if (polystyrene != null)
        {
            check("polystyrene Mn = DP * repeat-unit mass",
                    close(polystyrene.numberAverageMolarMassGPerMol(),
                            polystyrene.averageDegreeOfPolymerization()
                                    * polystyrene.repeatUnitMolarMassGPerMol()));
            check("polystyrene PDI = Mw / Mn",
                    close(polystyrene.computedPolydispersityIndex(),
                            polystyrene.polydispersityIndex()));
            check("polystyrene declares the solvent recovery route",
                    polystyrene.recycling().supports(RecyclingRoute.SOLVENT));
            ChemicalMod.LOGGER.info(
                    "[P3.7] polystyrene: DP={} Mn={} g/mol Mw={} g/mol PDI={}",
                    format(polystyrene.averageDegreeOfPolymerization()),
                    format(polystyrene.numberAverageMolarMassGPerMol()),
                    format(polystyrene.weightAverageMolarMassGPerMol()),
                    format(polystyrene.polydispersityIndex()));
        }

        List<String> problems = PolymerCatalog.validate(PolymerCatalog.all(),
                SubstanceManager::get);
        check("polymer descriptors audit clean against the substance registry"
                + (problems.isEmpty() ? "" : " (" + problems + ")"), problems.isEmpty());

        for (PolymerProducts.Product product : PolymerProducts.products())
        {
            check("product " + product.id() + " declares a positive nominal mass ("
                            + format(product.gramsPerItem()) + " g)",
                    product.gramsPerItem() > 0.0);
        }
        check("insulation block declares a positive nominal mass",
                PolymerProducts.insulationBlock().gramsPerItem() > 0.0);
    }

    // --------------------------------------------------------- registration

    private static void registration()
    {
        int expected = PolymerProducts.products().size() + 1;
        check("creative-tab list holds every polymer item + block (" + expected + ")",
                ChemicalRegistries.POLYMER_ITEMS.size() == expected);
        check("all polymer registry objects resolved",
                ChemicalRegistries.POLYMER_ITEMS.stream().allMatch(RegistryObject::isPresent));

        for (PolymerProducts.Product product : PolymerProducts.products())
        {
            Item item = item(product.id());
            check("item chemical:" + product.id() + " is registered", item != null);
            check("chemical:" + product.id() + " is a polymer product item",
                    item instanceof PolymerProductItem polymerItem
                            && product.id().equals(polymerItem.product().id()));
            check("chemical:" + product.id() + " is exposed by the creative-tab list",
                    ChemicalRegistries.POLYMER_ITEMS.stream()
                            .anyMatch(entry -> entry.isPresent() && entry.get() == item));
        }

        Block block = ChemicalRegistries.POLYMER_INSULATION_BLOCK.get();
        check("polymer_insulation_block is registered", block != null && block != Blocks.AIR);
        check("polymer_insulation_block has a solid state",
                block != null && block.defaultBlockState().isSolid());
        Item blockItem = block == null ? null : block.asItem();
        check("polymer_insulation_block has a block item",
                blockItem != null && blockItem != Items.AIR);
        check("the block item is exposed by the creative-tab list",
                blockItem != null && ChemicalRegistries.POLYMER_ITEMS.stream()
                        .anyMatch(entry -> entry.isPresent() && entry.get() == blockItem));

        Item fuel = item("plastic_fuel");
        check("plastic_fuel is registered", fuel != null);
        if (fuel != null)
        {
            int burn = ForgeHooks.getBurnTime(new ItemStack(fuel), RecipeType.SMELTING);
            check("plastic_fuel is a real furnace fuel (burn time " + burn + " ticks)",
                    burn > 0);
            check("plastic_fuel burn time matches the declared 1600 ticks (got " + burn + ")",
                    burn == 1600);
        }
    }

    // ------------------------------------------------------ product recipes

    private static void productRecipes()
    {
        for (String[] entry : PRODUCT_RECIPES)
        {
            Recipe<?> recipe = recipe(entry[0]);
            check("recipe chemical:" + entry[0] + " is loaded", recipe != null);
            if (recipe == null) continue;
            ItemStack result = recipe.getResultItem(level.registryAccess());
            Item expected = item(entry[1]);
            int count = Integer.parseInt(entry[2]);
            check("chemical:" + entry[0] + " yields " + count + "x chemical:" + entry[1],
                    expected != null && result.is(expected) && result.getCount() == count);
            check("chemical:" + entry[0] + " has ingredients", !recipe.getIngredients().isEmpty());
            check("chemical:" + entry[0] + " matches every declared ingredient",
                    recipe.getIngredients().stream().allMatch(ingredient ->
                            matchesDeclaredIngredient(ingredient)));
        }

        // Specific ingredient amounts that define the product masses.
        checkSubstanceIngredient("polymer_sheet", "polyethylene", 200.0);
        checkSubstanceIngredient("synthetic_fiber", "polyethylene", 100.0);
        checkSubstanceIngredient("polymer_adhesive", "polystyrene", 100.0);
        checkSubstanceIngredient("polymer_adhesive", "acetone", 100.0);
        checkSubstanceIngredient("polymer_coating", "polystyrene", 100.0);
        checkSubstanceIngredient("polymer_grease", "polyethylene", 100.0);
        checkSubstanceIngredient("polymer_grease", "glyceryl_tristearate", 100.0);
        checkSubstanceItem("polymer_pipe", "polymer_sheet", 2);
        checkSubstanceItem("filter_membrane", "synthetic_fiber", 1);
        checkSubstanceItem("filter_membrane", "polymer_sheet", 1);
        checkSubstanceItem("polymer_insulation_block", "polymer_sheet", 2);
        checkSubstanceItem("polymer_insulation_block", "polymer_adhesive", 1);
    }

    private static boolean matchesDeclaredIngredient(Ingredient ingredient)
    {
        if (ingredient instanceof SubstanceIngredient substance)
        {
            String id = substance.substance();
            ItemStack stack = filledBottle(id, substance.grams());
            return ingredient.test(stack);
        }
        return ingredient.getItems().length > 0;
    }

    private static void checkSubstanceIngredient(String recipeId, String substance, double grams)
    {
        Recipe<?> recipe = recipe(recipeId);
        boolean found = recipe != null && recipe.getIngredients().stream().anyMatch(
                ingredient -> ingredient instanceof SubstanceIngredient value
                        && substance.equals(value.substance())
                        && close(value.grams(), grams));
        check("chemical:" + recipeId + " consumes " + format(grams) + " g " + substance,
                found);
        if (recipe != null)
        {
            Ingredient matched = recipe.getIngredients().stream()
                    .filter(ingredient -> ingredient instanceof SubstanceIngredient value
                            && substance.equals(value.substance()))
                    .findFirst().orElse(null);
            if (matched != null)
            {
                check("chemical:" + recipeId + " rejects a container with too little "
                                + substance,
                        !matched.test(filledBottle(substance, grams - 1.0)));
            }
        }
    }

    private static void checkSubstanceItem(String recipeId, String itemId, int count)
    {
        Recipe<?> recipe = recipe(recipeId);
        Item item = item(itemId);
        int found = recipe == null || item == null ? 0
                : (int) recipe.getIngredients().stream()
                .filter(ingredient -> ingredient.test(new ItemStack(item)))
                .count();
        check("chemical:" + recipeId + " consumes " + count + "x chemical:" + itemId
                + " (found " + found + ")", found == count);
    }

    // -------------------------------------------------------- usage recipes

    private static void usageRecipes()
    {
        for (String[] use : USES)
        {
            Recipe<?> recipe = recipe(use[0]);
            check("machine recipe chemical:" + use[0] + " is loaded", recipe != null);
            if (recipe == null) continue;
            Item machine = item(use[1]);
            ItemStack result = recipe.getResultItem(level.registryAccess());
            check("chemical:" + use[0] + " builds chemical:" + use[1],
                    machine != null && result.is(machine));
            Item product = item(use[2]);
            boolean used = product != null && recipe.getIngredients().stream()
                    .anyMatch(ingredient -> ingredient.test(new ItemStack(product)));
            check("chemical:" + use[0] + " actually consumes chemical:" + use[2], used);
        }

        // No product may be a display-only item: each must be an ingredient of
        // at least one loaded recipe (the fuel is covered by its burn time).
        List<Recipe<?>> allRecipes = List.copyOf(level.getRecipeManager().getRecipes());
        for (PolymerProducts.Product product : PolymerProducts.products())
        {
            Item item = item(product.id());
            if (item == null) continue;
            if (product.burnTicks() > 0)
            {
                check("chemical:" + product.id()
                        + " is an energy item and does not need a recipe use", true);
                continue;
            }
            boolean used = allRecipes.stream().anyMatch(recipe ->
                    recipe.getIngredients().stream()
                            .anyMatch(ingredient -> ingredient.test(new ItemStack(item))));
            check("chemical:" + product.id() + " is consumed by at least one recipe", used);
        }
    }

    // ----------------------------------------------------------- recycling

    private static void recycling()
    {
        for (String recipeId : BALANCED_RECIPES)
        {
            Recipe<?> recipe = recipe(recipeId);
            check("recycling/product recipe chemical:" + recipeId + " is loaded",
                    recipe != null);
            if (recipe == null) continue;
            Material input = ingredients(recipe);
            ItemStack result = recipe.getResultItem(level.registryAccess());
            Material output = materialOf(result, result.getCount());
            check("chemical:" + recipeId + " conserves mass ("
                            + format(input.grams) + " g -> " + format(output.grams) + " g)",
                    close(input.grams, output.grams, MASS_TOLERANCE));
            check("chemical:" + recipeId + " conserves every element ("
                            + RawMaterials.describeElements(input.elements) + " -> "
                            + RawMaterials.describeElements(output.elements) + ")",
                    RawMaterials.elementsMatch(input.elements, output.elements,
                            ELEMENT_TOLERANCE));
        }

        // The three closed loops, at the declarative level.
        Material sheet = materialOf(new ItemStack(item("polymer_sheet")), 1);
        Material waste = materialOf(new ItemStack(item("plastic_waste")), 1);
        check("mechanical loop: one sheet and one plastic waste carry the same material",
                RawMaterials.elementsMatch(sheet.elements, waste.elements, ELEMENT_TOLERANCE)
                        && close(sheet.grams, waste.grams));
        Material fuel = materialOf(new ItemStack(item("plastic_fuel")), 1);
        check("pyrolysis loop: two wastes and two fuels have the same C/H elements",
                RawMaterials.elementsMatch(waste.elements, fuel.elements, ELEMENT_TOLERANCE));
        check("pyrolysis fuel is a hydrocarbon with the polyethylene C:H ratio",
                RawMaterials.elementsMatch(waste.elements, fuel.elements, 1.0e-9));

        Material coating = materialOf(new ItemStack(item("polymer_coating")), 1);
        Material polystyreneWaste = materialOf(
                new ItemStack(item("polystyrene_waste")), 1);
        check("solvent loop: coating and polystyrene waste carry the same polystyrene",
                RawMaterials.elementsMatch(coating.elements, polystyreneWaste.elements,
                        ELEMENT_TOLERANCE));
        Recipe<?> solvent = recipe("polymer_adhesive_from_waste");
        check("solvent loop: polystyrene waste + acetone -> adhesive recipe exists",
                solvent != null);
        if (solvent != null)
        {
            Material input = ingredients(solvent);
            Material output = materialOf(solvent.getResultItem(level.registryAccess()),
                    solvent.getResultItem(level.registryAccess()).getCount());
            Material expected = new Material();
            expected.add(polystyreneWaste, 1);
            expected.add(substanceMaterial("acetone", 100.0), 1);
            check("solvent loop inputs are polystyrene waste + 100 g acetone",
                    RawMaterials.elementsMatch(input.elements, expected.elements,
                            ELEMENT_TOLERANCE));
            check("solvent loop output is one polystyrene adhesive",
                    RawMaterials.elementsMatch(output.elements, expected.elements, 1.0e-9));
        }

        check("plastic waste is produced from pipe without losing mass",
                balanced("plastic_waste_from_pipe"));
        check("waste can be reground into fresh sheet",
                balanced("polymer_sheet_from_waste"));
        check("waste can be pyrolysed into fuel", balanced("plastic_fuel"));
    }

    private static boolean balanced(String recipeId)
    {
        Recipe<?> recipe = recipe(recipeId);
        if (recipe == null) return false;
        Material input = ingredients(recipe);
        ItemStack result = recipe.getResultItem(level.registryAccess());
        Material output = materialOf(result, result.getCount());
        return close(input.grams, output.grams, MASS_TOLERANCE)
                && RawMaterials.elementsMatch(input.elements, output.elements,
                ELEMENT_TOLERANCE);
    }

    // ---------------------------------------------------- block / advancements

    private static void blockAndAdvancements()
    {
        Block block = ChemicalRegistries.POLYMER_INSULATION_BLOCK.get();
        ResourceLocation lootId = block.getLootTable();
        check("polymer_insulation_block points at its loot table", lootId != null
                && ResourceLocation.fromNamespaceAndPath("chemical",
                "blocks/polymer_insulation_block").equals(lootId));
        MinecraftServer server = level.getServer();
        LootTable table = server.getLootData().getLootTable(lootId);
        check("polymer_insulation_block loot table is loaded from the data pack",
                table != null && table != LootTable.EMPTY);

        BlockPos pos = freePos(90);
        level.setBlockAndUpdate(pos, block.defaultBlockState());
        LootParams.Builder params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .withParameter(LootContextParams.TOOL, new ItemStack(Items.IRON_PICKAXE));
        List<ItemStack> drops = block.defaultBlockState().getDrops(params);
        level.removeBlock(pos, false);
        check("breaking polymer_insulation_block drops the block item",
                drops.stream().anyMatch(stack -> stack.is(block.asItem())));

        for (String id : ADVANCEMENTS)
        {
            check("advancement chemical:" + id + " is loaded",
                    server.getAdvancements().getAdvancement(
                            ResourceLocation.fromNamespaceAndPath("chemical", id)) != null);
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Mutable declared material: nominal grams plus an element-mole vector. */
    private static final class Material
    {
        private double grams;
        private final Map<String, Double> elements = new TreeMap<>();

        void add(Material other, int multiplier)
        {
            grams += other.grams * multiplier;
            for (Map.Entry<String, Double> entry : other.elements.entrySet())
                elements.merge(entry.getKey(), entry.getValue() * multiplier, Double::sum);
        }

        void add(double gramsValue, String formula)
        {
            grams += gramsValue;
            RawMaterials.addElements(elements, formula, gramsValue);
        }
    }

    private static Material ingredients(Recipe<?> recipe)
    {
        Material material = new Material();
        for (Ingredient ingredient : recipe.getIngredients())
        {
            if (ingredient instanceof SubstanceIngredient substance)
            {
                material.add(substance.grams(),
                        SubstanceManager.getOrThrow(substance.substance()).formula());
                continue;
            }
            ItemStack[] items = ingredient.getItems();
            Material best = null;
            for (ItemStack stack : items)
            {
                Material candidate = materialOf(stack, 1);
                if (candidate.grams > 0.0 && (best == null || candidate.grams > best.grams))
                    best = candidate;
            }
            if (best != null)
            {
                material.grams += best.grams;
                for (Map.Entry<String, Double> entry : best.elements.entrySet())
                    material.elements.merge(entry.getKey(), entry.getValue(), Double::sum);
            }
        }
        return material;
    }

    private static Material materialOf(ItemStack stack, int count)
    {
        if (stack == null || stack.isEmpty() || count <= 0)
            return new Material();
        PolymerProducts.Product product = PolymerProducts.of(stack);
        if (product != null)
        {
            Material material = new Material();
            material.grams = product.gramsPerItem() * count;
            material.elements.putAll(product.elementMoles(count));
            return material;
        }
        List<RawMaterials.Content> contents = RawMaterials.of(stack);
        Material material = new Material();
        for (RawMaterials.Content content : contents)
            material.add(content.gramsPerItem() * count, content.resolvedFormula());
        return material;
    }

    private static Material substanceMaterial(String substanceId, double grams)
    {
        Substance substance = SubstanceManager.getOrThrow(substanceId);
        Material material = new Material();
        material.add(grams, substance.formula());
        return material;
    }

    private static Item item(String path)
    {
        Item item = BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath("chemical", path));
        return item == Items.AIR ? null : item;
    }

    private static Recipe<?> recipe(String id)
    {
        return level.getRecipeManager().byKey(
                ResourceLocation.fromNamespaceAndPath("chemical", id)).orElse(null);
    }

    private static ItemStack filledBottle(String substance, double grams)
    {
        ItemStack stack = ContainerItemBehavior.makeStack("reagent_bottle", 1000);
        IChemicalContainer container = stack
                .getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
        if (container != null) container.insert(substance, Math.max(0.0, grams));
        return stack;
    }

    private static BlockPos freePos(int x)
    {
        BlockPos pos = new BlockPos(x, 80, 10);
        while (!level.getBlockState(pos).isAir() && pos.getY() < 200) pos = pos.above();
        return pos;
    }

    private static boolean close(double left, double right)
    {
        return close(left, right, 1.0e-9);
    }

    private static boolean close(double left, double right, double tolerance)
    {
        if (!Double.isFinite(left) || !Double.isFinite(right)) return false;
        return Math.abs(left - right) <= tolerance * Math.max(1.0, Math.max(Math.abs(left),
                Math.abs(right)));
    }

    private static String format(double value)
    {
        return String.format(java.util.Locale.ROOT, "%.4g", value);
    }

    private static void check(String name, boolean ok)
    {
        checks++;
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            failures++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }
}
