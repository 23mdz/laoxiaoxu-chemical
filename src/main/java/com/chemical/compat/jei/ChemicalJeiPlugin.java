package com.chemical.compat.jei;

import com.chemical.ChemicalRegistries;
import com.chemical.api.Substance;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusVisibility;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.hazard.HazardAssessment;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.core.thermo.impl.GibbsFeasibility;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionFeasibility;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.reaction.route.Route;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteConditions;
import com.chemical.reaction.route.RouteResult;
import com.chemical.reaction.route.RouteSearch;
import com.chemical.reaction.route.RouteStep;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Optional JEI integration (stage 6). The class is only loaded when JEI is
 * present (JEI scans {@code @JeiPlugin}); the base mod never depends on JEI at
 * runtime. Substance and reaction info are read directly from the registries,
 * so data packs are reflected without extra code.
 */
@JeiPlugin
public class ChemicalJeiPlugin implements IModPlugin
{
    public static final ResourceLocation UID = new ResourceLocation("chemical", "jei");

    public static final RecipeType<SubstanceInfo> SUBSTANCE_TYPE =
            new RecipeType<>(new ResourceLocation(SubstancePageAccess.CATEGORY_ID), SubstanceInfo.class);
    public static final RecipeType<ReactionInfo> REACTION_TYPE =
            new RecipeType<>(new ResourceLocation("chemical", "reaction"), ReactionInfo.class);
    /** P3.6-4: open reaction routes computed from the network (never a fixed recipe table). */
    public static final RecipeType<RouteInfo> ROUTE_TYPE =
            new RecipeType<>(new ResourceLocation("chemical", "route"), RouteInfo.class);
    /** V9-a.1: one information page per built-in multiblock pattern (jar/resources side). */
    public static final RecipeType<MultiblockJeiModel.Model> MULTIBLOCK_TYPE =
            new RecipeType<>(new ResourceLocation("chemical", "multiblock"), MultiblockJeiModel.Model.class);

    @Override
    public ResourceLocation getPluginUid()
    {
        return UID;
    }

    /**
     * P1.8b/P3b-2: JEI lists one entry per active apparatus family. Every
     * registration-shell apparatus id that is not an active family id - the 71
     * legacy variants, a pack-removed family, and every official type hidden by
     * the internal P3b-2 filter - is removed at runtime. An empty active family
     * set therefore removes every apparatus stack instead of leaking the legacy
     * items. The active family entries and the recipe categories are left
     * untouched.
     */
    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime)
    {
        List<ItemStack> legacyStacks = new ArrayList<>();
        for (String id : ApparatusVisibility.hiddenRegistrationIds())
        {
            Item item = ChemicalRegistries.apparatusItem(id);
            if (item == null || item instanceof com.chemical.item.GenericApparatusItem) continue;
            legacyStacks.add(new ItemStack(item));
        }
        // JEI rejects an empty removal and removing nothing would be pointless.
        if (!legacyStacks.isEmpty())
        {
            runtime.getIngredientManager().removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, legacyStacks);
            com.chemical.ChemicalMod.LOGGER.info("JEI: removed {} legacy apparatus items, {} family items remain",
                    legacyStacks.size(), ApparatusVisibility.activeFamilyIds().size());
        }
        // V21.2: one-time diagnostic. The substance category has no slots, so
        // its only entry point is the catalyst list; log what JEI really kept.
        logSubstanceCatalystDiagnostics(runtime);
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration)
    {
        IGuiHelper gui = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(new SubstanceCategory(gui), new ReactionCategory(gui),
                new RouteCategory(gui), new MultiblockCategory(gui));
    }

    /** V9-a.1: pressing U on the multiblock controller opens the pattern pages. */
    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration)
    {
        // V21.2: the substance page has no slots, so JEI only lists the category
        // for an item registered as its catalyst. Register every real container
        // family (JEI keeps family items visible) plus the legacy reagent bottle.
        for (String apparatusId : SubstancePageAccess.catalystApparatusIds())
        {
            if (ApparatusRegistry.get(apparatusId).isEmpty())
            {
                com.chemical.ChemicalMod.LOGGER.info(
                        "JEI V21.2: substance catalyst apparatus '{}' is not active; skipped", apparatusId);
                continue;
            }
            Item catalyst = ChemicalRegistries.apparatusItem(apparatusId);
            if (catalyst == null)
            {
                com.chemical.ChemicalMod.LOGGER.warn(
                        "JEI V21.2: substance catalyst apparatus '{}' has no item", apparatusId);
                continue;
            }
            com.chemical.ChemicalMod.LOGGER.info("JEI V21.2: substance catalyst '{}' -> item '{}'",
                    apparatusId, BuiltInRegistries.ITEM.getKey(catalyst));
            registration.addRecipeCatalyst(new ItemStack(catalyst), SUBSTANCE_TYPE);
        }
        registration.addRecipeCatalyst(new ItemStack(ChemicalRegistries.MULTIBLOCK_CONTROLLER_ITEM.get()),
                MULTIBLOCK_TYPE);
    }

    /**
     * V21.2 one-time diagnostic: prints what JEI actually kept for the slot-less
     * substance category (visible/hidden catalysts and the categories found for
     * each catalyst focus). Never crashes JEI.
     */
    private static void logSubstanceCatalystDiagnostics(IJeiRuntime runtime)
    {
        try
        {
            var manager = runtime.getRecipeManager();
            var helpers = runtime.getJeiHelpers();
            long visible = manager.createRecipeCatalystLookup(SUBSTANCE_TYPE).get().count();
            long all = manager.createRecipeCatalystLookup(SUBSTANCE_TYPE).includeHidden().get().count();
            com.chemical.ChemicalMod.LOGGER.info(
                    "JEI V21.2 diagnostic: substance catalysts visible={} all={}", visible, all);
            for (String apparatusId : SubstancePageAccess.catalystApparatusIds())
            {
                if (ApparatusRegistry.get(apparatusId).isEmpty()) continue;
                Item item = ChemicalRegistries.apparatusItem(apparatusId);
                if (item == null) continue;
                ItemStack stack = new ItemStack(item);
                var typed = runtime.getIngredientManager().createTypedIngredient(VanillaTypes.ITEM_STACK, stack);
                if (typed.isEmpty())
                {
                    com.chemical.ChemicalMod.LOGGER.warn(
                            "JEI V21.2 diagnostic: no typed ingredient for catalyst '{}'", apparatusId);
                    continue;
                }
                IFocus<ItemStack> focus = helpers.getFocusFactory().createFocus(
                        RecipeIngredientRole.CATALYST, typed.get());
                List<ResourceLocation> categories = manager.createRecipeCategoryLookup()
                        .limitFocus(List.of(focus)).get()
                        .map(category -> category.getRecipeType().getUid()).toList();
                List<ResourceLocation> categoriesHidden = manager.createRecipeCategoryLookup()
                        .limitFocus(List.of(focus)).includeHidden().get()
                        .map(category -> category.getRecipeType().getUid()).toList();
                String uid = helpers.getStackHelper().getUniqueIdentifierForStack(stack, UidContext.Recipe);
                com.chemical.ChemicalMod.LOGGER.info(
                        "JEI V21.2 diagnostic: catalyst '{}' item='{}' uid='{}' categories={} includeHidden={}",
                        apparatusId, BuiltInRegistries.ITEM.getKey(item), uid, categories, categoriesHidden);
            }
        }
        catch (RuntimeException e)
        {
            com.chemical.ChemicalMod.LOGGER.warn("JEI V21.2 diagnostic failed", e);
        }
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration)
    {
        List<ReactionInfo> reactions = new ArrayList<>();
        for (Reaction reaction : ReactionRegistry.all()) reactions.add(new ReactionInfo(reaction));
        registration.addRecipes(REACTION_TYPE, reactions);

        // One information page per target that has at least one computed route.
        // Bounded and deterministic; the category shows the alternatives, so it
        // does not collapse the open reaction network into one recipe.
        List<RouteInfo> routes = new ArrayList<>();
        Map<String, RouteSearch.Result> routeEntries = new HashMap<>();
        try
        {
            RouteBrowser browser = RouteBrowser.fromRegistry();
            RouteSearch search = RouteSearch.of(browser);
            for (RouteResult result : browser.interestingTargets(4, 3, 80))
            {
                routes.add(new RouteInfo(result));
                RouteSearch.Result ranked = search.evaluate(result,
                        RouteSearch.Query.of(result.target()).withMaxRoutes(3));
                if (ranked.hasProposals()) routeEntries.put(result.target(), ranked);
            }
        }
        catch (RuntimeException e)
        {
            // JEI must never crash the mod when the reaction data is broken
            com.chemical.ChemicalMod.LOGGER.error("Could not compute JEI reaction routes", e);
        }
        registration.addRecipes(ROUTE_TYPE, routes);

        // V16: substance pages carry a candidate-route entry next to the uses
        // entry. Only targets with a computed route get the ranked line; every
        // other substance says "none computed" instead of inventing one.
        List<SubstanceInfo> substances = new ArrayList<>();
        for (Substance substance : SubstanceManager.all())
            substances.add(new SubstanceInfo(substance, routeEntries.get(substance.id())));
        registration.addRecipes(SUBSTANCE_TYPE, substances);

        // V9-a.1: multiblock patterns are read from the client's own resources
        // (jar + enabled resource packs); server data packs are a documented
        // v1 limitation of the JEI page.
        registration.addRecipes(MULTIBLOCK_TYPE, MultiblockJeiPatterns.loadModels());
    }

    /**
     * Wrapper so JEI can show a substance. The identity view is resolved once
     * per entry at registration time; the page itself never computes recipes.
     */
    public record SubstanceInfo(Substance substance, SubstanceIdentity identity,
                                List<String> routeSegments)
    {
        public SubstanceInfo(Substance substance, RouteSearch.Result routeSearch)
        {
            this(substance, SubstanceIdentity.of(substance,
                            SubstanceManager.extras(substance.id()).orElse(SpeciesExtras.EMPTY)),
                    SubstanceRouteLink.pageSegments(routeSearch));
        }

        public String title()
        {
            return identity.chemicalName() + " (" + substance.formula() + ")";
        }

        public String state()
        {
            return substance.state().name().toLowerCase(Locale.ROOT);
        }

        /**
         * V7.2b inferred-use line, e.g.
         * {@code "fertilizer (estimated), explosive (estimated)"}. V14-04
         * data-driven categories append their declared label when it differs
         * from the id, e.g. {@code "oxidizer/oxidizing agent (estimated)"}.
         * Pure {@link com.chemical.core.usecase.UseInference} data; the page
         * shows no recipe or acquisition information.
         */
        public String usesLine()
        {
            return com.chemical.core.usecase.UseInference.infer(substance).labelSummaryLine();
        }
    }

    /** Wrapper so JEI can show a reaction. */
    public record ReactionInfo(Reaction reaction)
    {
        public String title()
        {
            return reaction.id();
        }
    }

    /**
     * One JEI page for a target with computed production routes. The page shows
     * every route alternative the network returns (target, raw materials,
     * conditions/channels of the steps), it is not a lookup recipe.
     */
    public record RouteInfo(RouteResult result)
    {
        public String title()
        {
            return result.target();
        }
    }

    /**
     * Substance information page. V1.6 shows the identity of the species only:
     * chemical name, common name, hazard class/route and the drug effect
     * summary, plus the physical constants. It intentionally shows no recipe,
     * production or acquisition information.
     */
    public static class SubstanceCategory implements IRecipeCategory<SubstanceInfo>
    {
        private static final int WIDTH = SubstancePageLayout.WIDTH;
        private static final int HEIGHT = SubstancePageLayout.HEIGHT;
        private static final int LINE = SubstancePageLayout.LINE;
        private final IDrawable background;
        private final IDrawable icon;

        public SubstanceCategory(IGuiHelper gui)
        {
            this.background = gui.createBlankDrawable(WIDTH, HEIGHT);
            this.icon = gui.createDrawableItemStack(new net.minecraft.world.item.ItemStack(
                    net.minecraft.world.item.Items.GLASS_BOTTLE));
        }

        @Override
        public IDrawable getIcon()
        {
            return icon;
        }

        @Override
        public RecipeType<SubstanceInfo> getRecipeType()
        {
            return SUBSTANCE_TYPE;
        }

        @Override
        public Component getTitle()
        {
            return Component.translatable("chemical.jei.substances");
        }

        @Override
        public IDrawable getBackground()
        {
            return background;
        }

        @Override
        public void setRecipe(IRecipeLayoutBuilder builder, SubstanceInfo recipe, IFocusGroup focuses)
        {
            // pure information page: no slots
        }

        @Override
        public void draw(SubstanceInfo recipe, IRecipeSlotsView slots, GuiGraphics graphics,
                         double mouseX, double mouseY)
        {
            var font = Minecraft.getInstance().font;
            Substance substance = recipe.substance();
            SubstanceIdentity identity = recipe.identity();
            HazardAssessment hazard = HazardRegistry.assessment(substance);

            // V21.1/V21.3: wrap the effects and fit the segmented route block
            // (count / score+evidence / chain) first, then ask the pure layout
            // for row positions. V21.3 keeps score and evidence on one line and
            // elides the middle of an over-long chain instead of cutting it off.
            boolean hasFlags = !substance.flags().isEmpty();
            List<String> effects = SubstancePageLayout.wrap("effects: " + identity.effects(),
                    SubstancePageLayout.INNER_WIDTH, font::width,
                    SubstancePageLayout.EFFECT_MAX_LINES);
            int routeCapacity = SubstancePageLayout.routeCapacity(effects.size(), hasFlags);
            List<String> routes = SubstancePageLayout.routeLines(recipe.routeSegments(),
                    routeCapacity, font::width);
            SubstancePageLayout.Rows rows =
                    SubstancePageLayout.plan(effects.size(), hasFlags, routes.size());

            graphics.drawString(font, clipped(font, recipe.title()), 4, rows.titleY(),
                    0xFF202020, false);
            graphics.drawString(font, clipped(font, "common: " + identity.commonName()), 4,
                    rows.commonY(), 0xFF404040, false);
            graphics.drawString(font, clipped(font, "class/route: " + identity.category()), 4,
                    rows.hazardClassY(), 0xFF404040, false);
            graphics.drawString(font, clipped(font, "levels C/F/T/R: "
                    + hazardLevel(hazard.corrosiveLevel()) + "/" + hazardLevel(hazard.flammableLevel())
                    + "/" + hazardLevel(hazard.toxicLevel()) + "/" + hazardLevel(hazard.reactiveLevel())),
                    4, rows.levelsY(), 0xFF606060, false);
            int y = rows.effectsY();
            for (String line : effects)
            {
                graphics.drawString(font, line, 4, y, 0xFF404040, false);
                y += LINE;
            }
            graphics.drawString(font, String.format(Locale.ROOT,
                    "state: %s  density: %.3f g/mL", recipe.state(), substance.density()),
                    4, rows.stateY(), 0xFF404040, false);
            graphics.drawString(font, String.format(Locale.ROOT,
                    "M: %.2f g/mol  bp %.1f C  mp %.1f C",
                    substance.molarMass(), substance.boilingC(), substance.meltingC()),
                    4, rows.physicalY(), 0xFF404040, false);
            if (hasFlags)
            {
                graphics.drawString(font, clipped(font, "flags: " + String.join(", ", substance.flags())),
                        4, rows.flagsY(), 0xFF606060, false);
            }
            // V7.2b inferred uses (multi-use: e.g. fertilizer + explosive). This
            // line only reports the use estimate; the page still shows no
            // recipe, production or acquisition information.
            graphics.drawString(font, clipped(font, "uses: " + recipe.usesLine()), 4, rows.usesY(),
                    0xFF606060, false);
            // V16 candidate-route entry (V21.1: wrapped, numbers first; V21.3:
            // segmented and tail-preserving): the page links to the ranked route
            // alternatives; the rows are plain text so they never add a
            // synthetic recipe to JEI.
            y = rows.routesY();
            for (String line : routes)
            {
                graphics.drawString(font, line, 4, y, 0xFF606060, false);
                y += LINE;
            }
        }

        /** Draws one label, truncating it at the page width instead of overflowing. */
        private static String clipped(net.minecraft.client.gui.Font font, String line)
        {
            return font.plainSubstrByWidth(line, WIDTH - 8);
        }

        /** Compact hazard level, {@code -} for "not classified". */
        private static String hazardLevel(int level)
        {
            return level == HazardAssessment.UNKNOWN_LEVEL ? "-" : Integer.toString(level);
        }
    }

    /** Reaction information page. */
    public static class ReactionCategory implements IRecipeCategory<ReactionInfo>
    {
        /** Standard JEI page width; the slot grid stays inside this 176 px page. */
        private static final int WIDTH = 176;
        private static final int HEIGHT = 132;
        private static final int LINE = 10;
        /** One slot cell, in pixels. */
        private static final int SLOT = 18;
        private static final int SLOT_COLUMNS = 3;
        private static final int LEFT = 4;
        private static final int RIGHT = WIDTH - 4;
        /** Top row of the input slots (and, right-aligned, the output slots). */
        private static final int SLOT_TOP = 25;
        /** Catalyst slots sit below the input/output row, under their own label. */
        private static final int CATALYST_TOP = 56;
        /** Right-aligned output columns inside the 176 px page. */
        private static final int OUTPUT_X = RIGHT - SLOT_COLUMNS * SLOT;
        private final IDrawable background;
        private final IDrawable icon;
        /** V5.2: pure slot lists, cached once per reaction id. */
        private final Map<String, ReactionSlotPlan.Plan> plans = new HashMap<>();
        /** V5.2: display stacks; {@link ItemStack#EMPTY} means "draw text instead". */
        private final Map<String, ItemStack> displayStacks = new HashMap<>();
        /** P6b.5b: lazily loaded formation table; null until the first drawn page. */
        private GibbsFeasibility gibbsTable;

        public ReactionCategory(IGuiHelper gui)
        {
            this.background = gui.createBlankDrawable(WIDTH, HEIGHT);
            this.icon = gui.createDrawableItemStack(new net.minecraft.world.item.ItemStack(
                    net.minecraft.world.item.Items.BREWING_STAND));
        }

        @Override
        public IDrawable getIcon()
        {
            return icon;
        }

        @Override
        public RecipeType<ReactionInfo> getRecipeType()
        {
            return REACTION_TYPE;
        }

        @Override
        public Component getTitle()
        {
            return Component.translatable("chemical.jei.reactions");
        }

        @Override
        public IDrawable getBackground()
        {
            return background;
        }

        /** P6b.5b: bundled formation table, loaded once per category instance. */
        private GibbsFeasibility gibbsTable()
        {
            if (gibbsTable == null) gibbsTable = GibbsFeasibility.loadBundled();
            return gibbsTable;
        }

        @Override
        public void setRecipe(IRecipeLayoutBuilder builder, ReactionInfo recipe, IFocusGroup focuses)
        {
            ReactionSlotPlan.Plan plan = planOf(recipe);
            addSlots(builder, plan.inputs(), RecipeIngredientRole.INPUT, LEFT, SLOT_TOP);
            addSlots(builder, plan.outputs(), RecipeIngredientRole.OUTPUT, OUTPUT_X, SLOT_TOP);
            addSlots(builder, plan.catalysts(), RecipeIngredientRole.CATALYST, LEFT, CATALYST_TOP);
        }

        /** V5.2: real input/catalyst/output slots; skipped amounts are drawn as text. */
        private void addSlots(IRecipeLayoutBuilder builder, List<ReactionSlotPlan.Slot> slots,
                              RecipeIngredientRole role, int x0, int y0)
        {
            int visible = Math.min(slots.size(), SLOT_COLUMNS);
            for (int index = 0; index < visible; index++)
            {
                ItemStack stack = stackOf(slots.get(index));
                if (stack.isEmpty()) continue;
                IRecipeSlotBuilder slot = builder.addSlot(role,
                        x0 + (index % SLOT_COLUMNS) * SLOT, y0 + (index / SLOT_COLUMNS) * SLOT);
                if (role == RecipeIngredientRole.OUTPUT) slot.setOutputSlotBackground();
                slot.addItemStack(stack);
            }
        }

        @Override
        public void draw(ReactionInfo recipe, IRecipeSlotsView slots, GuiGraphics graphics,
                         double mouseX, double mouseY)
        {
            var font = Minecraft.getInstance().font;
            Reaction reaction = recipe.reaction();
            ReactionSlotPlan.Plan plan = planOf(recipe);

            graphics.drawString(font, clipped(font, recipe.title()), LEFT, 4, 0xFF202020, false);
            if (!plan.inputs().isEmpty())
                graphics.drawString(font, "in", LEFT, 15, 0xFF404040, false);
            String outLabel = "out";
            if (!plan.outputs().isEmpty())
                graphics.drawString(font, outLabel, RIGHT - font.width(outLabel), 15,
                        0xFF404040, false);
            if (!plan.catalysts().isEmpty())
                graphics.drawString(font, "catalyst", LEFT, 46, 0xFF404040, false);

            graphics.drawString(font, clipped(font, String.format(Locale.ROOT,
                            "temp %.0f..%.0f C  op %s", reaction.minTemperature(),
                            reaction.maxTemperature(), reaction.op())),
                    LEFT, 78, 0xFF606060, false);
            if (reaction.kinetics() != null)
                graphics.drawString(font, clipped(font, String.format(Locale.ROOT,
                                "ODE k0 %.3g 1/s  Ea %.0f kJ/mol%s", reaction.kinetics().k0(),
                                reaction.kinetics().eaKj(), reaction.kinetics().reversible()
                                        ? "  reversible" : "")),
                        LEFT, 88, 0xFF606060, false);

            // V5.2: an amount whose display item is missing (or that does not
            // fit the one visible row) is still information: draw it as text
            // under the slot rows instead of leaving a silent hole or crashing.
            List<String> textOnly = textOnlySlots(plan);
            if (!textOnly.isEmpty())
                drawWrapped(font, graphics, "text: " + String.join(", ", textOnly),
                        LEFT, 98, 0xFF806000, WIDTH - 8, 2);

            // P6b.5b: three-state Gibbs badge, bottom-right. UNKNOWN renders as
            // "?" and is never drawn as INFEASIBLE; a broken/missing table falls
            // back to UNKNOWN instead of crashing the JEI page.
            ReactionFeasibility.Badge badge;
            try
            {
                badge = ReactionFeasibility.badge(reaction, gibbsTable());
            }
            catch (RuntimeException e)
            {
                badge = ReactionFeasibility.unknownBadge();
            }
            graphics.drawString(font, badge.text(), WIDTH - 4 - font.width(badge.text()),
                    HEIGHT - 11, badge.color(), false);
        }

        /** Cached pure slot plan of one reaction (JSON order preserved). */
        private ReactionSlotPlan.Plan planOf(ReactionInfo recipe)
        {
            Reaction reaction = recipe.reaction();
            String key = reaction.id();
            if (key == null) return ReactionSlotPlan.of(reaction);
            return plans.computeIfAbsent(key, ignored -> ReactionSlotPlan.of(reaction));
        }

        /** Cached display stack; empty means "draw text instead". */
        private ItemStack stackOf(ReactionSlotPlan.Slot slot)
        {
            String key = slot.role() + "|" + slot.id() + "|" + slot.grams() + "|" + slot.purity();
            return displayStacks.computeIfAbsent(key, ignored -> ReactionSlotPlan.itemStack(slot));
        }

        /** Amounts that get no slot: no display item, or more than one visible row. */
        private List<String> textOnlySlots(ReactionSlotPlan.Plan plan)
        {
            List<String> text = new ArrayList<>();
            collectTextOnly(plan.inputs(), text);
            collectTextOnly(plan.catalysts(), text);
            collectTextOnly(plan.outputs(), text);
            return text;
        }

        private void collectTextOnly(List<ReactionSlotPlan.Slot> slots, List<String> text)
        {
            for (int index = 0; index < slots.size(); index++)
            {
                ReactionSlotPlan.Slot slot = slots.get(index);
                if (index >= SLOT_COLUMNS || stackOf(slot).isEmpty()) text.add(slot.label());
            }
        }

        /** Draws one page label, truncating it at the page width instead of overflowing. */
        private static String clipped(net.minecraft.client.gui.Font font, String line)
        {
            return font.plainSubstrByWidth(line, WIDTH - 8);
        }

        /** Draws up to {@code maxLines} wrapped lines and returns the next free y. */
        private static int drawWrapped(net.minecraft.client.gui.Font font, GuiGraphics graphics,
                                       String text, int x, int y, int color, int width, int maxLines)
        {
            String rest = text;
            for (int line = 0; line < maxLines && !rest.isEmpty(); line++)
            {
                String part = font.plainSubstrByWidth(rest, width);
                graphics.drawString(font, part, x, y, color, false);
                y += LINE;
                rest = rest.substring(part.length()).stripLeading();
            }
            return y;
        }
    }

    /**
     * P3.6-4 route information page. The first route of the target is drawn in
     * full (ordered steps, raw materials, conditions and channel ids); the
     * remaining alternatives are summarised so a player sees the open network
     * instead of one recipe.
     */
    /**
     * V9-a.1 multiblock pattern information page: summary, per-layer text grid,
     * symbol legend, ports and the material/controller ingredients. No recipe
     * is invented here; the page is built from the pattern JSON only.
     */
    public static class MultiblockCategory implements IRecipeCategory<MultiblockJeiModel.Model>
    {
        private static final int WIDTH = 320;
        private static final int HEIGHT = 300;
        private static final int LINE = 9;
        private static final int COLUMNS = 3;
        private final IDrawable background;
        private final IDrawable icon;

        public MultiblockCategory(IGuiHelper gui)
        {
            this.background = gui.createBlankDrawable(WIDTH, HEIGHT);
            this.icon = gui.createDrawableItemStack(new ItemStack(
                    ChemicalRegistries.MULTIBLOCK_CONTROLLER_ITEM.get()));
        }

        @Override
        public IDrawable getIcon()
        {
            return icon;
        }

        @Override
        public RecipeType<MultiblockJeiModel.Model> getRecipeType()
        {
            return MULTIBLOCK_TYPE;
        }

        @Override
        public Component getTitle()
        {
            return Component.translatable("chemical.jei.multiblocks");
        }

        @Override
        public IDrawable getBackground()
        {
            return background;
        }

        @Override
        public void setRecipe(IRecipeLayoutBuilder builder, MultiblockJeiModel.Model recipe, IFocusGroup focuses)
        {
            builder.addSlot(RecipeIngredientRole.CATALYST, 4, 4)
                    .addItemStack(new ItemStack(ChemicalRegistries.MULTIBLOCK_CONTROLLER_ITEM.get()));
            int index = 0;
            for (String blockId : recipe.materials())
            {
                ResourceLocation id = ResourceLocation.tryParse(blockId);
                if (id == null) continue;
                Item item = BuiltInRegistries.ITEM.get(id);
                if (item == net.minecraft.world.item.Items.AIR) continue;
                int x = 4 + (index % 16) * 18;
                int y = HEIGHT - 22 - (index / 16) * 18;
                if (y < 4) break;
                // INPUT so the block ids are also listed as "uses" (U) of the materials.
                builder.addSlot(RecipeIngredientRole.INPUT, x, y).addItemStack(new ItemStack(item));
                index++;
            }
        }

        @Override
        public void draw(MultiblockJeiModel.Model recipe, IRecipeSlotsView slots, GuiGraphics graphics,
                         double mouseX, double mouseY)
        {
            var font = Minecraft.getInstance().font;
            int y = 4;
            for (String line : recipe.summaryLines())
            {
                graphics.drawString(font, font.plainSubstrByWidth(line, WIDTH - 28), 24, y, 0xFF202020, false);
                y += LINE;
            }
            y += 4;
            int perColumn = Math.max(1, (recipe.layers().size() + COLUMNS - 1) / COLUMNS);
            int rowsPerLayer = 0;
            for (MultiblockJeiModel.Layer layer : recipe.layers())
                rowsPerLayer = Math.max(rowsPerLayer, layer.rows().size());
            int blockHeight = (rowsPerLayer + 1) * LINE + 3;
            int legendTop = y + perColumn * blockHeight + 2;
            for (int i = 0; i < recipe.layers().size(); i++)
            {
                MultiblockJeiModel.Layer layer = recipe.layers().get(i);
                int col = i / perColumn;
                int row = i % perColumn;
                int x = 4 + col * (WIDTH - 8) / COLUMNS;
                int ly = y + row * blockHeight;
                graphics.drawString(font, "y=" + layer.y(), x, ly, 0xFF404040, false);
                ly += LINE;
                for (String rowText : layer.rows())
                {
                    graphics.drawString(font, rowText, x, ly, 0xFF303030, false);
                    ly += LINE;
                }
            }
            int legendY = legendTop;
            for (MultiblockJeiModel.Legend entry : recipe.legend())
            {
                String text = entry.symbol() + " = " + String.join(" | ", entry.blocks())
                        + (entry.optional() ? " (optional)" : "");
                graphics.drawString(font, font.plainSubstrByWidth(text, WIDTH - 8), 4, legendY,
                        0xFF505050, false);
                legendY += LINE;
                if (legendY > HEIGHT - 26) break;
            }
        }
    }

    public static class RouteCategory implements IRecipeCategory<RouteInfo>
    {
        private static final int WIDTH = 256;
        private static final int HEIGHT = 96;
        private final IDrawable background;
        private final IDrawable icon;

        public RouteCategory(IGuiHelper gui)
        {
            this.background = gui.createBlankDrawable(WIDTH, HEIGHT);
            this.icon = gui.createDrawableItemStack(new net.minecraft.world.item.ItemStack(
                    net.minecraft.world.item.Items.COMPASS));
        }

        @Override
        public IDrawable getIcon()
        {
            return icon;
        }

        @Override
        public RecipeType<RouteInfo> getRecipeType()
        {
            return ROUTE_TYPE;
        }

        @Override
        public Component getTitle()
        {
            return Component.translatable("chemical.jei.routes");
        }

        @Override
        public IDrawable getBackground()
        {
            return background;
        }

        @Override
        public void setRecipe(IRecipeLayoutBuilder builder, RouteInfo recipe, IFocusGroup focuses)
        {
            // pure information page: no slots
        }

        @Override
        public void draw(RouteInfo recipe, IRecipeSlotsView slots, GuiGraphics graphics,
                         double mouseX, double mouseY)
        {
            RouteResult result = recipe.result();
            if (result.routes().isEmpty()) return;
            var font = Minecraft.getInstance().font;
            graphics.drawString(font, result.target() + "  (" + result.routes().size() + " route(s))",
                    4, 4, 0xFF202020, false);
            int y = 16;
            for (int i = 0; i < Math.min(2, result.routes().size()); i++)
            {
                Route route = result.routes().get(i);
                graphics.drawString(font, font.plainSubstrByWidth(
                                (i + 1) + ". " + route.summaryText(), WIDTH - 8),
                        4, y, 0xFF303030, false);
                y += 10;
            }
            Route first = result.routes().get(0);
            graphics.drawString(font, font.plainSubstrByWidth(
                            "raw: " + String.join(", ", first.rawMaterials()), WIDTH - 8),
                    4, y, 0xFF505050, false);
            y += 10;
            for (RouteStep step : first.steps())
            {
                RouteConditions conditions = step.conditions();
                String summary = conditions.summary();
                String catalysts = step.catalystIds().isEmpty()
                        ? "" : "  cat: " + String.join(",", step.catalystIds());
                String line = step.displayId() + catalysts
                        + (summary.isEmpty() ? "" : "  [" + summary + "]");
                graphics.drawString(font, font.plainSubstrByWidth(line, WIDTH - 8), 4, y,
                        0xFF606060, false);
                y += 9;
                if (y > HEIGHT - 12) break;
            }
        }
    }
}
