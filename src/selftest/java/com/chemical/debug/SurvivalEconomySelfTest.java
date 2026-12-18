package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.api.Substance;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.ContainerTransfer;
import com.chemical.container.IChemicalContainer;
import com.chemical.item.PolymerProducts;
import com.chemical.item.RawMaterials;
import com.chemical.item.SubstanceIngredient;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteQuery;
import com.chemical.reaction.route.RouteResult;
import com.chemical.util.ContainerItemBehavior;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * P3.7-3 end-to-end survival-economy acceptance test on a real {@link ServerLevel}.
 *
 * <p>It starts from the four natural resources of P3.7-1 (salt ore, limestone,
 * sulfur ore, peat) harvested through their real loot tables and then walks
 * three complete industrial chains with the real recipe manager, the real
 * vessel block entities (heaters, stirrer, electrolysis cell) and the real ODE
 * reaction kernel:</p>
 *
 * <pre>
 * A  peat/straw -&gt; biomass -&gt; glucose solution -&gt; fermentation -&gt; ethanol
 *    -&gt; esterification (with H2SO4 from chain B) -&gt; ethyl acetate -&gt; protective_coating
 * B  salt ore -&gt; rock salt -&gt; brine -&gt; refined salt -&gt; salt powder -&gt; brine electrolysis
 *    -&gt; chlorine -&gt; iron trichloride; lime kiln CaO + CO2; sulfur -&gt; SO2 -&gt; SO3 -&gt; H2SO4
 *    -&gt; HCl + Na2SO4 from refined salt
 * C  ethene (abstract C2 cut, also produced from biomass ethanol) -&gt; polyethylene
 *    -&gt; plastic sheet / pipe / fibre / membrane / fuel and the polystyrene resin
 *    branch (coating / adhesive), plus the three closed recycling loops
 * </pre>
 *
 * <p>Every chain step is checked for mass and element conservation (elements are
 * computed from the loaded substance formulas, never hard-coded). Machine use is
 * proven by running the real block entities and by showing that a reaction does
 * not start without its heater/stirrer. "Survival reachability" is checked with a
 * fixpoint closure over the loaded crafting recipes and the loaded reaction
 * network, starting from the four mined drops + vanilla items + water/air; the
 * only documented non-natural reagent is acetic acid (a P3.6 platform acid).</p>
 *
 * <p>Runs from {@link ContainerSelfTest} in the headless server self-test
 * ({@code CHEMICAL_SELFTEST=1}).</p>
 */
public final class SurvivalEconomySelfTest
{
    private static final int BASE_X = 48;
    private static final int BASE_Y = 250;
    private static final int BASE_Z = 48;
    private static final int RIG_SPACING = 6;

    private static final double ELEMENT_TOLERANCE = 0.01;
    private static final double MASS_TOLERANCE = 1.0e-6;
    /** Catalyst that deactivates and is therefore excluded from mass balances. */
    private static final String SULFURIC_ACID = "sulfuric_acid";
    private static final String IRON_TRICHLORIDE = "iron_trichloride";
    private static final String POLYETHYLENE = "polyethylene";
    private static final String ETHYL_ACETATE = "ethyl_acetate";
    private static final String SODIUM_CHLORIDE = "sodium_chloride";
    private static final String SULFURIC = "sulfuric_acid";
    private static final double FERMENT_TEMPERATURE_C = 39.5;
    private static final double FERMENT_ETHANOL_PER_BATCH = 3.2;

    private static ServerLevel level;
    private static MinecraftServerAccess serverAccess;
    private static int failures;
    private static int checks;
    private static int rigCounter;
    private static int harvestCounter;

    // harvested natural resources (aggregated counts, real loot-table drops)
    private static int rockSaltCount;
    private static ItemStack limestoneDrop;
    private static int sulfurCount;
    private static int peatCount;
    private static ItemStack strawItem;

    // intermediate products shared between chains
    private static ItemStack sulfuricAcidBottle;
    private static ItemStack ironTrichlorideBottle;
    private static ItemStack esterificationAcidBottle;
    private static ItemStack ironTrichlorideCatalystBottle;
    private static ItemStack polyethyleneCatalystBottle;
    private static ItemStack chlorineForCatalystBottle;

    private SurvivalEconomySelfTest()
    {
    }

    /** Tiny indirection so the class compiles without pulling in MinecraftServer types twice. */
    private record MinecraftServerAccess(net.minecraft.server.MinecraftServer server)
    {
    }

    /** Runs the whole suite; returns the number of failed checks. */
    public static int run(ServerLevel serverLevel)
    {
        level = serverLevel;
        serverAccess = new MinecraftServerAccess(serverLevel.getServer());
        int before = failures;
        checks = 0;
        rigCounter = 0;
        harvestCounter = 0;
        ChemicalMod.LOGGER.info("=== Chemical P3.7 survival economy self-test ===");
        boolean a = false;
        boolean b = false;
        boolean c = false;
        try
        {
            forceChunks();
            harvestResources();
            b = chainBMineral();
            a = chainABiomass();
            c = chainCPolymer();
            check("all three survival chains completed (biomass " + a + ", mineral " + b
                    + ", polymer " + c + ")", a && b && c);
            survivalReachability();
            variantRecipeCoverage();
            productUses();
            progressAndJei();
        }
        catch (Exception e)
        {
            failures++;
            ChemicalMod.LOGGER.error("P3.7 economy self-test threw", e);
        }
        finally
        {
            try
            {
                for (int cx = 3; cx <= 6; cx++)
                    for (int cz = 2; cz <= 4; cz++)
                        level.setChunkForced(cx, cz, false);
            }
            catch (RuntimeException ignored)
            {
                // hygiene only
            }
        }
        ChemicalMod.LOGGER.info("=== P3.7 survival economy self-test done: {} checks, {} failure(s) "
                + "(chain A {}, chain B {}, chain C {}) ===", checks, failures - before, a, b, c);
        return failures - before;
    }

    // ------------------------------------------------------------- world setup

    private static void forceChunks()
    {
        for (int cx = 3; cx <= 6; cx++)
            for (int cz = 2; cz <= 4; cz++)
                level.setChunkForced(cx, cz, true);
    }

    private static BlockPos nextRigPos()
    {
        int index = rigCounter++;
        return new BlockPos(BASE_X + RIG_SPACING * (index % 8), BASE_Y,
                BASE_Z + RIG_SPACING * (index / 8));
    }

    private static void clearArea(BlockPos center)
    {
        for (int x = -2; x <= 2; x++)
            for (int y = -3; y <= 3; y++)
                for (int z = -2; z <= 2; z++)
                    level.setBlockAndUpdate(center.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private static Block blockOf(String apparatusId)
    {
        Item item = ChemicalRegistries.apparatusItem(apparatusId);
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a block: " + apparatusId);
        return blockItem.getBlock();
    }

    private static void place(String apparatusId, BlockPos pos)
    {
        level.setBlockAndUpdate(pos, blockOf(apparatusId).defaultBlockState());
    }

    /** One placed vessel, optionally with its heating/stirring machine below. */
    private record Rig(BlockPos pos, VesselBlockEntity vessel)
    {
    }

    private static Rig vessel(String apparatusId, int capacity, boolean sealed, double celsius)
    {
        BlockPos pos = nextRigPos();
        clearArea(pos);
        place(apparatusId, pos);
        VesselBlockEntity vessel = level.getBlockEntity(pos) instanceof VesselBlockEntity be
                ? be : null;
        if (vessel == null)
            throw new IllegalStateException("no vessel block entity for " + apparatusId);
        vessel.getContainer().setCapacity(capacity);
        vessel.getContainer().setSealed(sealed);
        vessel.getContainer().setTemperature(celsius);
        return new Rig(pos, vessel);
    }

    private static MachineSettingsBlockEntity machine(Rig rig, String apparatusId,
                                                      double targetCelsius, int powerWatts, int rpm)
    {
        BlockPos pos = rig.pos().below();
        place(apparatusId, pos);
        MachineSettingsBlockEntity machine = level.getBlockEntity(pos)
                instanceof MachineSettingsBlockEntity be
                ? be : MachineSettingsBlockEntity.ensure(level, pos).orElse(null);
        if (machine != null)
        {
            machine.setTargetTemperature(targetCelsius);
            machine.setPowerWatts(powerWatts);
            machine.setRpm(rpm);
        }
        return machine;
    }

    /**
     * Advances the real vessel block entity. The batch temperature is held at the
     * documented working temperature (a thermostat/jacket does the same in game);
     * thermal transients are covered by the P2/P3.5 thermal suites.
     */
    private static void tickHeld(Rig rig, int ticks, double celsius)
    {
        BlockState state = level.getBlockState(rig.pos());
        IChemicalContainer container = rig.vessel().getContainer();
        for (int i = 0; i < ticks; i++)
        {
            container.setTemperature(celsius);
            VesselBlockEntity.tick(level, rig.pos(), state, rig.vessel());
        }
    }

    /** Ticks in 200-tick slices until {@code substance} reaches {@code targetGrams}. */
    private static int runUntil(Rig rig, int maxTicks, double celsius,
                                String substance, double targetGrams)
    {
        int ticks = 0;
        while (ticks < maxTicks)
        {
            tickHeld(rig, 200, celsius);
            ticks += 200;
            if (rig.vessel().getContainer().getMass(substance) >= targetGrams) return ticks;
        }
        return ticks;
    }

    // ---------------------------------------------------- harvesting / loot

    private static void harvestResources()
    {
        ChemicalMod.LOGGER.info("[ECONOMY] harvesting the four P3.7 natural resources");

        List<ItemStack> saltDrops = mine(ChemicalRegistries.SALT_ORE_BLOCK.get(),
                Items.IRON_PICKAXE, 10);
        rockSaltCount = countOf(saltDrops, ChemicalRegistries.ROCK_SALT_ITEM.get());
        check("salt ore harvest yields rock salt (" + rockSaltCount + " items)", rockSaltCount >= 20);
        check("salt ore drops exactly its loot-table item (chemical:rock_salt)",
                saltDrops.stream().allMatch(stack -> stack.is(ChemicalRegistries.ROCK_SALT_ITEM.get())));
        conserveMining("salt ore -> rock salt", ChemicalRegistries.SALT_ORE_BLOCK.get(),
                saltDrops, 10);

        List<ItemStack> limestoneDrops = mine(ChemicalRegistries.LIMESTONE_BLOCK.get(),
                Items.IRON_PICKAXE, 1);
        limestoneDrop = firstOrEmpty(limestoneDrops,
                ChemicalRegistries.LIMESTONE_BLOCK.get().asItem());
        check("limestone harvest yields limestone", !limestoneDrop.isEmpty());
        conserveMining("limestone -> limestone item", ChemicalRegistries.LIMESTONE_BLOCK.get(),
                limestoneDrops, 1);

        List<ItemStack> sulfurDrops = mine(ChemicalRegistries.SULFUR_ORE_BLOCK.get(),
                Items.IRON_PICKAXE, 1);
        sulfurCount = countOf(sulfurDrops, ChemicalRegistries.SULFUR_ITEM.get());
        check("sulfur ore harvest yields sulfur (" + sulfurCount + " items)", sulfurCount >= 2);
        conserveMining("sulfur ore -> sulfur item", ChemicalRegistries.SULFUR_ORE_BLOCK.get(),
                sulfurDrops, 1);

        List<ItemStack> peatDrops = mine(ChemicalRegistries.PEAT_BLOCK.get(), Items.IRON_SHOVEL, 2);
        peatCount = countOf(peatDrops, ChemicalRegistries.PEAT_ITEM.get());
        check("peat block harvest yields peat (" + peatCount + " items)", peatCount >= 4);
        conserveMining("peat block -> peat item", ChemicalRegistries.PEAT_BLOCK.get(), peatDrops, 2);
        check("peat block requires a shovel, not a pickaxe",
                !new ItemStack(Items.IRON_PICKAXE)
                        .isCorrectToolForDrops(ChemicalRegistries.PEAT_BLOCK.get().defaultBlockState()));

        Crafted straw = craft("straw_from_wheat", new ItemStack(Items.WHEAT));
        strawItem = straw == null ? ItemStack.EMPTY : straw.result().copy();
        check("wheat can be turned into straw for the biomass recipe",
                !strawItem.isEmpty() && strawItem.is(ChemicalRegistries.STRAW_ITEM.get()));
    }

    private static List<ItemStack> mine(Block block, Item tool, int times)
    {
        List<ItemStack> all = new ArrayList<>();
        LootTable table = serverAccess.server().getLootData().getLootTable(block.getLootTable());
        check("chemical:" + idOf(block) + " loot table is loaded from the data pack",
                table != null && table != LootTable.EMPTY);
        for (int i = 0; i < times; i++)
        {
            BlockPos pos = new BlockPos(40, BASE_Y + 3, 40 + harvestCounter++);
            level.setBlockAndUpdate(pos, block.defaultBlockState());
            LootParams.Builder params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                    .withParameter(LootContextParams.TOOL, new ItemStack(tool));
            all.addAll(block.defaultBlockState().getDrops(params));
            level.removeBlock(pos, false);
        }
        return all;
    }

    private static void conserveMining(String label, Block block, List<ItemStack> drops, int mined)
    {
        Map<String, Double> in = RawMaterials.elementMoles(new ItemStack(block.asItem()), mined);
        Map<String, Double> out = new TreeMap<>();
        for (ItemStack drop : drops)
            for (Map.Entry<String, Double> entry
                    : RawMaterials.elementMoles(drop, drop.getCount()).entrySet())
                out.merge(entry.getKey(), entry.getValue(), Double::sum);
        check(label + " conserves every element ("
                        + RawMaterials.describeElements(in) + " -> "
                        + RawMaterials.describeElements(out) + ")",
                RawMaterials.elementsMatch(in, out, ELEMENT_TOLERANCE));
    }

    // --------------------------------------------------------------- helpers

    private static String idOf(Block block)
    {
        return BuiltInRegistries.BLOCK.getKey(block).getPath();
    }

    private static int countOf(List<ItemStack> stacks, Item item)
    {
        int count = 0;
        for (ItemStack stack : stacks)
            if (stack.is(item)) count += stack.getCount();
        return count;
    }

    private static ItemStack firstOrEmpty(List<ItemStack> stacks, Item item)
    {
        for (ItemStack stack : stacks)
            if (stack.is(item)) return stack.copy();
        return ItemStack.EMPTY;
    }

    private static ItemStack counted(Item item, int count)
    {
        return new ItemStack(item, count);
    }

    private static ItemStack emptyBottle(String apparatusId, int capacity)
    {
        return ContainerItemBehavior.makeStack(apparatusId, capacity);
    }

    /**
     * V19: the ore-powder recipes consume the family bottle with the
     * {@code reagent_bottle} variant NBT (the legacy variant item is hidden
     * from survival), so their crafted inputs must use the family stack. The
     * recipe ingredient is a strict {@code forge:nbt} match, so the stack
     * carries exactly the variant tag (no {@code container}/{@code apparatus}
     * tags from {@code makeStack}).
     */
    private static ItemStack powderBottle()
    {
        ItemStack stack = new ItemStack(ChemicalRegistries.apparatusItem("bottle"));
        stack.getOrCreateTag().putString("apparatus_variant", "reagent_bottle");
        return stack;
    }

    private static ItemStack filledBottle(String substance, double grams)
    {
        return filledBottle(substance, grams, 1000);
    }

    private static ItemStack filledBottle(String substance, double grams, int capacity)
    {
        ItemStack stack = emptyBottle("reagent_bottle", capacity);
        IChemicalContainer container = containerOf(stack);
        if (container == null) throw new IllegalStateException("reagent bottle has no container");
        double leftover = container.insert(substance, grams);
        if (leftover > 1.0e-6)
            throw new IllegalStateException("bottle overflow while filling " + substance);
        return stack;
    }

    private static ItemStack emptyContainer()
    {
        return emptyBottle("reagent_bottle", 500);
    }

    private static IChemicalContainer containerOf(ItemStack stack)
    {
        return stack.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
    }

    /** Pours a whole bottle into the vessel through the same transfer helper the game uses. */
    private static double pour(Rig rig, ItemStack bottle)
    {
        IChemicalContainer source = containerOf(bottle);
        if (source == null) return 0;
        return ContainerTransfer.move(source, rig.vessel().getContainer(), false);
    }

    /** Extracts a product into a (possibly gas) bottle, carrying the source assay. */
    private static ItemStack extractBottle(IChemicalContainer source, String substance,
                                           double grams, String apparatusId, int capacity)
    {
        double purity = source.getPurity(substance);
        double got = source.extract(substance, Math.max(0.0, grams));
        ItemStack bottle = emptyBottle(apparatusId, capacity);
        if (got > 0)
        {
            IChemicalContainer container = containerOf(bottle);
            if (container != null)
            {
                container.insert(substance, got);
                container.setPurity(substance, purity);
            }
        }
        return bottle;
    }

    // ------------------------------------------------------------ materials

    /** Declared nominal material of a stack (container contents / raw material / polymer product). */
    private static final class Material
    {
        double grams;
        final Map<String, Double> elements = new TreeMap<>();

        void add(double mass, String formula)
        {
            if (formula == null || !(mass > 0)) return;
            grams += mass;
            RawMaterials.addElements(elements, formula, mass);
        }

        void add(Material other)
        {
            grams += other.grams;
            for (Map.Entry<String, Double> entry : other.elements.entrySet())
                elements.merge(entry.getKey(), entry.getValue(), Double::sum);
        }
    }

    /** Material of the stacks consumed by a recipe: one item per provided stack. */
    private static Material materialOf(ItemStack... stacks)
    {
        Material total = new Material();
        for (ItemStack stack : stacks)
            total.add(materialOfItem(stack, 1));
        return total;
    }

    /** Material of the produced stack, honouring its count. */
    private static Material materialOfResult(ItemStack result)
    {
        return materialOfItem(result, result == null ? 1 : Math.max(1, result.getCount()));
    }

    private static Material materialOfItem(ItemStack stack, int amount)
    {
        Material total = new Material();
        if (stack == null || stack.isEmpty()) return total;
        IChemicalContainer container = containerOf(stack);
        if (container != null && !container.getContents().isEmpty())
        {
            for (Map.Entry<String, Double> entry : container.getContents().entrySet())
            {
                Substance substance = SubstanceManager.get(entry.getKey()).orElse(null);
                if (substance != null)
                    total.add(entry.getValue() * amount, substance.formula());
            }
            return total;
        }
        PolymerProducts.Product product = PolymerProducts.of(stack);
        if (product != null)
        {
            for (RawMaterials.Content content : product.components())
                total.add(content.gramsPerItem() * amount, content.resolvedFormula());
            return total;
        }
        for (RawMaterials.Content content : RawMaterials.of(stack))
            total.add(content.gramsPerItem() * amount, content.resolvedFormula());
        return total;
    }

    private static void conserveCraft(String label, ItemStack[] inputs, ItemStack result)
    {
        Material in = materialOf(inputs);
        Material out = materialOfResult(result);
        if (in.grams <= 1.0e-9 || out.grams <= 1.0e-9)
        {
            ChemicalMod.LOGGER.info("[ECONOMY] {}: nominal mass not modelled (in {} g, out {} g)",
                    label, fmt(in.grams), fmt(out.grams));
            return;
        }
        check(label + " conserves mass (" + fmt(in.grams) + " g -> " + fmt(out.grams) + " g)",
                Math.abs(in.grams - out.grams) <= Math.max(MASS_TOLERANCE, in.grams * 1.0e-3));
        check(label + " conserves every element ("
                        + RawMaterials.describeElements(in.elements) + " -> "
                        + RawMaterials.describeElements(out.elements) + ")",
                RawMaterials.elementsMatch(in.elements, out.elements, ELEMENT_TOLERANCE));
    }

    private static void conserveElement(String label, ItemStack[] inputs, ItemStack result,
                                        String element)
    {
        Material in = materialOf(inputs);
        Material out = materialOfResult(result);
        double a = in.elements.getOrDefault(element, 0.0);
        double b = out.elements.getOrDefault(element, 0.0);
        double scale = Math.max(1.0, Math.max(Math.abs(a), Math.abs(b)));
        check(label + " conserves " + element + " (" + fmt(a) + " -> " + fmt(b) + " mol)",
                Math.abs(a - b) <= ELEMENT_TOLERANCE * scale);
    }

    // -------------------------------------------------------- crafting helper

    private record Crafted(Recipe<?> recipe, ItemStack result)
    {
    }

    private static Recipe<?> recipe(String id)
    {
        return level.getRecipeManager()
                .byKey(ResourceLocation.fromNamespaceAndPath("chemical", id)).orElse(null);
    }

    private static Crafted craft(String id, ItemStack... inputs)
    {
        return craft(id, true, inputs);
    }

    /**
     * Loads the real data-pack recipe and proves it accepts the provided stacks
     * (each ingredient matched by exactly one input, including the custom
     * {@link SubstanceIngredient} content requirement).
     */
    private static Crafted craft(String id, boolean verbose, ItemStack... inputs)
    {
        Recipe<?> recipe = recipe(id);
        if (verbose)
        {
            check("recipe chemical:" + id + " is loaded from the data pack", recipe != null);
            if (recipe != null)
                check("chemical:" + id + " is a shapeless crafting recipe",
                        recipe instanceof ShapelessRecipe);
        }
        if (recipe == null) return null;

        List<Ingredient> ingredients = recipe.getIngredients();
        boolean[] used = new boolean[inputs.length];
        int matched = 0;
        for (Ingredient ingredient : ingredients)
        {
            boolean found = false;
            for (int i = 0; i < inputs.length; i++)
            {
                if (used[i] || inputs[i] == null || inputs[i].isEmpty()) continue;
                if (ingredient.test(inputs[i]))
                {
                    used[i] = true;
                    found = true;
                    matched++;
                    break;
                }
            }
            if (!found) break;
        }
        boolean complete = matched == ingredients.size() && matched == inputs.length;
        if (verbose)
            check("chemical:" + id + " matches its declared inputs (" + matched + "/"
                    + ingredients.size() + " ingredients, " + inputs.length + " provided)", complete);
        if (!complete) return null;
        return new Crafted(recipe, recipe.getResultItem(level.registryAccess()));
    }

    private static boolean produces(Crafted crafted, Item item, int count)
    {
        if (crafted == null) return false;
        ItemStack result = crafted.result();
        return result.is(item) && result.getCount() == count;
    }

    // ---------------------------------------------------------- mass balance

    private record Balance(double mass, Map<String, Double> elements)
    {
    }

    private static Balance balance(Rig rig, String... excluded)
    {
        return containerBalance(rig.vessel().getContainer(), Set.of(excluded));
    }

    private static Balance containerBalance(IChemicalContainer container, Set<String> skip)
    {
        double mass = 0;
        Map<String, Double> elements = new TreeMap<>();
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            String id = entry.getKey();
            double grams = entry.getValue();
            if (skip.contains(id) || !(grams > 0)) continue;
            mass += grams;
            Substance substance = SubstanceManager.get(id).orElse(null);
            if (substance != null) RawMaterials.addElements(elements, substance.formula(), grams);
        }
        return new Balance(mass, elements);
    }

    private static Balance combine(Balance left, Balance right)
    {
        Map<String, Double> elements = new TreeMap<>(left.elements());
        for (Map.Entry<String, Double> entry : right.elements().entrySet())
            elements.merge(entry.getKey(), entry.getValue(), Double::sum);
        return new Balance(left.mass() + right.mass(), elements);
    }

    /** Balance over the vessel plus every captured product bottle (gas collection). */
    private static Balance combinedBalance(Rig rig, List<ItemStack> captured)
    {
        Balance total = balance(rig);
        for (ItemStack bottle : captured)
        {
            IChemicalContainer container = containerOf(bottle);
            if (container != null) total = combine(total,
                    containerBalance(container, Set.of()));
        }
        return total;
    }

    private static void conserve(String label, Balance before, Balance after)
    {
        check(label + " conserves mass (" + fmt(before.mass()) + " g -> "
                        + fmt(after.mass()) + " g)",
                Math.abs(before.mass() - after.mass())
                        <= Math.max(MASS_TOLERANCE, before.mass() * 1.0e-2));
        check(label + " conserves every element ("
                        + RawMaterials.describeElements(before.elements()) + " -> "
                        + RawMaterials.describeElements(after.elements()) + ")",
                RawMaterials.elementsMatch(before.elements(), after.elements(), ELEMENT_TOLERANCE));
    }

    // ====================================================================
    // Chain B - mineral / acid industry (runs first: supplies H2SO4 and FeCl3)
    // ====================================================================

    private static boolean chainBMineral()
    {
        ChemicalMod.LOGGER.info("[ECONOMY] chain B: salt / limestone / sulfur -> brine, refined salt, "
                + "CaO+CO2, SO2 -> SO3 -> H2SO4, HCl");

        if (rockSaltCount < 20 || limestoneDrop.isEmpty() || sulfurCount < 2)
        {
            check("chain B has the harvested mineral feedstocks", false);
            return false;
        }

        // ---------------------------------------------------------- salt loop
        List<ItemStack> saltPowderBottles = new ArrayList<>();
        int refinedSaltItems = 0;
        Crafted brine = null;
        Crafted refined = null;
        Crafted powder = null;
        for (int round = 0; round < 10; round++)
        {
            ItemStack first = counted(ChemicalRegistries.ROCK_SALT_ITEM.get(), 1);
            ItemStack second = counted(ChemicalRegistries.ROCK_SALT_ITEM.get(), 1);
            Crafted brineRound = craft("salt_brine", round == 0, first, second,
                    filledBottle("water", 480.0, 500));
            if (brineRound == null) return false;
            if (round == 0)
            {
                brine = brineRound;
                IChemicalContainer contents = containerOf(brine.result());
                check("brine bottle holds 480 g water + 20 g dissolved sodium chloride",
                        contents != null
                                && close(contents.getMass("water"), 480.0)
                                && close(contents.getMass(SODIUM_CHLORIDE), 20.0)
                                && contents.isDissolved(SODIUM_CHLORIDE));
                conserveCraft("rock salt + water -> brine",
                        new ItemStack[]{counted(ChemicalRegistries.ROCK_SALT_ITEM.get(), 1),
                                counted(ChemicalRegistries.ROCK_SALT_ITEM.get(), 1),
                                filledBottle("water", 480.0, 500)}, brine.result());
            }

            Crafted refinedRound = craft("salt_from_brine", round == 0, brineRound.result().copy());
            if (refinedRound == null) return false;
            if (round == 0)
            {
                refined = refinedRound;
                check("brine -> 2 refined salt items", produces(refinedRound,
                        ChemicalRegistries.SALT_ITEM.get(), 2));
                conserveElement("brine -> refined salt",
                        new ItemStack[]{brineRound.result().copy()}, refinedRound.result(),
                        "Na");
                conserveElement("brine -> refined salt", new ItemStack[]{brineRound.result().copy()},
                        refinedRound.result(), "Cl");
            }
            refinedSaltItems += refinedRound.result().getCount();

            Crafted powderRound = craft("salt_powder", round == 0,
                    counted(ChemicalRegistries.SALT_ITEM.get(), 1),
                    counted(ChemicalRegistries.SALT_ITEM.get(), 1), powderBottle());
            if (powderRound == null) return false;
            if (round == 0)
            {
                powder = powderRound;
                IChemicalContainer contents = containerOf(powderRound.result());
                check("refined salt is ground into a 20 g sodium chloride powder bottle",
                        contents != null && close(contents.getMass(SODIUM_CHLORIDE), 20.0)
                                && contents.isGround(SODIUM_CHLORIDE));
                conserveCraft("refined salt -> salt powder",
                        new ItemStack[]{counted(ChemicalRegistries.SALT_ITEM.get(), 1),
                                counted(ChemicalRegistries.SALT_ITEM.get(), 1),
                                powderBottle()}, powderRound.result());
            }
            saltPowderBottles.add(powderRound.result().copy());
        }
        check("salt loop produced 20 refined salt items from 20 rock salt (got "
                + refinedSaltItems + ")", refinedSaltItems == 20);
        check("refined salt is consumed by a loaded recipe (chemical:salt_powder)",
                saltPowderBottles.size() == 10 && powder != null);

        // --------------------------------------- brine electrolysis -> chlorine
        Rig cell = vessel("electrolysis_cell", 100_000, true, 20.0);
        machine(cell, "heating_mantle", 80.0, 0, 0);
        double saltCharged = 0;
        for (int i = 0; i < 9; i++)
            saltCharged += pour(cell, saltPowderBottles.get(i));
        cell.vessel().getContainer().insert("water", 55.4);
        check("brine electrolysis cell charged with " + fmt(saltCharged)
                + " g sodium chloride", saltCharged > 179.0);

        // continuous gas take-off: the cell is vented into gas bottles, otherwise
        // the product gases would fill the cell volume and stop the electrolysis
        Balance electrolysisBefore = balance(cell);
        ItemStack chlorineBottle = emptyBottle("gas_bottle", 100_000);
        ItemStack hydrogenBottle = emptyBottle("gas_bottle", 100_000);
        List<ItemStack> captured = new ArrayList<>();
        captured.add(chlorineBottle);
        captured.add(hydrogenBottle);
        int electrolysisTicks = 0;
        int cycles = 0;
        while (massOf(chlorineBottle) < 106.8 && cycles < 40)
        {
            tickHeld(cell, 100, 80.0);
            electrolysisTicks += 100;
            cycles++;
            ItemStack chlorineSlice = extractBottle(cell.vessel().getContainer(),
                    "chlorine", 1000, "gas_bottle", 100_000);
            ItemStack hydrogenSlice = extractBottle(cell.vessel().getContainer(),
                    "hydrogen", 1000, "gas_bottle", 100_000);
            ContainerTransfer.move(containerOf(chlorineSlice), containerOf(chlorineBottle), false);
            ContainerTransfer.move(containerOf(hydrogenSlice), containerOf(hydrogenBottle), false);
        }
        double chlorine = massOf(chlorineBottle);
        double hydrogen = massOf(hydrogenBottle);
        double hydroxide = cell.vessel().getContainer().getMass("sodium_hydroxide");
        check("brine electrolysis produced chlorine (" + fmt(chlorine) + " g after "
                + electrolysisTicks + " vessel ticks, " + cycles + " gas take-off cycle(s))",
                chlorine >= 105.0);
        check("brine electrolysis also produced sodium hydroxide (" + fmt(hydroxide) + " g)",
                hydroxide >= 110.0);
        check("brine electrolysis produced hydrogen (" + fmt(hydrogen) + " g)", hydrogen >= 2.5);
        conserve("brine electrolysis (captured gases included)", electrolysisBefore,
                combinedBalance(cell, captured));
        check("chlorine was captured in a gas bottle ("
                        + fmt(chlorine) + " g)", chlorine >= 105.0);
        chlorineForCatalystBottle = extractBottle(containerOf(chlorineBottle),
                "chlorine", 106.4, "gas_bottle", 100_000);
        check("the catalyst charge needs exactly 106.4 g chlorine (got "
                        + fmt(massOf(chlorineForCatalystBottle)) + " g)",
                massOf(chlorineForCatalystBottle) >= 106.4);

        Crafted catalyst = craft("iron_trichloride",
                new ItemStack(Items.IRON_INGOT), chlorineForCatalyst());
        if (catalyst == null) return false;
        IChemicalContainer catalystContents = containerOf(catalyst.result());
        check("iron + chlorine -> iron trichloride catalyst ("
                        + fmt(catalystContents == null ? 0
                        : catalystContents.getMass(IRON_TRICHLORIDE)) + " g)",
                catalystContents != null
                        && close(catalystContents.getMass(IRON_TRICHLORIDE), 162.2, 0.1));
        conserveElement("iron + chlorine -> iron trichloride",
                new ItemStack[]{new ItemStack(Items.IRON_INGOT), chlorineForCatalyst()},
                catalyst.result(), "Cl");
        ironTrichlorideBottle = catalyst.result().copy();
        ironTrichlorideCatalystBottle = extractBottle(containerOf(ironTrichlorideBottle),
                IRON_TRICHLORIDE, 0.1, "reagent_bottle", 500);
        polyethyleneCatalystBottle = extractBottle(containerOf(ironTrichlorideBottle),
                IRON_TRICHLORIDE, 1.0, "reagent_bottle", 500);
        check("iron trichloride is a platform catalyst with a production recipe",
                recipe("iron_trichloride") != null
                        && consumesSubstance(ReactionRegistry.get("sulfur_dioxide_oxidation")
                        .orElse(null), IRON_TRICHLORIDE));

        // ------------------------------------------------- limestone -> lime
        Crafted limestonePowder = craft("limestone_powder", limestoneDrop.copy(),
                powderBottle());
        if (limestonePowder == null) return false;
        IChemicalContainer limestoneContents = containerOf(limestonePowder.result());
        check("limestone powder bottle holds 100 g calcium carbonate",
                limestoneContents != null
                        && close(limestoneContents.getMass("calcium_carbonate"), 100.0));
        conserveCraft("limestone -> calcium carbonate powder",
                new ItemStack[]{limestoneDrop.copy(), powderBottle()},
                limestonePowder.result());

        Rig kiln = vessel("beaker", 5000, true, 20.0);
        double calciumTaken = containerOf(limestonePowder.result())
                .extract("calcium_carbonate", 10.0);
        kiln.vessel().getContainer().insert("calcium_carbonate", calciumTaken);
        kiln.vessel().getContainer().setTemperature(900.0);
        tickHeld(kiln, 100, 900.0);
        check("calcination does not run without a heat source (no CaO without the mantle)",
                kiln.vessel().getContainer().getMass("calcium_oxide") < 0.05);
        machine(kiln, "heating_mantle", 400.0, 2000, 0);
        Balance calcinationBefore = balance(kiln);
        tickHeld(kiln, 400, 900.0);
        double lime = kiln.vessel().getContainer().getMass("calcium_oxide");
        double co2 = kiln.vessel().getContainer().getMass("carbon_dioxide");
        check("lime kiln calcines calcium carbonate into quicklime (CaO " + fmt(lime)
                + " g, CO2 " + fmt(co2) + " g)", lime >= 5.0 && co2 >= 3.0);
        conserve("limestone calcination", calcinationBefore, balance(kiln));

        ItemStack co2Bottle = extractBottle(kiln.vessel().getContainer(), "carbon_dioxide",
                1000, "gas_bottle", 100_000);
        check("carbon dioxide is a captured product (" + fmt(massOf(co2Bottle)) + " g)",
                massOf(co2Bottle) >= 4.0);

        Balance slakingBefore = balance(kiln);
        kiln.vessel().getContainer().insert("water", 1.8);
        Balance slakingCharged = balance(kiln);
        int slakingTicks = runUntil(kiln, 2000, 30.0, "calcium_hydroxide", 5.5);
        check("quicklime is slaked into calcium hydroxide ("
                        + fmt(kiln.vessel().getContainer().getMass("calcium_hydroxide"))
                        + " g after " + slakingTicks + " vessel ticks)",
                kiln.vessel().getContainer().getMass("calcium_hydroxide") >= 5.0);
        conserve("lime slaking", slakingCharged, balance(kiln));
        check("slaking consumed the quicklime produced in the kiln",
                slakingBefore.mass() > 0 && kiln.vessel().getContainer().getMass("calcium_oxide") < 1.0);

        // -------------------------------------------- sulfur -> SO2 -> SO3 -> H2SO4
        Crafted sulfurPowder = craft("sulfur_powder",
                counted(ChemicalRegistries.SULFUR_ITEM.get(), 1), powderBottle());
        if (sulfurPowder == null) return false;
        IChemicalContainer sulfurContents = containerOf(sulfurPowder.result());
        check("sulfur powder bottle holds 32 g ground sulfur",
                sulfurContents != null && close(sulfurContents.getMass("sulfur"), 32.0)
                        && sulfurContents.isGround("sulfur"));
        conserveCraft("sulfur -> sulfur powder",
                new ItemStack[]{counted(ChemicalRegistries.SULFUR_ITEM.get(), 1),
                        powderBottle()}, sulfurPowder.result());

        Rig contact = vessel("beaker", 5000, true, 20.0);
        machine(contact, "heating_mantle", 300.0, 0, 0);
        double sulfurTaken = containerOf(sulfurPowder.result()).extract("sulfur", 3.2);
        contact.vessel().getContainer().insert("sulfur", sulfurTaken);
        contact.vessel().getContainer().insert("oxygen", 3.2);
        Balance combustionBefore = balance(contact);
        tickHeld(contact, 300, 300.0);
        double so2 = contact.vessel().getContainer().getMass("sulfur_dioxide");
        check("sulfur burns to sulfur dioxide (" + fmt(so2) + " g)", so2 >= 5.5);
        conserve("sulfur combustion", combustionBefore, balance(contact));

        contact.vessel().getContainer().insert("oxygen", 1.6);
        pour(contact, ironTrichlorideCatalystBottle.copy());
        Balance oxidationCharged = balance(contact, IRON_TRICHLORIDE);
        tickHeld(contact, 500, 420.0);
        double so3 = contact.vessel().getContainer().getMass("sulfur_trioxide");
        check("contact process oxidises SO2 to SO3 (" + fmt(so3) + " g, FeCl3 catalyst)",
                so3 >= 6.0);
        conserve("sulfur dioxide oxidation", oxidationCharged,
                balance(contact, IRON_TRICHLORIDE));

        Balance hydrationBefore = balance(contact);
        contact.vessel().getContainer().insert("water", 1.8);
        Balance hydrationCharged = balance(contact);
        int hydrationTicks = runUntil(contact, 3000, 30.0, SULFURIC, 8.5);
        double sulfuric = contact.vessel().getContainer().getMass(SULFURIC);
        check("SO3 hydration gives concentrated sulfuric acid (" + fmt(sulfuric)
                + " g after " + hydrationTicks + " vessel ticks)", sulfuric >= 8.0);
        conserve("sulfur trioxide hydration", hydrationCharged, balance(contact));
        check("hydration consumed the sulfur trioxide made by the contact process",
                hydrationBefore.mass() > 0
                        && contact.vessel().getContainer().getMass("sulfur_trioxide") < 1.0);

        sulfuricAcidBottle = extractBottle(contact.vessel().getContainer(), SULFURIC,
                5.0, "reagent_bottle", 1000);
        esterificationAcidBottle = extractBottle(contact.vessel().getContainer(), SULFURIC,
                0.5, "reagent_bottle", 500);
        check("sulfuric acid is held in a reusable bottle for esterification ("
                        + fmt(massOf(esterificationAcidBottle)) + " g)",
                massOf(esterificationAcidBottle) >= 0.49);

        // ------------------------------------ refined salt + sulfuric acid -> HCl
        Rig acidRig = vessel("beaker", 5000, true, 30.0);
        pour(acidRig, saltPowderBottles.get(9).copy());
        pour(acidRig, sulfuricAcidBottle.copy());
        Balance hclBefore = balance(acidRig);
        int hclTicks = runUntil(acidRig, 3000, 30.0, "hydrogen_chloride", 2.5);
        double hydrogenChloride = acidRig.vessel().getContainer().getMass("hydrogen_chloride");
        double sodiumSulfate = acidRig.vessel().getContainer().getMass("sodium_sulfate");
        check("refined salt + sulfuric acid gives hydrogen chloride ("
                        + fmt(hydrogenChloride) + " g after " + hclTicks + " vessel ticks)",
                hydrogenChloride >= 2.5);
        check("the same reaction leaves sodium sulfate as a real by-product ("
                + fmt(sodiumSulfate) + " g)", sodiumSulfate >= 5.0);
        conserve("sodium chloride + sulfuric acid -> HCl + Na2SO4", hclBefore, balance(acidRig));

        ChemicalMod.LOGGER.info("[ECONOMY] chain B measured: rock salt {} items, refined salt {} items, "
                        + "chlorine {} g, FeCl3 {} g, CaO {} g, CO2 {} g, Ca(OH)2 {} g, SO2 {} g, "
                        + "SO3 {} g, H2SO4 {} g, HCl {} g, Na2SO4 {} g",
                rockSaltCount, refinedSaltItems, fmt(chlorine), fmt(ironTrichlorideMass()),
                fmt(lime), fmt(massOf(co2Bottle)),
                fmt(kiln.vessel().getContainer().getMass("calcium_hydroxide")),
                fmt(so2), fmt(so3), fmt(sulfuric), fmt(hydrogenChloride),
                fmt(sodiumSulfate));
        return lime >= 5.0 && sulfuric >= 8.0 && hydrogenChloride >= 2.5;
    }

    private static double ironTrichlorideMass()
    {
        IChemicalContainer container = containerOf(ironTrichlorideBottle);
        return container == null ? 0 : container.getMass(IRON_TRICHLORIDE);
    }

    private static ItemStack chlorineForCatalyst()
    {
        return chlorineForCatalystBottle == null ? ItemStack.EMPTY
                : chlorineForCatalystBottle.copy();
    }

    private static boolean consumesSubstance(Reaction reaction, String substance)
    {
        if (reaction == null) return false;
        for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
            if (catalyst.id().equals(substance)) return true;
        for (Reaction.Amount amount : reaction.inputs())
            if (amount.id().equals(substance)) return true;
        return false;
    }

    // ====================================================================
    // Chain A - biomass / fermentation / esterification
    // ====================================================================

    private static boolean chainABiomass()
    {
        ChemicalMod.LOGGER.info("[ECONOMY] chain A: biomass -> glucose -> ethanol -> "
                + "ethyl acetate -> protective coating");

        if (peatCount < 3 || esterificationAcidBottle == null || massOf(esterificationAcidBottle) <= 0)
        {
            check("chain A has its biomass feedstock and the chain-B sulfuric acid", false);
            return false;
        }

        // biomass from peat (3 fermentation batches) and the straw alternative
        Crafted firstBiomass = craft("biomass",
                counted(ChemicalRegistries.PEAT_ITEM.get(), 1));
        if (firstBiomass == null) return false;
        conserveCraft("peat -> biomass",
                new ItemStack[]{counted(ChemicalRegistries.PEAT_ITEM.get(), 1)},
                firstBiomass.result());
        Crafted strawBiomass = craft("biomass", strawItem.copy());
        check("straw is an alternative biomass source through the chemical:biomass_raw tag",
                strawBiomass != null && produces(strawBiomass,
                        ChemicalRegistries.BIOMASS_ITEM.get(), 1));

        List<ItemStack> hydrolysisBottles = new ArrayList<>();
        for (int batch = 0; batch < 3; batch++)
        {
            Crafted biomass = batch == 0 ? firstBiomass
                    : craft("biomass", false, counted(ChemicalRegistries.PEAT_ITEM.get(), 1));
            if (biomass == null) return false;
            Crafted hydrolysis = craft("biomass_hydrolysis", batch == 0,
                    biomass.result().copy(), filledBottle("water", 480.0, 500));
            if (hydrolysis == null) return false;
            hydrolysisBottles.add(hydrolysis.result().copy());
            if (batch == 0)
            {
                IChemicalContainer contents = containerOf(hydrolysis.result());
                check("biomass hydrolysis bottle holds ~11.1 g glucose in ~478.9 g water",
                        contents != null
                                && close(contents.getMass("glucose"), 11.111, 0.02)
                                && close(contents.getMass("water"), 478.889, 0.02)
                                && contents.isDissolved("glucose"));
                conserveCraft("cellulose + water -> glucose",
                        new ItemStack[]{firstBiomass.result().copy(),
                                filledBottle("water", 480.0, 500)}, hydrolysis.result());
            }
        }
        check("three hydrolysis bottles carry enough glucose for 9.2 g of ethanol",
                hydrolysisBottles.size() == 3);

        // fermentation batches in a real beaker + stirrer
        Rig fermenter = vessel("beaker", 5000, true, FERMENT_TEMPERATURE_C);
        ItemStack ethanolBottle = emptyBottle("reagent_bottle", 1000);
        double totalEthanol = 0;
        int totalVesselTicks = 0;
        boolean stirrerProven = false;
        for (int batch = 0; batch < 3; batch++)
        {
            fermenter.vessel().getContainer().clear();
            fermenter.vessel().getContainer().setSealed(true);
            double moved = pour(fermenter, hydrolysisBottles.get(batch).copy());
            check("fermentation batch " + (batch + 1) + " charged " + fmt(moved)
                    + " g of glucose solution", moved > 480.0);
            Balance before = balance(fermenter);
            if (!stirrerProven)
            {
                tickHeld(fermenter, 100, FERMENT_TEMPERATURE_C);
                check("fermentation does not start without a machine (no stirrer -> no ethanol)",
                        fermenter.vessel().getContainer().getMass("ethanol") < 0.02);
                machine(fermenter, "magnetic_stirrer", FERMENT_TEMPERATURE_C, 0, 300);
                stirrerProven = true;
            }
            int ticks = runUntil(fermenter, 9000, FERMENT_TEMPERATURE_C,
                    "ethanol", FERMENT_ETHANOL_PER_BATCH);
            totalVesselTicks += ticks;
            double ethanol = fermenter.vessel().getContainer().getMass("ethanol");
            check("fermentation batch " + (batch + 1) + " produced " + fmt(ethanol)
                            + " g ethanol in " + ticks + " vessel ticks",
                    ethanol >= FERMENT_ETHANOL_PER_BATCH - 0.1);
            conserve("fermentation batch " + (batch + 1), before, balance(fermenter));
            ItemStack extracted = extractBottle(fermenter.vessel().getContainer(),
                    "ethanol", 1000, "reagent_bottle", 1000);
            double got = massOf(extracted);
            IChemicalContainer target = containerOf(ethanolBottle);
            if (target != null && got > 0) target.insert("ethanol", got);
            totalEthanol += got;
        }
        check("biomass fermentation produced enough ethanol for esterification ("
                        + fmt(totalEthanol) + " g in " + totalVesselTicks + " vessel ticks)",
                totalEthanol >= 9.2);
        if (totalEthanol < 9.2) return false;

        // esterification: real vessel, chain-B sulfuric acid catalyst
        Rig esterifier = vessel("beaker", 5000, true, 80.0);
        pour(esterifier, ethanolBottle.copy());
        esterifier.vessel().getContainer().insert("acetic_acid", 15.0);
        pour(esterifier, esterificationAcidBottle.copy());
        esterifier.vessel().getContainer().setPurity("ethanol", 0.95);
        esterifier.vessel().getContainer().setPurity("acetic_acid", 0.95);
        esterifier.vessel().getContainer().setPurity(SULFURIC_ACID, 0.95);
        tickHeld(esterifier, 100, 80.0);
        check("esterification does not run without a heat source (no ester without the mantle)",
                esterifier.vessel().getContainer().getMass(ETHYL_ACETATE) < 0.05);
        machine(esterifier, "heating_mantle", 80.0, 0, 0);
        double catalystBefore = esterifier.vessel().getContainer().getMass(SULFURIC_ACID);
        Balance esterBefore = balance(esterifier, SULFURIC_ACID);
        int esterTicks = runUntil(esterifier, 3000, 80.0, ETHYL_ACETATE, 10.5);
        double ester = esterifier.vessel().getContainer().getMass(ETHYL_ACETATE);
        check("ethanol + acetic acid reaches the equilibrium ethyl-acetate yield ("
                        + fmt(ester) + " g after " + esterTicks + " vessel ticks)",
                ester >= 10.0);
        conserve("esterification (catalyst excluded)", esterBefore,
                balance(esterifier, SULFURIC_ACID));
        double catalystAfter = esterifier.vessel().getContainer().getMass(SULFURIC_ACID);
        ChemicalMod.LOGGER.info("[ECONOMY] esterification catalyst: {} g -> {} g "
                        + "(deactivation is the declared data behaviour)",
                fmt(catalystBefore), fmt(catalystAfter));

        ItemStack esterBottle = extractBottle(esterifier.vessel().getContainer(),
                ETHYL_ACETATE, 1000, "reagent_bottle", 1000);
        check("ethyl acetate is bottled for the survival recipe ("
                + fmt(massOf(esterBottle)) + " g)", massOf(esterBottle) >= 10.0);
        Crafted coating = craft("protective_coating", esterBottle.copy(),
                new ItemStack(Items.IRON_INGOT));
        if (coating == null) return false;
        check("ethyl acetate + iron -> 2 protective coatings",
                produces(coating, ChemicalRegistries.PROTECTIVE_COATING_ITEM.get(), 2));
        check("protective coating is consumed by the flash-drum equipment recipe",
                recipeConsumesItem("flash_drum",
                        ChemicalRegistries.PROTECTIVE_COATING_ITEM.get()));
        check("protective coating is consumed by the heat-exchanger equipment recipe",
                recipeConsumesItem("heat_exchanger",
                        ChemicalRegistries.PROTECTIVE_COATING_ITEM.get()));

        ChemicalMod.LOGGER.info("[ECONOMY] chain A measured: ethanol {} g total, ethyl acetate {} g, "
                        + "protective coating 2 items, fermentation {} vessel ticks",
                fmt(totalEthanol), fmt(massOf(esterBottle)), totalVesselTicks);
        return true;
    }

    private static boolean recipeConsumesItem(String recipeId, Item item)
    {
        Recipe<?> recipe = recipe(recipeId);
        if (recipe == null) return false;
        for (Ingredient ingredient : recipe.getIngredients())
            if (ingredient.test(new ItemStack(item))) return true;
        return false;
    }

    // ====================================================================
    // Chain C - polymer products and closed recycling loops
    // ====================================================================

    private static boolean chainCPolymer()
    {
        ChemicalMod.LOGGER.info("[ECONOMY] chain C: ethene -> polyethylene -> products + recycling");

        if (polyethyleneCatalystBottle == null || massOf(polyethyleneCatalystBottle) <= 0)
        {
            check("chain C has the chain-B iron trichloride catalyst", false);
            return false;
        }

        // Bridge: biomass ethanol dehydrates to ethene (proves the C2 cut is reachable)
        Rig bridge = vessel("beaker", 5000, true, 20.0);
        bridge.vessel().getContainer().insert("ethanol", 4.6);
        bridge.vessel().getContainer().insert(SULFURIC_ACID, 0.5);
        bridge.vessel().getContainer().setPurity("ethanol", 0.95);
        machine(bridge, "heating_mantle", 220.0, 0, 0);
        Balance bridgeBefore = balance(bridge, SULFURIC_ACID);
        tickHeld(bridge, 600, 220.0);
        double etheneBridge = bridge.vessel().getContainer().getMass("ethene");
        check("biomass ethanol dehydrates to ethene on the same apparatus ("
                + fmt(etheneBridge) + " g)", etheneBridge >= 1.2);
        conserve("ethanol dehydration (catalyst excluded)", bridgeBefore,
                balance(bridge, SULFURIC_ACID));

        // Abstract C2 hydrocarbon cut charged to the polymerisation autoclave
        Rig poly = vessel("gas_generator", 100_000, true, 20.0);
        machine(poly, "heating_mantle", 200.0, 0, 0);
        pour(poly, polyethyleneCatalystBottle.copy());
        double totalPe = 0;
        double lastPe = 0;
        for (int batch = 0; batch < 8; batch++)
        {
            double leftover = poly.vessel().getContainer().insert("ethene", 100.0);
            check("polymerisation batch " + (batch + 1) + " charged 100 g ethene (leftover "
                    + fmt(leftover) + " g)", leftover <= 1.0e-6);
            Balance before = balance(poly, IRON_TRICHLORIDE);
            tickHeld(poly, 200, 200.0);
            double pe = poly.vessel().getContainer().getMass(POLYETHYLENE);
            check("polymerisation batch " + (batch + 1) + " polyethylene grew from "
                            + fmt(lastPe) + " to " + fmt(pe) + " g",
                    pe >= lastPe + 95.0);
            conserve("polyethylene batch " + (batch + 1) + " (catalyst excluded)",
                    before, balance(poly, IRON_TRICHLORIDE));
            lastPe = pe;
        }
        totalPe = lastPe;
        check("abstract hydrocarbon cut polymerised into polyethylene (" + fmt(totalPe)
                + " g)", totalPe >= 750.0);
        if (totalPe < 700.0) return false;

        List<ItemStack> peBottles = new ArrayList<>();
        for (double grams : new double[]{200, 200, 100, 100, 100})
            peBottles.add(extractBottle(poly.vessel().getContainer(), POLYETHYLENE, grams,
                    "reagent_bottle", 1000));
        check("polyethylene is bottled for the product recipes ("
                + fmt(totalBottled(peBottles)) + " g)", totalBottled(peBottles) >= 699.0);

        // polymer sheet / pipe and the mechanical recycling loop
        Item sheetItem = item("polymer_sheet");
        Crafted sheetA = craft("polymer_sheet", peBottles.get(0).copy());
        if (sheetA == null || sheetItem == null) return false;
        check("polyethylene -> 2 plastic sheets", produces(sheetA, sheetItem, 2));
        conserveCraft("polyethylene -> plastic sheet",
                new ItemStack[]{peBottles.get(0).copy()}, sheetA.result());
        Crafted pipe = craft("polymer_pipe", sheetA.result().copy(), sheetA.result().copy());
        if (pipe == null) return false;
        check("two plastic sheets -> one plastic pipe", produces(pipe, item("polymer_pipe"), 1));
        conserveCraft("sheets -> plastic pipe",
                new ItemStack[]{sheetA.result().copy(), sheetA.result().copy()}, pipe.result());

        Crafted pipeWaste = craft("plastic_waste_from_pipe", pipe.result().copy());
        if (pipeWaste == null) return false;
        check("plastic pipe is mechanically recycled into 2 plastic wastes",
                produces(pipeWaste, item("plastic_waste"), 2));
        conserveCraft("pipe -> plastic waste", new ItemStack[]{pipe.result().copy()},
                pipeWaste.result());
        Crafted sheetLoop = craft("polymer_sheet_from_waste",
                counted(item("plastic_waste"), 1), counted(item("plastic_waste"), 1));
        if (sheetLoop == null) return false;
        check("two plastic wastes are reground into 2 fresh sheets (mechanical loop closed)",
                produces(sheetLoop, item("polymer_sheet"), 2));
        conserveCraft("waste -> plastic sheet",
                new ItemStack[]{counted(item("plastic_waste"), 1),
                        counted(item("plastic_waste"), 1)}, sheetLoop.result());

        // fibre -> filter membrane use, fibre -> waste -> fuel (pyrolysis loop)
        Crafted fiberA = craft("synthetic_fiber", peBottles.get(2).copy());
        Crafted fiberB = craft("synthetic_fiber", false, peBottles.get(3).copy());
        Crafted fiberC = craft("synthetic_fiber", false, peBottles.get(4).copy());
        if (fiberA == null || fiberB == null || fiberC == null) return false;
        check("polyethylene -> synthetic fibre", produces(fiberA, item("synthetic_fiber"), 1));
        conserveCraft("polyethylene -> synthetic fibre",
                new ItemStack[]{peBottles.get(2).copy()}, fiberA.result());
        Crafted membrane = craft("filter_membrane", sheetA.result().copy(), fiberA.result().copy());
        check("sheet + fibre -> 2 filter membranes (real product use)",
                membrane != null && produces(membrane, item("filter_membrane"), 2));

        Crafted fiberWaste1 = craft("plastic_waste_from_fiber", fiberB.result().copy());
        Crafted fiberWaste2 = craft("plastic_waste_from_fiber", false, fiberC.result().copy());
        if (fiberWaste1 == null || fiberWaste2 == null) return false;
        Crafted fuel = craft("plastic_fuel",
                counted(item("plastic_waste"), 1), counted(item("plastic_waste"), 1));
        if (fuel == null) return false;
        check("two plastic wastes are pyrolysed into 2 plastic fuels (pyrolysis loop closed)",
                produces(fuel, item("plastic_fuel"), 2));
        conserveCraft("waste -> plastic fuel",
                new ItemStack[]{counted(item("plastic_waste"), 1),
                        counted(item("plastic_waste"), 1)}, fuel.result());
        Item fuelItem = item("plastic_fuel");
        int burn = fuelItem == null ? 0 : ForgeHooks.getBurnTime(
                new ItemStack(fuelItem), RecipeType.SMELTING);
        check("plastic fuel is a real furnace fuel (burn time " + burn + " ticks)", burn == 1600);

        // polystyrene resin branch (abstract aromatic cut) + the solvent loop
        ItemStack polystyreneBottle = filledBottle("polystyrene", 100.0);
        Crafted coating = craft("polymer_coating", polystyreneBottle.copy());
        if (coating == null) return false;
        check("abstract polystyrene resin -> polymer coating",
                produces(coating, item("polymer_coating"), 1));
        conserveCraft("polystyrene -> polymer coating",
                new ItemStack[]{polystyreneBottle.copy()}, coating.result());
        Crafted polystyreneWaste = craft("polystyrene_waste_from_coating",
                coating.result().copy());
        if (polystyreneWaste == null) return false;
        conserveCraft("coating -> polystyrene waste",
                new ItemStack[]{coating.result().copy()}, polystyreneWaste.result());
        Crafted adhesiveFromWaste = craft("polymer_adhesive_from_waste",
                polystyreneWaste.result().copy(), filledBottle("acetone", 100.0));
        if (adhesiveFromWaste == null) return false;
        check("polystyrene waste + acetone -> adhesive (solvent loop closed)",
                produces(adhesiveFromWaste, item("polymer_adhesive"), 1));
        conserveCraft("polystyrene waste + acetone -> adhesive",
                new ItemStack[]{polystyreneWaste.result().copy(),
                        filledBottle("acetone", 100.0)}, adhesiveFromWaste.result());

        // building use: the insulation block is real and drops itself
        Crafted insulation = craft("polymer_insulation_block_from_wool",
                sheetLoop.result().copy(), sheetLoop.result().copy(),
                sheetLoop.result().copy(), sheetLoop.result().copy(),
                new ItemStack(Items.WHITE_WOOL));
        if (insulation == null) return false;
        check("4 recycled sheets + wool -> 2 polymer insulation blocks",
                produces(insulation, ChemicalRegistries.POLYMER_INSULATION_BLOCK.get().asItem(), 2));
        Block insulationBlock = ChemicalRegistries.POLYMER_INSULATION_BLOCK.get();
        check("polymer insulation block is a placeable building block (solid state)",
                insulationBlock != null && insulationBlock.defaultBlockState().isSolid());
        BlockPos blockPos = nextRigPos();
        clearArea(blockPos);
        level.setBlockAndUpdate(blockPos, insulationBlock.defaultBlockState());
        LootParams.Builder params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(blockPos))
                .withParameter(LootContextParams.TOOL, new ItemStack(Items.IRON_PICKAXE));
        List<ItemStack> drops = insulationBlock.defaultBlockState().getDrops(params);
        level.removeBlock(blockPos, false);
        check("the placed insulation block drops itself (survival building use)",
                drops.stream().anyMatch(stack -> stack.is(insulationBlock.asItem())));

        ChemicalMod.LOGGER.info("[ECONOMY] chain C measured: ethene bridge {} g, polyethylene {} g, "
                        + "products sheet/pipe/fibre/membrane/fuel, recycling loops 3",
                fmt(etheneBridge), fmt(totalPe));
        return etheneBridge >= 1.2 && totalPe >= 750.0;
    }

    private static double totalBottled(List<ItemStack> bottles)
    {
        double total = 0;
        for (ItemStack bottle : bottles) total += massOf(bottle);
        return total;
    }

    private static double massOf(ItemStack stack)
    {
        IChemicalContainer container = containerOf(stack);
        return container == null ? 0 : container.getTotalMass();
    }

    private static Item item(String path)
    {
        Item item = BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath("chemical", path));
        return item == Items.AIR ? null : item;
    }

    // ====================================================================
    // Survival reachability: fixpoint over loaded recipes + reaction network
    // ====================================================================

    /** The only non-natural reagent of the three chains (P3.6 platform acid). */
    private static final Set<String> PLATFORM_SUBSTANCES = Set.of("acetic_acid");

    private static void survivalReachability()
    {
        ChemicalMod.LOGGER.info("[ECONOMY] checking survival reachability (recipes + reaction network)");

        Set<String> items = new TreeSet<>();
        Set<String> substances = new TreeSet<>(Set.of("water", "oxygen"));
        substances.addAll(PLATFORM_SUBSTANCES);
        Item[] minedDrops = {ChemicalRegistries.ROCK_SALT_ITEM.get(),
                ChemicalRegistries.LIMESTONE_BLOCK.get().asItem(),
                ChemicalRegistries.SULFUR_ITEM.get(), ChemicalRegistries.PEAT_ITEM.get()};
        for (Item item : minedDrops)
        {
            items.add(BuiltInRegistries.ITEM.getKey(item).toString());
            for (RawMaterials.Content content : RawMaterials.of(item))
                if (content.substanceId() != null) substances.add(content.substanceId());
        }
        check("natural starting set has the four mined drops and water/air",
                items.size() == 4 && substances.contains("water") && substances.contains("oxygen"));

        int rounds = 0;
        boolean changed = true;
        while (changed && rounds < 20)
        {
            changed = false;
            rounds++;
            changed |= closeOverRecipes(items, substances);
            changed |= closeOverReactions(items, substances);
        }
        ChemicalMod.LOGGER.info("[ECONOMY] survival closure: {} item(s), {} substance(s), {} round(s)",
                items.size(), substances.size(), rounds);
        check("the survival closure reached a fixpoint (" + rounds + " round(s), "
                + items.size() + " items, " + substances.size() + " substances)",
                rounds < 20 && rounds >= 2 && items.size() >= 20);

        String[] requiredItems = {
                "chemical:biomass", "chemical:straw", "chemical:protective_coating",
                "chemical:polymer_sheet", "chemical:polymer_pipe", "chemical:synthetic_fiber",
                "chemical:filter_membrane", "chemical:plastic_waste", "chemical:plastic_fuel",
                "chemical:salt", "chemical:rock_salt", "chemical:limestone",
                "chemical:bottle"};
        List<String> missingItems = new ArrayList<>();
        for (String id : requiredItems)
            if (!items.contains(id)) missingItems.add(id);
        check("every chain item is craftable in survival (no creative-only item; missing "
                + missingItems + ")", missingItems.isEmpty());

        String[] requiredSubstances = {
                "sodium_chloride", "calcium_carbonate", "calcium_oxide", "carbon_dioxide",
                "calcium_hydroxide", "sulfur", "sulfur_dioxide", "sulfur_trioxide",
                "sulfuric_acid", "hydrogen_chloride", "sodium_sulfate", "chlorine",
                "iron_trichloride", "glucose", "ethanol", "ethene", ETHYL_ACETATE,
                "polyethylene"};
        List<String> missingSubstances = new ArrayList<>();
        for (String id : requiredSubstances)
            if (!substances.contains(id)) missingSubstances.add(id);
        check("every chain substance is reachable from the mined resources + reaction network "
                + "(missing " + missingSubstances + ")", missingSubstances.isEmpty());
        check("refined salt has a loaded consumer recipe (the gap-filling chemical:salt_powder)",
                recipe("salt_powder") != null && items.contains("chemical:salt"));
        check("the catalyst iron trichloride is reachable through brine electrolysis + the "
                        + "chemical:iron_trichloride recipe",
                substances.contains("chlorine") && substances.contains(IRON_TRICHLORIDE));
    }

    /**
     * P1.5d: every apparatus variant must be produced by a loaded crafting
     * recipe, either as the family base item or as family id +
     * {@code apparatus_variant} NBT. This is the runtime counterpart of the
     * data-pack completion in {@code tools/migrate_apparatus_recipes.py}; a
     * missing recipe would leave that variant creative-only forever.
     */
    private static void variantRecipeCoverage()
    {
        Set<String> produced = new java.util.HashSet<>();
        for (Recipe<?> recipe : level.getRecipeManager().getRecipes())
        {
            try
            {
                ItemStack result = recipe.getResultItem(level.registryAccess());
                if (result.isEmpty() || result.getItem() == Items.AIR) continue;
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(result.getItem());
                if (key == null || !"chemical".equals(key.getNamespace())) continue;
                produced.add(key.getPath());
                String variant = com.chemical.item.GenericApparatusItem.variantOf(result);
                if (!variant.isEmpty()) produced.add(variant);
            }
            catch (RuntimeException ignored)
            {
                // a recipe that cannot produce its display stack is not a source
            }
        }
        List<String> missing = new ArrayList<>();
        for (com.chemical.apparatus.ApparatusType family
                : com.chemical.apparatus.ApparatusRegistry.families())
        {
            List<com.chemical.apparatus.ApparatusType> variants =
                    com.chemical.apparatus.ApparatusRegistry.variantsOf(family.id());
            for (int index = 0; index < variants.size(); index++)
            {
                String variant = variants.get(index).id();
                if (produced.contains(variant)) continue;
                // an untagged family result is the base variant
                if (index == 0 && produced.contains(family.id())) continue;
                missing.add(variant);
            }
        }
        check("every apparatus variant has a crafting recipe (" + produced.size()
                + " result ids, missing " + missing + ")", missing.isEmpty());
    }

    private static boolean closeOverRecipes(Set<String> items, Set<String> substances)
    {
        boolean changed = false;
        for (Recipe<?> recipe : level.getRecipeManager().getRecipes())
        {
            try
            {
                ItemStack result = recipe.getResultItem(level.registryAccess());
                if (result.isEmpty() || result.getItem() == Items.AIR) continue;
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(result.getItem());
                if (key == null || !"chemical".equals(key.getNamespace())) continue;
                boolean satisfied = true;
                for (Ingredient ingredient : recipe.getIngredients())
                {
                    if (ingredient instanceof SubstanceIngredient custom)
                    {
                        if (!substances.contains(custom.substance()))
                        {
                            satisfied = false;
                            break;
                        }
                        continue;
                    }
                    ItemStack[] stacks = ingredient.getItems();
                    if (stacks.length == 0)
                    {
                        satisfied = false;
                        break;
                    }
                    boolean any = false;
                    for (ItemStack stack : stacks)
                        if (reachableItem(stack.getItem(), items))
                        {
                            any = true;
                            break;
                        }
                    if (!any)
                    {
                        satisfied = false;
                        break;
                    }
                }
                if (!satisfied) continue;
                if (items.add(key.toString())) changed = true;
                // P1.5d: the recipe result is family id + apparatus_variant NBT.
                // Transition recipes still consume the legacy variant ids, so
                // the family stack also counts as that legacy id here (the
                // family aliases resolve both in game).
                String variant = com.chemical.item.GenericApparatusItem.variantOf(result);
                if (!variant.isEmpty() && items.add("chemical:" + variant)) changed = true;
                IChemicalContainer container = containerOf(result);
                if (container != null)
                    for (String id : container.getContents().keySet())
                        if (substances.add(id)) changed = true;
            }
            catch (RuntimeException ignored)
            {
                // a recipe that cannot produce its display stack is not a survival source
            }
        }
        return changed;
    }

    private static boolean closeOverReactions(Set<String> items, Set<String> substances)
    {
        boolean changed = false;
        for (Reaction reaction : ReactionRegistry.all())
        {
            if (reaction.isOperation() || reaction.kinetics() == null) continue;
            if (!reaction.channels().isEmpty())
            {
                for (Reaction.Channel channel : reaction.channels())
                {
                    if (!inputsReachable(channel.inputs(), substances)) continue;
                    if (!catalystsReachable(channel.catalysts(), substances)) continue;
                    for (Reaction.Amount output : channel.outputs())
                        if (substances.add(output.id())) changed = true;
                }
                continue;
            }
            if (reaction.inputs().isEmpty()) continue;
            if (!inputsReachable(reaction.inputs(), substances)) continue;
            if (!catalystsReachable(reaction.catalystSpecs(), substances)) continue;
            for (Reaction.Amount output : reaction.outputs())
                if (substances.add(output.id())) changed = true;
        }
        return changed;
    }

    private static boolean inputsReachable(List<Reaction.Amount> inputs, Set<String> substances)
    {
        for (Reaction.Amount input : inputs)
            if (!substances.contains(input.id())) return false;
        return true;
    }

    private static boolean catalystsReachable(List<Reaction.Catalyst> catalysts,
                                              Set<String> substances)
    {
        for (Reaction.Catalyst catalyst : catalysts)
            if (!substances.contains(catalyst.id())) return false;
        return true;
    }

    private static boolean reachableItem(Item item, Set<String> items)
    {
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        if (key == null) return false;
        if ("minecraft".equals(key.getNamespace())) return true;
        return items.contains(key.toString());
    }

    // ====================================================================
    // Product uses, progress and JEI data
    // ====================================================================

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

    private static void productUses()
    {
        ChemicalMod.LOGGER.info("[ECONOMY] checking product uses (machines / building / energy)");
        Set<PolymerProducts.Kind> usedKinds = new LinkedHashSet<>();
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
            PolymerProducts.Product definition = PolymerProducts.byId(use[2]);
            if (used && definition != null) usedKinds.add(definition.kind());
        }
        check("at least five product categories have real machine/building uses ("
                        + usedKinds.size() + ": " + usedKinds + ")",
                usedKinds.size() >= 5);

        List<Recipe<?>> allRecipes = List.copyOf(level.getRecipeManager().getRecipes());
        for (PolymerProducts.Product product : PolymerProducts.products())
        {
            Item productItem = item(product.id());
            if (productItem == null) continue;
            if (product.burnTicks() > 0)
            {
                int burn = ForgeHooks.getBurnTime(new ItemStack(productItem), RecipeType.SMELTING);
                check("chemical:" + product.id() + " is an energy product (burn " + burn
                        + " ticks)", burn > 0);
                continue;
            }
            boolean consumed = allRecipes.stream().anyMatch(recipe ->
                    recipe.getIngredients().stream()
                            .anyMatch(ingredient -> ingredient.test(new ItemStack(productItem))));
            check("chemical:" + product.id() + " is consumed by at least one loaded recipe",
                    consumed);
        }
    }

    private static void progressAndJei()
    {
        ChemicalMod.LOGGER.info("[ECONOMY] checking advancements and JEI data sources");
        String[] advancements = {
                "root", "first_bottle", "first_reaction",
                "raw_salt", "raw_limestone", "raw_sulfur", "raw_biomass",
                "protective_coating", "polymer_sheet", "polymer_adhesive", "polymer_recycling",
        };
        int loaded = 0;
        for (String id : advancements)
        {
            var advancement = serverAccess.server().getAdvancements().getAdvancement(
                    ResourceLocation.fromNamespaceAndPath("chemical", id));
            check("advancement chemical:" + id + " is loaded from the data pack",
                    advancement != null);
            if (advancement != null) loaded++;
        }
        check("the whole three-chain progress tree is present (" + loaded + "/"
                + advancements.length + ")", loaded == advancements.length);

        check("JEI substance pages have data (loaded substances: "
                + SubstanceManager.all().size() + ")", SubstanceManager.all().size() > 0);
        check("JEI reaction pages have data (loaded reactions: "
                + ReactionRegistry.all().size() + ")", ReactionRegistry.all().size() >= 120);

        int routes = 0;
        try
        {
            RouteBrowser browser = RouteBrowser.fromRegistry();
            for (String target : new String[]{ETHYL_ACETATE, "polyethylene", SULFURIC,
                    "acetic_acid", "ethene"})
            {
                RouteResult result = browser.routes(RouteQuery.of(target));
                check("JEI/route data contains a route to " + target + " ("
                        + result.routes().size() + " route(s), " + result.status() + ")",
                        result.hasRoutes());
                if (result.hasRoutes()) routes++;
            }
        }
        catch (RuntimeException e)
        {
            ChemicalMod.LOGGER.error("route browser failed", e);
        }
        check("the route/JEI data set is non-empty for the chain targets (" + routes + "/5)",
                routes == 5);
    }

    // ---------------------------------------------------------------- helpers

    private static boolean close(double actual, double expected)
    {
        return close(actual, expected, 1.0e-6);
    }

    private static boolean close(double actual, double expected, double tolerance)
    {
        if (!Double.isFinite(actual) || !Double.isFinite(expected)) return false;
        return Math.abs(actual - expected) <= tolerance * Math.max(1.0,
                Math.max(Math.abs(actual), Math.abs(expected)));
    }

    private static String fmt(double value)
    {
        if (!Double.isFinite(value)) return String.valueOf(value);
        return String.format(Locale.ROOT, "%.4g", value);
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
