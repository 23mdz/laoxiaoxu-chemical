package com.chemical.item;

import com.chemical.api.Substance;
import com.chemical.chemistry.FormulaParser;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Nominal chemical composition of the P3.7 raw materials.
 *
 * <p>Minecraft items carry no chemistry by themselves, so every survival
 * resource item declares what one item represents in grams. The declaration is
 * the single source of truth used by:</p>
 * <ul>
 *   <li>the item tooltip ("contains 100 g CaCO3"),</li>
 *   <li>{@code debug/WorldgenResourceSelfTest}, which checks that mining and
 *       the preprocessing recipes conserve every element,</li>
 *   <li>the P3.7 documentation (raw material table).</li>
 * </ul>
 *
 * <p>Only real, already registered substances are referenced for the mineral
 * materials ({@code sodium_chloride}, {@code calcium_carbonate},
 * {@code sulfur}). Biomass is modelled as cellulose {@code (C6H10O5)n}, which
 * is the same formula the hydrolysis recipe uses to balance biomass against
 * glucose and water.</p>
 */
public final class RawMaterials
{
    /** Formula used for peat / straw / biomass (one cellulose repeat unit). */
    public static final String BIOMASS_FORMULA = "C6H10O5";
    /** Molar mass of {@link #BIOMASS_FORMULA} in g/mol. */
    public static final double BIOMASS_MOLAR_MASS = FormulaParser.parse(BIOMASS_FORMULA).molarMass();

    /** Nominal mass of one item, in grams, plus the substance/formula behind it. */
    public record Content(@Nullable String substanceId, @Nullable String formula, double gramsPerItem)
    {
        public static Content of(String substanceId, double gramsPerItem)
        {
            return new Content(substanceId, null, gramsPerItem);
        }

        public static Content formula(String formula, double gramsPerItem)
        {
            return new Content(null, formula, gramsPerItem);
        }

        /** The chemical formula, resolved from the substance registry when needed. */
        public String resolvedFormula()
        {
            if (formula != null) return formula;
            if (substanceId == null) return "";
            // P3b-1: a missing definition (disabled/official content or an old
            // save id) must not crash tooltips or element accounting. The empty
            // formula is omitted from tooltips and contributes no elements.
            return SubstanceManager.get(substanceId).map(Substance::formula).orElse("");
        }

        public double molarMass()
        {
            String resolved = resolvedFormula();
            if (resolved == null || resolved.isBlank()) return 0.0;
            try
            {
                return FormulaParser.parse(resolved).molarMass();
            }
            catch (RuntimeException e)
            {
                return 0.0;
            }
        }

        /** Moles of this component in one item. */
        public double molesPerItem()
        {
            double molar = molarMass();
            return molar > 0.0 ? gramsPerItem / molar : 0.0;
        }
    }

    /** id -> composition of one item of that id. */
    private static final Map<String, List<Content>> CONTENT = new LinkedHashMap<>();
    /** id -> short English processing hint (the lang file holds the real text). */
    private static final Map<String, String> HINT_KEYS = new LinkedHashMap<>();

    static
    {
        // ---------------------------------------------------------- minerals
        put("salt_ore", Content.of("sodium_chloride", 20.0),
                "Mine the ore, wash the rock salt, then boil the brine down.");
        put("rock_salt", Content.of("sodium_chloride", 10.0),
                "Wash with water to make brine; evaporate to refined salt.");
        put("salt", Content.of("sodium_chloride", 10.0),
                "Refined sodium chloride: ready for the brine / chlorine / HCl chain.");
        put("limestone", Content.of("calcium_carbonate", 100.0),
                "Crush into a reagent bottle, then calcine to quicklime + CO2.");
        put("sulfur_ore", Content.of("sulfur", 64.0),
                "Mine and grind the sulfur, then burn it to SO2 for the contact process.");
        put("sulfur", Content.of("sulfur", 32.0),
                "One mole of sulfur: burn to SO2, oxidise to SO3, hydrate to H2SO4.");
        put("peat_block", Content.formula(BIOMASS_FORMULA, 20.0),
                "Dig the peat lens: raw biomass near the surface.");
        put("peat", Content.formula(BIOMASS_FORMULA, 10.0),
                "Raw biomass. Hydrolyse to a glucose solution, then ferment to ethanol.");
        put("straw", Content.formula(BIOMASS_FORMULA, 10.0),
                "Renewable biomass from wheat.");
        put("biomass", Content.formula(BIOMASS_FORMULA, 10.0),
                "Standardised biomass feedstock for sugar / ethanol production.");
    }

    private RawMaterials()
    {
    }

    private static void put(String id, Content content, String hint)
    {
        CONTENT.put(id, List.of(content));
        HINT_KEYS.put(id, "chemical.raw_material.hint." + id);
    }

    /** Composition of one item, empty when the item is not a raw material. */
    public static List<Content> of(@Nullable Item item)
    {
        if (item == null) return List.of();
        var key = BuiltInRegistries.ITEM.getKey(item);
        if (key == null) return List.of();
        List<Content> contents = CONTENT.get(key.getPath());
        return contents == null ? List.of() : contents;
    }

    public static List<Content> of(ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return List.of();
        return of(stack.getItem());
    }

    /** True when the block item declares a chemical content (used by the mining conservation check). */
    public static boolean hasContent(Block block)
    {
        return !of(block.asItem()).isEmpty();
    }

    /** Appends the composition and the processing hint to an item tooltip. */
    public static void appendTooltip(ItemStack stack, List<Component> tooltip)
    {
        List<Content> contents = of(stack);
        if (contents.isEmpty()) return;
        for (Content content : contents)
            tooltip.addAll(tooltipLines(content));
        var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String hintKey = key == null ? null : HINT_KEYS.get(key.getPath());
        if (hintKey != null)
            tooltip.add(Component.translatable(hintKey).withStyle(ChatFormatting.DARK_GRAY));
    }

    /**
     * Tooltip lines of one declared component. P3b-1: a component whose
     * substance definition is missing (or whose formula is blank) is omitted;
     * the text for a resolved component is exactly the historical line.
     */
    static List<Component> tooltipLines(Content content)
    {
        if (content == null) return List.of();
        String formula = content.resolvedFormula();
        if (formula == null || formula.isBlank()) return List.of();
        return List.of(Component.translatable("chemical.raw_material.content",
                        formula, formatGrams(content.gramsPerItem()))
                .withStyle(ChatFormatting.GRAY));
    }

    /** Elements (symbol -> moles) contributed by {@code count} items. */
    public static Map<String, Double> elementMoles(ItemStack stack, int count)
    {
        Map<String, Double> total = new TreeMap<>();
        for (Content content : of(stack))
            addElements(total, content.resolvedFormula(), content.gramsPerItem() * count);
        return total;
    }

    /** Elements (symbol -> moles) of one already loaded container. */
    public static Map<String, Double> elementMoles(IChemicalContainer container)
    {
        Map<String, Double> total = new TreeMap<>();
        if (container == null) return total;
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            String substanceId = entry.getKey();
            Double grams = entry.getValue();
            if (grams == null || !(grams > 0.0)) continue;
            String formula = SubstanceManager.get(substanceId).map(Substance::formula).orElse(null);
            if (formula == null || formula.isBlank()) continue;
            addElements(total, formula, grams);
        }
        return total;
    }

    /** Elements of an arbitrary formula / mass, added into {@code total}. */
    public static void addElements(Map<String, Double> total, String formula, double grams)
    {
        if (formula == null || !(grams > 0.0)) return;
        FormulaParser.Composition composition;
        try
        {
            composition = FormulaParser.parse(formula);
        }
        catch (RuntimeException e)
        {
            return;
        }
        double molarMass = composition.molarMass();
        if (!(molarMass > 0.0)) return;
        double moles = grams / molarMass;
        for (Map.Entry<String, Integer> element : composition.elements().entrySet())
            total.merge(element.getKey(), element.getValue() * moles, Double::sum);
    }

    /** Relative element-by-element comparison with a tolerance (0.01 = 1 %). */
    public static boolean elementsMatch(Map<String, Double> left, Map<String, Double> right,
                                        double relativeTolerance)
    {
        if (left.isEmpty() || right.isEmpty()) return false;
        for (String element : unionKeys(left, right))
        {
            double a = left.getOrDefault(element, 0.0);
            double b = right.getOrDefault(element, 0.0);
            double scale = Math.max(Math.abs(a), Math.abs(b));
            if (scale <= 1.0e-12 && Math.abs(a - b) <= 1.0e-12) continue;
            if (Math.abs(a - b) / scale > relativeTolerance) return false;
        }
        return true;
    }

    /** Human-readable element vector, for failure messages. */
    public static String describeElements(Map<String, Double> elements)
    {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, Double> entry : elements.entrySet())
        {
            if (builder.length() > 0) builder.append(", ");
            builder.append(entry.getKey()).append('=')
                    .append(String.format(Locale.ROOT, "%.4g", entry.getValue()));
        }
        return builder.toString();
    }

    private static Collection<String> unionKeys(Map<String, Double> left, Map<String, Double> right)
    {
        List<String> keys = new ArrayList<>(left.keySet());
        for (String key : right.keySet()) if (!keys.contains(key)) keys.add(key);
        keys.sort(String::compareTo);
        return keys;
    }

    private static String formatGrams(double grams)
    {
        if (Math.abs(grams - Math.rint(grams)) < 1.0e-6)
            return Long.toString((long) Math.rint(grams));
        return String.format(Locale.ROOT, "%.3f", grams);
    }
}
