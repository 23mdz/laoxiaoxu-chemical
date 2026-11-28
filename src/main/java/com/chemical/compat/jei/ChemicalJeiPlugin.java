package com.chemical.compat.jei;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
            new RecipeType<>(new ResourceLocation("chemical", "substance"), SubstanceInfo.class);
    public static final RecipeType<ReactionInfo> REACTION_TYPE =
            new RecipeType<>(new ResourceLocation("chemical", "reaction"), ReactionInfo.class);

    @Override
    public ResourceLocation getPluginUid()
    {
        return UID;
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration)
    {
        IGuiHelper gui = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(new SubstanceCategory(gui), new ReactionCategory(gui));
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration)
    {
        List<SubstanceInfo> substances = new ArrayList<>();
        for (Substance substance : SubstanceManager.all()) substances.add(new SubstanceInfo(substance));
        registration.addRecipes(SUBSTANCE_TYPE, substances);

        List<ReactionInfo> reactions = new ArrayList<>();
        for (Reaction reaction : ReactionRegistry.all()) reactions.add(new ReactionInfo(reaction));
        registration.addRecipes(REACTION_TYPE, reactions);
    }

    /** Wrapper so JEI can show a substance. */
    public record SubstanceInfo(Substance substance)
    {
        public String title()
        {
            return substance.nameEn() + " (" + substance.formula() + ")";
        }

        public String state()
        {
            return substance.state().name().toLowerCase(Locale.ROOT);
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

    /** Substance information page. */
    public static class SubstanceCategory implements IRecipeCategory<SubstanceInfo>
    {
        private static final int WIDTH = 176;
        private static final int HEIGHT = 62;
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
            graphics.drawString(font, recipe.title(), 4, 4, 0xFF202020, false);
            graphics.drawString(font, "state: " + recipe.state(), 4, 16, 0xFF404040, false);
            graphics.drawString(font, String.format(Locale.ROOT, "density: %.3f g/mL", substance.density()),
                    4, 26, 0xFF404040, false);
            graphics.drawString(font, String.format(Locale.ROOT, "M: %.2f g/mol  bp %.1f C  mp %.1f C",
                    substance.molarMass(), substance.boilingC(), substance.meltingC()), 4, 36, 0xFF404040, false);
            if (!substance.flags().isEmpty())
                graphics.drawString(font, "flags: " + String.join(", ", substance.flags()),
                        4, 46, 0xFF606060, false);
        }
    }

    /** Reaction information page. */
    public static class ReactionCategory implements IRecipeCategory<ReactionInfo>
    {
        private static final int WIDTH = 220;
        private static final int HEIGHT = 92;
        private final IDrawable background;
        private final IDrawable icon;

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

        @Override
        public void setRecipe(IRecipeLayoutBuilder builder, ReactionInfo recipe, IFocusGroup focuses)
        {
            // pure information page: no slots
        }

        @Override
        public void draw(ReactionInfo recipe, IRecipeSlotsView slots, GuiGraphics graphics,
                         double mouseX, double mouseY)
        {
            var font = Minecraft.getInstance().font;
            Reaction reaction = recipe.reaction();
            graphics.drawString(font, recipe.title(), 4, 4, 0xFF202020, false);
            String inputs = amounts(reaction.inputs());
            String outputs = amounts(reaction.outputs());
            graphics.drawString(font, "in:  " + inputs, 4, 18, 0xFF404040, false);
            graphics.drawString(font, "out: " + outputs, 4, 30, 0xFF404040, false);
            String range = String.format(Locale.ROOT, "temp %.0f..%.0f C  op %s",
                    reaction.minTemperature(), reaction.maxTemperature(), reaction.op());
            graphics.drawString(font, range, 4, 42, 0xFF606060, false);
            if (!reaction.catalysts().isEmpty())
                graphics.drawString(font, "catalyst: " + amounts(reaction.catalysts()), 4, 54, 0xFF606060, false);
            if (reaction.isMultiStep())
                graphics.drawString(font, "steps: " + reaction.steps().size(), 4, 66, 0xFF606060, false);
        }

        private static String amounts(List<Reaction.Amount> amounts)
        {
            StringBuilder sb = new StringBuilder();
            for (Reaction.Amount amount : amounts)
            {
                if (sb.length() > 0) sb.append(" + ");
                sb.append(amount.id()).append(' ').append(String.format(Locale.ROOT, "%.1f g", amount.grams()));
            }
            return sb.toString();
        }
    }
}
