package com.chemical.compat.jei;

import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockScaling;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * V9-a.1 Minecraft-free page model for the JEI multiblock pattern category.
 *
 * <p>The page shows the pattern id, process kind, size, maturity, capacity /
 * stage count (when scaling declares them), declared ports, one compact text
 * grid per y layer and a symbol legend with the accepted block ids. The JEI
 * category only lays this model out and translates it; JUnit can assert the
 * exact layer grid and legend without a client.</p>
 */
public final class MultiblockJeiModel
{
    /** Symbols used for block cells; '.', 'I' and 'C' are reserved. */
    private static final String SYMBOL_POOL = "SGBMPTKDWANLUVXYZRQFEHJ";

    private MultiblockJeiModel()
    {
    }

    /** One y layer: rows ordered from the minimum z to the maximum z. */
    public record Layer(int y, List<String> rows)
    {
        public Layer
        {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }
    }

    /** One legend symbol and the block ids that cell accepts. */
    public record Legend(char symbol, List<String> blocks, boolean optional)
    {
        public Legend
        {
            blocks = blocks == null ? List.of() : List.copyOf(blocks);
        }
    }

    /** Complete page model. */
    public record Model(String id, String baseKind, String maturity, int spanX, int spanY, int spanZ,
                        int cellCount, int interiorCount, int capacityMl, boolean hasStageCount,
                        int stageCount, List<String> summaryLines, List<Layer> layers,
                        List<Legend> legend, List<String> materials)
    {
        public Model
        {
            summaryLines = summaryLines == null ? List.of() : List.copyOf(summaryLines);
            layers = layers == null ? List.of() : List.copyOf(layers);
            legend = legend == null ? List.of() : List.copyOf(legend);
            materials = materials == null ? List.of() : List.copyOf(materials);
        }
    }

    public static Model build(MultiblockPattern pattern)
    {
        int capacityMl = pattern.scaling().capacityFor(
                MultiblockScaling.defaultCapacityBase(pattern.baseKind()), pattern.interiorCount());
        boolean hasStages = pattern.scaling().hasStageCount();
        int stageCount = hasStages
                ? pattern.scaling().stageCountFor(MultiblockScaling.DEFAULT_STAGE_COUNT, pattern.shellLayerCount())
                : -1;

        Map<String, Character> symbols = new LinkedHashMap<>();
        Map<String, Boolean> optionalByKey = new LinkedHashMap<>();
        List<String> materials = new ArrayList<>();
        for (int y = pattern.min().y(); y <= pattern.max().y(); y++)
        {
            for (int z = pattern.min().z(); z <= pattern.max().z(); z++)
            {
                for (int x = pattern.min().x(); x <= pattern.max().x(); x++)
                {
                    MultiblockPattern.Cell cell = pattern.cellAt(new LocalPos(x, y, z));
                    if (cell == null) continue;
                    if (cell.kind() != MultiblockPattern.CellKind.BLOCKS
                            && cell.kind() != MultiblockPattern.CellKind.OPTIONAL_BLOCKS)
                        continue;
                    String key = key(cell.blocks());
                    if (!symbols.containsKey(key))
                    {
                        symbols.put(key, SYMBOL_POOL.charAt(symbols.size() % SYMBOL_POOL.length()));
                        optionalByKey.put(key, cell.kind() == MultiblockPattern.CellKind.OPTIONAL_BLOCKS);
                    }
                    if (cell.kind() == MultiblockPattern.CellKind.OPTIONAL_BLOCKS)
                        optionalByKey.put(key, true);
                    for (String block : cell.blocks())
                        if (!materials.contains(block)) materials.add(block);
                }
            }
        }

        List<Layer> layers = new ArrayList<>();
        for (int y = pattern.min().y(); y <= pattern.max().y(); y++)
        {
            List<String> rows = new ArrayList<>();
            for (int z = pattern.min().z(); z <= pattern.max().z(); z++)
            {
                StringBuilder row = new StringBuilder();
                for (int x = pattern.min().x(); x <= pattern.max().x(); x++)
                    row.append(symbol(pattern.cellAt(new LocalPos(x, y, z)), symbols));
                rows.add(row.toString());
            }
            layers.add(new Layer(y, rows));
        }

        List<Legend> legend = new ArrayList<>();
        for (Map.Entry<String, Character> entry : symbols.entrySet())
        {
            List<String> blocks = new ArrayList<>(List.of(entry.getKey().split("\\|")));
            legend.add(new Legend(entry.getValue(), blocks, optionalByKey.getOrDefault(entry.getKey(), false)));
        }

        List<String> summary = new ArrayList<>();
        summary.add("pattern: " + pattern.id());
        summary.add("process: " + pattern.baseKind());
        summary.add("maturity: " + pattern.maturity().name());
        summary.add("size: " + pattern.spanX() + " x " + pattern.spanY() + " x " + pattern.spanZ()
                + "  cells: " + pattern.cellCount() + "  interior: " + pattern.interiorCount());
        summary.add("capacity: " + capacityMl + " mL" + (hasStages ? "  stages: " + stageCount : ""));
        StringBuilder ports = new StringBuilder();
        for (MultiblockPattern.Port port : pattern.ports())
        {
            if (ports.length() > 0) ports.append(", ");
            ports.append(port.name()).append('=')
                    .append(port.face().name().toLowerCase(Locale.ROOT)).append('/')
                    .append(port.direction().name()).append(' ')
                    .append(port.type().name());
        }
        summary.add("ports: " + (ports.length() == 0 ? "none" : ports));

        return new Model(pattern.id(), pattern.baseKind(), pattern.maturity().name(),
                pattern.spanX(), pattern.spanY(), pattern.spanZ(), pattern.cellCount(),
                pattern.interiorCount(), capacityMl, hasStages, stageCount,
                summary, layers, legend, materials);
    }

    private static char symbol(MultiblockPattern.Cell cell, Map<String, Character> symbols)
    {
        if (cell == null) return '?';
        return switch (cell.kind())
        {
            case AIR -> '.';
            case INTERIOR -> 'I';
            case CONTROLLER -> 'C';
            case BLOCKS, OPTIONAL_BLOCKS -> symbols.getOrDefault(key(cell.blocks()), '?');
        };
    }

    private static String key(List<String> blocks)
    {
        TreeSet<String> sorted = new TreeSet<>(blocks == null ? List.of() : blocks);
        return String.join("|", sorted);
    }
}
