package com.chemical.item;

import com.chemical.api.Substance;
import com.chemical.chemistry.SubstanceManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The P3.7 polymer product chain: what each crafted polymer item is made of,
 * which polymer it comes from and how it is recycled.
 *
 * <p>The declared composition is the single source of truth for three things:
 * the item tooltip, the {@code debug/PolymerProductSelfTest} element-conservation
 * checks and the product table. The numbers
 * are deliberately round ({@code 100 g}, {@code 200 g}) so no experimental
 * precision is implied.</p>
 *
 * <p>Categories shipped by the mod:</p>
 * <ul>
 *   <li>plastic sheet / plastic pipe ({@link Kind#PLASTIC}, {@link Kind#PIPE})</li>
 *   <li>synthetic fibre ({@link Kind#FIBER})</li>
 *   <li>polystyrene adhesive ({@link Kind#ADHESIVE})</li>
 *   <li>polymer coating ({@link Kind#COATING})</li>
 *   <li>pyrolysis fuel ({@link Kind#FUEL})</li>
 *   <li>filter membrane ({@link Kind#FILTER})</li>
 *   <li>polymer grease ({@link Kind#GREASE})</li>
 *   <li>plastic waste / polystyrene waste ({@link Kind#WASTE})</li>
 *   <li>insulation block ({@link Kind#INSULATION})</li>
 * </ul>
 */
public final class PolymerProducts
{
    /** Product class; drives the tooltip label and the documentation table. */
    public enum Kind
    {
        PLASTIC,
        PIPE,
        FIBER,
        ADHESIVE,
        COATING,
        FILTER,
        GREASE,
        FUEL,
        WASTE,
        INSULATION;

        public String id()
        {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** One product definition: item id, category, nominal composition, feedstock. */
    public record Product(String id,
                          Kind kind,
                          List<RawMaterials.Content> components,
                          List<String> polymers,
                          int burnTicks,
                          String hintKey)
    {
        public Product
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("product id is blank");
            if (kind == null) throw new IllegalArgumentException("product kind is missing");
            if (components == null || components.isEmpty())
                throw new IllegalArgumentException("product " + id + " has no declared composition");
            for (RawMaterials.Content component : components)
                if (component.gramsPerItem() <= 0.0)
                    throw new IllegalArgumentException("product " + id
                            + " has a non-positive component mass");
            components = List.copyOf(components);
            polymers = polymers == null ? List.of() : List.copyOf(polymers);
            if (burnTicks < 0) throw new IllegalArgumentException("negative burn time");
            hintKey = hintKey == null ? "chemical.polymer.hint." + id : hintKey;
        }

        /** Total nominal mass of one item in grams. */
        public double gramsPerItem()
        {
            double total = 0.0;
            for (RawMaterials.Content component : components)
                total += component.gramsPerItem();
            return total;
        }

        /** Element vector (symbol -> moles) of {@code count} items. */
        public Map<String, Double> elementMoles(int count)
        {
            Map<String, Double> elements = new java.util.TreeMap<>();
            for (RawMaterials.Content component : components)
                RawMaterials.addElements(elements, component.resolvedFormula(),
                        component.gramsPerItem() * count);
            return elements;
        }
    }

    private static final List<Product> PRODUCTS;
    private static final Map<String, Product> BY_ID = new LinkedHashMap<>();
    /** Building block: also a product (building category) but registered as a block item. */
    public static final Product INSULATION_BLOCK = new Product(
            "polymer_insulation_block",
            Kind.INSULATION,
            List.of(RawMaterials.Content.of("polyethylene", 200.0),
                    RawMaterials.Content.of("polystyrene", 100.0),
                    RawMaterials.Content.of("acetone", 100.0)),
            List.of("polyethylene", "polystyrene"),
            0,
            "chemical.polymer.hint.polymer_insulation_block");

    static
    {
        List<Product> products = new ArrayList<>();
        products.add(new Product("polymer_sheet", Kind.PLASTIC,
                List.of(RawMaterials.Content.of("polyethylene", 100.0)),
                List.of("polyethylene"), 0, null));
        products.add(new Product("polymer_pipe", Kind.PIPE,
                List.of(RawMaterials.Content.of("polyethylene", 200.0)),
                List.of("polyethylene"), 0, null));
        products.add(new Product("synthetic_fiber", Kind.FIBER,
                List.of(RawMaterials.Content.of("polyethylene", 100.0)),
                List.of("polyethylene"), 0, null));
        products.add(new Product("polymer_adhesive", Kind.ADHESIVE,
                List.of(RawMaterials.Content.of("polystyrene", 100.0),
                        RawMaterials.Content.of("acetone", 100.0)),
                List.of("polystyrene"), 0, null));
        products.add(new Product("polymer_coating", Kind.COATING,
                List.of(RawMaterials.Content.of("polystyrene", 100.0)),
                List.of("polystyrene"), 0, null));
        products.add(new Product("filter_membrane", Kind.FILTER,
                List.of(RawMaterials.Content.of("polyethylene", 100.0)),
                List.of("polyethylene"), 0, null));
        products.add(new Product("polymer_grease", Kind.GREASE,
                List.of(RawMaterials.Content.of("polyethylene", 50.0),
                        RawMaterials.Content.of("glyceryl_tristearate", 50.0)),
                List.of("polyethylene"), 0, null));
        products.add(new Product("plastic_fuel", Kind.FUEL,
                List.of(RawMaterials.Content.formula("C8H16", 100.0)),
                List.of("polyethylene"), 1600, null));
        products.add(new Product("plastic_waste", Kind.WASTE,
                List.of(RawMaterials.Content.of("polyethylene", 100.0)),
                List.of("polyethylene"), 0, null));
        products.add(new Product("polystyrene_waste", Kind.WASTE,
                List.of(RawMaterials.Content.of("polystyrene", 100.0)),
                List.of("polystyrene"), 0, null));
        PRODUCTS = List.copyOf(products);
        for (Product product : PRODUCTS) BY_ID.put(product.id(), product);
        BY_ID.put(INSULATION_BLOCK.id(), INSULATION_BLOCK);
    }

    private PolymerProducts()
    {
    }

    /** All plain item products in creative order (the block is separate). */
    public static List<Product> products()
    {
        return PRODUCTS;
    }

    /** Insulation block product definition. */
    public static Product insulationBlock()
    {
        return INSULATION_BLOCK;
    }

    public static @Nullable Product byId(String id)
    {
        return BY_ID.get(id);
    }

    /** Product definition of an item, or null when the item is not a polymer product. */
    public static @Nullable Product of(@Nullable Item item)
    {
        if (item == null) return null;
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        if (key == null || !"chemical".equals(key.getNamespace())) return null;
        return BY_ID.get(key.getPath());
    }

    public static @Nullable Product of(@Nullable ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return null;
        return of(stack.getItem());
    }

    public static boolean isProduct(@Nullable Item item)
    {
        return of(item) != null;
    }

    /** Elements contributed by {@code count} items of a product stack. */
    public static Map<String, Double> elementMoles(ItemStack stack, int count)
    {
        Product product = of(stack);
        return product == null ? Map.of() : product.elementMoles(count);
    }

    /** Human-readable element vector for failure messages. */
    public static String describeElements(Map<String, Double> elements)
    {
        return RawMaterials.describeElements(elements);
    }

    /** Appends the product category, feedstock, composition and hint to a tooltip. */
    public static void appendTooltip(ItemStack stack, List<Component> tooltip)
    {
        Product product = of(stack);
        if (product == null) return;
        tooltip.add(Component.translatable("chemical.polymer.product." + product.kind().id())
                .withStyle(ChatFormatting.GRAY));
        if (!product.polymers().isEmpty())
        {
            Component feedstock = Component.translatable("chemical.substance."
                    + product.polymers().get(0));
            for (int index = 1; index < product.polymers().size(); index++)
                feedstock = Component.translatable("chemical.polymer.feedstock_join", feedstock,
                        Component.translatable("chemical.substance."
                                + product.polymers().get(index)));
            tooltip.add(Component.translatable("chemical.polymer.feedstock", feedstock)
                    .withStyle(ChatFormatting.GRAY));
        }
        tooltip.addAll(compositionLines(product));
        if (product.burnTicks() > 0)
            tooltip.add(Component.translatable("chemical.polymer.fuel_value",
                            String.format(Locale.ROOT, "%.1f", product.burnTicks() / 20.0))
                    .withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.translatable(product.hintKey()).withStyle(ChatFormatting.DARK_GRAY));
    }

    /**
     * Tooltip lines of the declared composition. P3b-1: a component whose
     * substance definition is missing (or whose formula is blank) is omitted
     * instead of throwing; resolved components keep the historical line.
     */
    static List<Component> compositionLines(Product product)
    {
        if (product == null) return List.of();
        List<Component> lines = new ArrayList<>();
        for (RawMaterials.Content component : product.components())
        {
            String formula = component.resolvedFormula();
            if (formula == null || formula.isBlank()) continue;
            lines.add(Component.translatable("chemical.raw_material.content",
                            formula, formatGrams(component.gramsPerItem()))
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        return lines;
    }

    /** Feedstock substance name for logs / docs (English name, id fallback). */
    public static String feedstockName(Product product)
    {
        if (product.polymers().isEmpty()) return "mixed plastic waste";
        Substance substance = SubstanceManager.getOrFallback(product.polymers().get(0));
        return substance.nameEn();
    }

    private static String formatGrams(double grams)
    {
        if (Math.abs(grams - Math.rint(grams)) < 1.0e-6)
            return Long.toString((long) Math.rint(grams));
        return String.format(Locale.ROOT, "%.3f", grams);
    }
}
