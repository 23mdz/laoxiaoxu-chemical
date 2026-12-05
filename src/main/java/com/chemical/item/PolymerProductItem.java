package com.chemical.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * A crafted polymer product (sheet, pipe, fibre, adhesive, coating, filter,
 * grease, fuel, waste). Shows the P3.7 product tooltip and, for the pyrolysis
 * fuel, declares a furnace burn time so the product is an actual energy item
 * instead of a decorative trophy.
 */
public class PolymerProductItem extends Item
{
    private final PolymerProducts.Product product;

    public PolymerProductItem(PolymerProducts.Product product)
    {
        super(new Item.Properties());
        this.product = product;
    }

    public PolymerProducts.Product product()
    {
        return product;
    }

    @Override
    public int getBurnTime(ItemStack itemStack, @Nullable RecipeType<?> recipeType)
    {
        return product.burnTicks();
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip,
                                TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        PolymerProducts.appendTooltip(stack, tooltip);
    }
}
