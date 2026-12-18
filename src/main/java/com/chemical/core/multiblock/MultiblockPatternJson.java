package com.chemical.core.multiblock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Minecraft-free parser/validator for
 * {@code data/<namespace>/multiblocks/<path>.json} (schema 1). Parsing is pure
 * and total: malformed fields are reported as diagnostics and the pattern is
 * only returned when there are zero errors.
 *
 * <p>File-path rule: the pattern id must equal {@code <namespace>:<path>}, so
 * {@code data/chemical/multiblocks/large_reactor.json} is
 * {@code chemical:large_reactor}. A data pack overrides the built-in pattern by
 * shipping the same path.</p>
 */
public final class MultiblockPatternJson
{
    public static final int SCHEMA_VERSION = 1;
    public static final String CONTROLLER_ID = "chemical:multiblock_controller";
    public static final Set<String> ALLOWED_BASE_KINDS = Set.of("cstr_reactor", "distillation_column");
    public static final int MAX_AXIS_SPAN = 7;
    public static final int MAX_CELLS = 343;
    public static final int MAX_PORTS = 6;
    public static final int MAX_PATTERN_ID_CHARS = 128;
    public static final int MAX_LEGEND_SYMBOLS = 64;
    private static final Pattern PORT_NAME = Pattern.compile("[a-z0-9_]{1,32}");
    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private MultiblockPatternJson()
    {
    }

    /** Result of one parse; {@code pattern} is null when at least one error was reported. */
    public record ParseResult(@Nullable MultiblockPattern pattern, List<MultiblockDiagnostic> diagnostics)
    {
        public ParseResult
        {
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }

        public boolean ok()
        {
            return pattern != null;
        }

        public boolean hasErrors()
        {
            return diagnostics.stream().anyMatch(MultiblockDiagnostic::isError);
        }
    }

    /** True when the text is a syntactically valid namespaced id (length and characters). */
    public static boolean isValidId(@Nullable String id)
    {
        return id != null && id.length() <= MAX_PATTERN_ID_CHARS && ID_PATTERN.matcher(id).matches();
    }

    /**
     * Parses one pattern document.
     *
     * @param json       UTF-8 JSON text
     * @param expectedId id derived from the resource path
     */
    public static ParseResult parse(String json, String expectedId)
    {
        if (expectedId == null) throw new IllegalArgumentException("expectedId");
        if (json == null || json.isBlank())
            return fail(error("PATTERN_MALFORMED", "empty multiblock pattern document"));
        JsonObject root;
        try
        {
            JsonElement element = JsonParser.parseString(json);
            if (element == null || !element.isJsonObject())
                return fail(error("PATTERN_MALFORMED", "top-level JSON value must be an object"));
            root = element.getAsJsonObject();
        }
        catch (RuntimeException exception)
        {
            return fail(error("PATTERN_MALFORMED", "invalid JSON: " + exception.getMessage()));
        }

        Integer schema = intValue(root.get("schema"));
        if (schema == null || schema != SCHEMA_VERSION)
            return fail(error("PATTERN_SCHEMA_UNSUPPORTED",
                    "schema " + (schema == null ? "(missing)" : schema) + " is not supported; expected "
                            + SCHEMA_VERSION));

        List<MultiblockDiagnostic> errors = new ArrayList<>();

        String idText = stringValue(root.get("id"));
        if (idText == null || !expectedId.equals(idText))
            errors.add(error("PATTERN_ID_MISMATCH",
                    "id must be " + expectedId + " (the resource path), found " + idText));

        String controllerText = stringValue(root.get("controller"));
        if (!CONTROLLER_ID.equals(controllerText))
            errors.add(error("PATTERN_BAD_CONTROLLER",
                    "controller must be " + CONTROLLER_ID + ", found " + controllerText));

        String baseKind = stringValue(root.get("base_kind"));
        if (baseKind == null || !ALLOWED_BASE_KINDS.contains(baseKind))
            errors.add(error("PATTERN_UNSUPPORTED_BASE",
                    "base_kind must be one of " + new java.util.TreeSet<>(ALLOWED_BASE_KINDS)
                            + ", found " + baseKind));

        MultiblockPattern.Maturity maturity = null;
        String maturityText = stringValue(root.get("maturity"));
        if (maturityText != null)
        {
            try
            {
                maturity = MultiblockPattern.Maturity.valueOf(maturityText.trim().toUpperCase(Locale.ROOT));
            }
            catch (IllegalArgumentException ignored)
            {
                maturity = null;
            }
        }
        if (maturity == null)
            errors.add(error("PATTERN_BAD_MATURITY", "maturity must be EXPERIMENTAL or STABLE, found " + maturityText));

        LocalPos min = null;
        LocalPos max = null;
        JsonElement boundsElement = root.get("bounds");
        if (boundsElement == null || !boundsElement.isJsonObject())
        {
            errors.add(error("PATTERN_BAD_BOUNDS", "bounds must be an object with min and max integer arrays"));
        }
        else
        {
            JsonObject bounds = boundsElement.getAsJsonObject();
            int[] minValues = intArray(bounds.get("min"));
            int[] maxValues = intArray(bounds.get("max"));
            if (minValues == null || maxValues == null)
            {
                errors.add(error("PATTERN_BAD_BOUNDS", "bounds.min/bounds.max must each be three integers"));
            }
            else
            {
                min = new LocalPos(minValues[0], minValues[1], minValues[2]);
                max = new LocalPos(maxValues[0], maxValues[1], maxValues[2]);
                String reason = boundsProblem(min, max);
                if (reason != null)
                {
                    errors.add(error("PATTERN_BAD_BOUNDS", reason));
                    min = null;
                    max = null;
                }
            }
        }

        Map<String, MultiblockPattern.Cell> legend = parseLegend(root.get("legend"), errors);
        Map<LocalPos, MultiblockPattern.Cell> cells = Map.of();
        if (min != null && max != null)
        {
            cells = parseLayers(root.get("layers"), min, max, legend, errors);
            validateControllerCell(cells, errors);
        }

        List<MultiblockPattern.Port> ports = parsePorts(root.get("ports"), errors);
        MultiblockScaling scaling = parseScaling(root.get("scaling"), baseKind, errors);

        if (!errors.isEmpty()) return new ParseResult(null, errors);
        try
        {
            MultiblockPattern pattern = new MultiblockPattern(expectedId, CONTROLLER_ID, baseKind,
                    maturity, min, max, cells, ports, scaling);
            return new ParseResult(pattern, List.of());
        }
        catch (RuntimeException exception)
        {
            return fail(error("PATTERN_MALFORMED", "could not build pattern: " + exception.getMessage()));
        }
    }

    // --------------------------------------------------------------- bounds --

    private static String boundsProblem(LocalPos min, LocalPos max)
    {
        int spanX = max.x() - min.x() + 1;
        int spanY = max.y() - min.y() + 1;
        int spanZ = max.z() - min.z() + 1;
        if (spanX < 1 || spanY < 1 || spanZ < 1)
            return "bounds.min must not exceed bounds.max on any axis";
        if (spanX > MAX_AXIS_SPAN || spanY > MAX_AXIS_SPAN || spanZ > MAX_AXIS_SPAN)
            return "each axis span must be <= " + MAX_AXIS_SPAN + " (got " + spanX + "x" + spanY + "x" + spanZ + ")";
        long cells = (long) spanX * spanY * spanZ;
        if (cells > MAX_CELLS)
            return "structure has " + cells + " cells; the limit is " + MAX_CELLS;
        if (min.x() > 0 || max.x() < 0 || min.y() > 0 || max.y() < 0 || min.z() > 0 || max.z() < 0)
            return "bounds must contain the controller at (0,0,0)";
        return null;
    }

    // --------------------------------------------------------------- legend --

    private static Map<String, MultiblockPattern.Cell> parseLegend(JsonElement legendElement,
                                                                   List<MultiblockDiagnostic> errors)
    {
        Map<String, MultiblockPattern.Cell> legend = new HashMap<>();
        if (legendElement == null || !legendElement.isJsonObject() || legendElement.getAsJsonObject().size() == 0)
        {
            errors.add(error("PATTERN_BAD_LEGEND", "legend must be a non-empty object of single characters"));
            return legend;
        }
        JsonObject entries = legendElement.getAsJsonObject();
        if (entries.size() > MAX_LEGEND_SYMBOLS)
            errors.add(error("PATTERN_BAD_LEGEND", "legend has " + entries.size() + " symbols; the limit is "
                    + MAX_LEGEND_SYMBOLS));
        for (Map.Entry<String, JsonElement> entry : entries.entrySet())
        {
            String symbol = entry.getKey();
            if (symbol == null || symbol.codePointCount(0, symbol.length()) != 1)
            {
                errors.add(error("PATTERN_BAD_LEGEND", "legend key '" + symbol + "' must be exactly one character"));
                continue;
            }
            if (!entry.getValue().isJsonObject())
            {
                errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol + "' must be an object"));
                continue;
            }
            JsonObject rule = entry.getValue().getAsJsonObject();
            boolean valid = true;
            Boolean air = boolValue(rule, "air");
            Boolean optional = boolValue(rule, "optional");
            Boolean interior = boolValue(rule, "interior");
            Boolean controller = boolValue(rule, "controller");
            for (String flag : List.of("air", "optional", "interior", "controller"))
            {
                JsonElement raw = rule.get(flag);
                if (raw != null && (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isBoolean()))
                {
                    errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol + "' field '" + flag
                            + "' must be a boolean"));
                    valid = false;
                }
            }
            List<String> blocks = new ArrayList<>();
            JsonElement blocksElement = rule.get("blocks");
            if (blocksElement != null)
            {
                if (!blocksElement.isJsonArray())
                {
                    errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol + "' blocks must be an array"));
                    valid = false;
                }
                else
                {
                    for (JsonElement blockElement : blocksElement.getAsJsonArray())
                    {
                        String blockId = stringValue(blockElement);
                        if (blockId == null || !isValidId(blockId))
                        {
                            errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol
                                    + "' has an invalid block id: " + blockId));
                            valid = false;
                        }
                        else if ("minecraft:air".equals(blockId))
                        {
                            errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol
                                    + "' must not list minecraft:air in blocks; use air/optional instead"));
                            valid = false;
                        }
                        else
                        {
                            blocks.add(blockId);
                        }
                    }
                }
            }
            boolean isAir = Boolean.TRUE.equals(air);
            boolean isOptional = Boolean.TRUE.equals(optional);
            boolean isInterior = Boolean.TRUE.equals(interior);
            boolean isController = Boolean.TRUE.equals(controller);
            MultiblockPattern.CellKind kind = null;
            if (isController)
            {
                if (isAir || isOptional || isInterior || !blocks.isEmpty())
                {
                    errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol
                            + "' combines controller with another rule"));
                    valid = false;
                }
                else
                {
                    kind = MultiblockPattern.CellKind.CONTROLLER;
                }
            }
            else if (isInterior)
            {
                if (!isAir || isOptional || !blocks.isEmpty())
                {
                    errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol
                            + "' interior must be air:true, optional:false and have no blocks"));
                    valid = false;
                }
                else
                {
                    kind = MultiblockPattern.CellKind.INTERIOR;
                }
            }
            else if (isAir)
            {
                if (isOptional || !blocks.isEmpty())
                {
                    errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol
                            + "' air:true cannot be combined with optional or blocks"));
                    valid = false;
                }
                else
                {
                    kind = MultiblockPattern.CellKind.AIR;
                }
            }
            else if (isOptional)
            {
                if (blocks.isEmpty())
                {
                    errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol
                            + "' optional:true needs at least one allowed block"));
                    valid = false;
                }
                else
                {
                    kind = MultiblockPattern.CellKind.OPTIONAL_BLOCKS;
                }
            }
            else if (!blocks.isEmpty())
            {
                kind = MultiblockPattern.CellKind.BLOCKS;
            }
            else
            {
                errors.add(error("PATTERN_BAD_LEGEND", "legend '" + symbol
                        + "' declares no rule (use blocks, air, interior, optional or controller)"));
                valid = false;
            }
            if (valid && kind != null)
                legend.put(symbol, new MultiblockPattern.Cell(kind, blocks));
        }
        return legend;
    }

    // --------------------------------------------------------------- layers --

    private static Map<LocalPos, MultiblockPattern.Cell> parseLayers(
            JsonElement layersElement, LocalPos min, LocalPos max,
            Map<String, MultiblockPattern.Cell> legend, List<MultiblockDiagnostic> errors)
    {
        Map<LocalPos, MultiblockPattern.Cell> cells = new HashMap<>();
        int spanX = max.x() - min.x() + 1;
        int spanZ = max.z() - min.z() + 1;
        if (layersElement == null || !layersElement.isJsonArray())
        {
            errors.add(error("PATTERN_BAD_LAYERS", "layers must be an array of {y, rows}"));
            return cells;
        }
        Map<Integer, List<String>> rowsByY = new HashMap<>();
        for (JsonElement layerElement : layersElement.getAsJsonArray())
        {
            if (!layerElement.isJsonObject())
            {
                errors.add(error("PATTERN_BAD_LAYERS", "every layer must be an object"));
                continue;
            }
            JsonObject layer = layerElement.getAsJsonObject();
            Integer y = intValue(layer.get("y"));
            if (y == null)
            {
                errors.add(error("PATTERN_BAD_LAYERS", "layer y must be an integer"));
                continue;
            }
            if (y < min.y() || y > max.y())
            {
                errors.add(error("PATTERN_BAD_LAYERS", "layer y=" + y + " is outside bounds y="
                        + min.y() + ".." + max.y()));
                continue;
            }
            if (rowsByY.containsKey(y))
            {
                errors.add(error("PATTERN_BAD_LAYERS", "duplicate layer y=" + y));
                continue;
            }
            JsonElement rowsElement = layer.get("rows");
            if (rowsElement == null || !rowsElement.isJsonArray())
            {
                errors.add(error("PATTERN_BAD_LAYERS", "layer y=" + y + " rows must be an array of strings"));
                continue;
            }
            List<String> rows = new ArrayList<>();
            for (JsonElement rowElement : rowsElement.getAsJsonArray())
            {
                String row = stringValue(rowElement);
                if (row == null)
                {
                    errors.add(error("PATTERN_BAD_LAYERS", "layer y=" + y + " has a non-string row"));
                    row = "";
                }
                rows.add(row);
            }
            if (rows.size() != spanZ)
                errors.add(error("PATTERN_BAD_LAYERS", "layer y=" + y + " has " + rows.size()
                        + " rows; expected " + spanZ + " (z=" + min.z() + ".." + max.z() + ")"));
            rowsByY.put(y, rows);
        }
        for (int y = min.y(); y <= max.y(); y++)
        {
            if (!rowsByY.containsKey(y))
            {
                errors.add(error("PATTERN_BAD_LAYERS", "missing layer y=" + y));
                continue;
            }
            List<String> rows = rowsByY.get(y);
            if (rows.size() != spanZ) continue;
            for (int rowIndex = 0; rowIndex < spanZ; rowIndex++)
            {
                String row = rows.get(rowIndex);
                if (row.length() != spanX)
                {
                    errors.add(error("PATTERN_BAD_LAYERS", "layer y=" + y + " row z=" + (min.z() + rowIndex)
                            + " has length " + row.length() + "; expected " + spanX));
                    continue;
                }
                for (int charIndex = 0; charIndex < spanX; charIndex++)
                {
                    String symbol = String.valueOf(row.charAt(charIndex));
                    MultiblockPattern.Cell cell = legend.get(symbol);
                    if (cell == null)
                    {
                        errors.add(error("PATTERN_BAD_LEGEND", "layer y=" + y + " uses legend character '"
                                + symbol + "' which is not defined"));
                        continue;
                    }
                    cells.put(new LocalPos(min.x() + charIndex, y, min.z() + rowIndex), cell);
                }
            }
        }
        return cells;
    }

    private static void validateControllerCell(Map<LocalPos, MultiblockPattern.Cell> cells,
                                               List<MultiblockDiagnostic> errors)
    {
        int controllers = 0;
        for (MultiblockPattern.Cell cell : cells.values())
            if (cell.kind() == MultiblockPattern.CellKind.CONTROLLER) controllers++;
        MultiblockPattern.Cell origin = cells.get(LocalPos.ZERO);
        boolean originIsController = origin != null && origin.kind() == MultiblockPattern.CellKind.CONTROLLER;
        if (controllers != 1)
            errors.add(error("PATTERN_CONTROLLER_CELL",
                    "the pattern must contain exactly one controller cell, found " + controllers));
        if (!originIsController)
            errors.add(error("PATTERN_CONTROLLER_CELL",
                    "the controller cell must be at (0,0,0)"));
    }

    // ---------------------------------------------------------------- ports --

    private static List<MultiblockPattern.Port> parsePorts(JsonElement portsElement,
                                                            List<MultiblockDiagnostic> errors)
    {
        List<MultiblockPattern.Port> ports = new ArrayList<>();
        if (portsElement == null || !portsElement.isJsonArray())
        {
            errors.add(error("PATTERN_BAD_PORT", "ports must be a non-empty array"));
            return ports;
        }
        JsonArray array = portsElement.getAsJsonArray();
        if (array.size() < 1 || array.size() > MAX_PORTS)
        {
            errors.add(error("PATTERN_BAD_PORT", "ports must declare 1.." + MAX_PORTS
                    + " entries, found " + array.size()));
        }
        Set<String> names = new HashSet<>();
        EnumSet<MultiblockPattern.Face> faces = EnumSet.noneOf(MultiblockPattern.Face.class);
        for (JsonElement element : array)
        {
            if (!element.isJsonObject())
            {
                errors.add(error("PATTERN_BAD_PORT", "every port must be an object"));
                continue;
            }
            JsonObject port = element.getAsJsonObject();
            String name = stringValue(port.get("name"));
            String faceText = stringValue(port.get("face"));
            String typeText = stringValue(port.get("type"));
            String directionText = stringValue(port.get("direction"));
            MultiblockPattern.Face face = MultiblockPattern.Face.parse(faceText);
            com.chemical.core.flowsheet.FlowsheetApi.PortType type = null;
            com.chemical.core.flowsheet.FlowsheetApi.PortDirection direction = null;
            boolean valid = true;
            if (name == null || !PORT_NAME.matcher(name).matches())
            {
                errors.add(error("PATTERN_BAD_PORT", "port name must match [a-z0-9_]{1,32}, found " + name));
                valid = false;
            }
            else if (!names.add(name))
            {
                errors.add(error("PATTERN_BAD_PORT", "duplicate port name '" + name + "'"));
                valid = false;
            }
            if (face == null)
            {
                errors.add(error("PATTERN_BAD_PORT", "port '" + name + "' face must be front/back/left/right/up/down, found "
                        + faceText));
                valid = false;
            }
            else if (!faces.add(face))
            {
                errors.add(error("PATTERN_BAD_PORT", "port '" + name + "' reuses face " + faceText
                        + "; each face carries at most one port"));
                valid = false;
            }
            if (typeText != null && "liquid".equalsIgnoreCase(typeText.trim()))
                type = com.chemical.core.flowsheet.FlowsheetApi.PortType.LIQUID;
            else
            {
                errors.add(error("PATTERN_BAD_PORT", "port '" + name + "' type must be LIQUID, found " + typeText));
                valid = false;
            }
            if (directionText != null && "in".equalsIgnoreCase(directionText.trim()))
                direction = com.chemical.core.flowsheet.FlowsheetApi.PortDirection.IN;
            else if (directionText != null && "out".equalsIgnoreCase(directionText.trim()))
                direction = com.chemical.core.flowsheet.FlowsheetApi.PortDirection.OUT;
            else
            {
                errors.add(error("PATTERN_BAD_PORT", "port '" + name + "' direction must be IN or OUT, found "
                        + directionText));
                valid = false;
            }
            if (valid) ports.add(new MultiblockPattern.Port(name, face, type, direction));
        }
        return ports;
    }

    // -------------------------------------------------------------- scaling --

    private static MultiblockScaling parseScaling(JsonElement scalingElement, @Nullable String baseKind,
                                                   List<MultiblockDiagnostic> errors)
    {
        if (scalingElement == null) return MultiblockScaling.NONE;
        if (!scalingElement.isJsonObject())
        {
            errors.add(error("PATTERN_BAD_SCALING", "scaling must be an object"));
            return MultiblockScaling.NONE;
        }
        JsonObject scaling = scalingElement.getAsJsonObject();
        if (!scaling.has("capacity_ml") && !scaling.has("stage_count"))
        {
            errors.add(error("PATTERN_BAD_SCALING", "scaling must declare capacity_ml and/or stage_count"));
            return MultiblockScaling.NONE;
        }
        onlyKeys(scaling, "scaling", java.util.Set.of("capacity_ml", "stage_count"), errors);
        Integer capacity = null;
        MultiblockScaling.CapacityRamp capacityRamp = null;
        if (scaling.has("capacity_ml"))
        {
            JsonObject spec = specObject(scaling.get("capacity_ml"), "capacity_ml", errors);
            if (spec != null)
            {
                String mode = stringValue(spec.get("mode"));
                if ("fixed".equals(mode))
                    capacity = fixedValue(spec, "capacity_ml", MultiblockScaling.MIN_CAPACITY_ML,
                            MultiblockScaling.MAX_CAPACITY_ML, errors);
                else if ("per_interior".equals(mode))
                    capacityRamp = capacityRamp(spec, baseKind, errors);
                else
                    errors.add(error("PATTERN_BAD_SCALING",
                            "capacity_ml.mode must be \"fixed\" or \"per_interior\", found " + mode));
            }
        }
        Integer stages = null;
        MultiblockScaling.StageRamp stageRamp = null;
        if (scaling.has("stage_count"))
        {
            JsonObject spec = specObject(scaling.get("stage_count"), "stage_count", errors);
            if (spec != null)
            {
                String mode = stringValue(spec.get("mode"));
                if ("fixed".equals(mode))
                    stages = fixedValue(spec, "stage_count", MultiblockScaling.MIN_STAGE_COUNT,
                            MultiblockScaling.MAX_STAGE_COUNT, errors);
                else if ("per_shell_layer".equals(mode))
                    stageRamp = stageRamp(spec, errors);
                else
                    errors.add(error("PATTERN_BAD_SCALING",
                            "stage_count.mode must be \"fixed\" or \"per_shell_layer\", found " + mode));
            }
        }
        if ((stages != null || stageRamp != null) && !"distillation_column".equals(baseKind))
            errors.add(error("PATTERN_BAD_SCALING",
                    "stage_count is only supported for base_kind distillation_column"));
        try
        {
            return new MultiblockScaling(capacity, capacityRamp, stages, stageRamp);
        }
        catch (RuntimeException exception)
        {
            errors.add(error("PATTERN_BAD_SCALING", exception.getMessage()));
            return MultiblockScaling.NONE;
        }
    }

    @Nullable
    private static JsonObject specObject(JsonElement element, String field, List<MultiblockDiagnostic> errors)
    {
        if (element == null || !element.isJsonObject())
        {
            errors.add(error("PATTERN_BAD_SCALING", field + " must be an object with mode and value"));
            return null;
        }
        return element.getAsJsonObject();
    }

    private static boolean onlyKeys(JsonObject object, String field, java.util.Set<String> allowed,
                                    List<MultiblockDiagnostic> errors)
    {
        boolean ok = true;
        for (String key : object.keySet())
        {
            if (!allowed.contains(key))
            {
                errors.add(error("PATTERN_BAD_SCALING", field + " has an unknown property '" + key + "'"));
                ok = false;
            }
        }
        return ok;
    }

    @Nullable
    private static Integer fixedValue(JsonObject spec, String field, int min, int max,
                                      List<MultiblockDiagnostic> errors)
    {
        onlyKeys(spec, field, java.util.Set.of("mode", "value"), errors);
        Integer value = intValue(spec.get("value"));
        if (value == null || value < min || value > max)
        {
            errors.add(error("PATTERN_BAD_SCALING", field + ".value must be an integer in " + min + ".." + max
                    + ", found " + value));
            return null;
        }
        return value;
    }

    @Nullable
    private static MultiblockScaling.CapacityRamp capacityRamp(JsonObject spec, @Nullable String baseKind,
                                                               List<MultiblockDiagnostic> errors)
    {
        onlyKeys(spec, "capacity_ml", java.util.Set.of("mode", "base", "value", "min", "max"), errors);
        Integer base = rampField(spec, "base", false, MultiblockScaling.defaultCapacityBase(baseKind),
                MultiblockScaling.MIN_CAPACITY_ML, MultiblockScaling.MAX_CAPACITY_ML,
                "capacity_ml", errors);
        Integer value = rampField(spec, "value", true, 0,
                0, MultiblockScaling.MAX_CAPACITY_ML, "capacity_ml", errors);
        Integer min = rampField(spec, "min", false, MultiblockScaling.MIN_CAPACITY_ML,
                MultiblockScaling.MIN_CAPACITY_ML, MultiblockScaling.MAX_CAPACITY_ML,
                "capacity_ml", errors);
        Integer max = rampField(spec, "max", false, MultiblockScaling.MAX_CAPACITY_ML,
                MultiblockScaling.MIN_CAPACITY_ML, MultiblockScaling.MAX_CAPACITY_ML,
                "capacity_ml", errors);
        if (base == null || value == null || min == null || max == null) return null;
        try
        {
            return new MultiblockScaling.CapacityRamp(base, value, min, max);
        }
        catch (RuntimeException exception)
        {
            errors.add(error("PATTERN_BAD_SCALING", exception.getMessage()));
            return null;
        }
    }

    @Nullable
    private static MultiblockScaling.StageRamp stageRamp(JsonObject spec, List<MultiblockDiagnostic> errors)
    {
        onlyKeys(spec, "stage_count", java.util.Set.of("mode", "base", "value", "min", "max"), errors);
        Integer base = rampField(spec, "base", false, MultiblockScaling.DEFAULT_STAGE_COUNT,
                MultiblockScaling.MIN_STAGE_COUNT, MultiblockScaling.MAX_STAGE_COUNT,
                "stage_count", errors);
        Integer value = rampField(spec, "value", true, 0,
                0, MultiblockScaling.MAX_STAGE_COUNT, "stage_count", errors);
        Integer min = rampField(spec, "min", false, MultiblockScaling.MIN_STAGE_COUNT,
                MultiblockScaling.MIN_STAGE_COUNT, MultiblockScaling.MAX_STAGE_COUNT,
                "stage_count", errors);
        Integer max = rampField(spec, "max", false, MultiblockScaling.MAX_STAGE_COUNT,
                MultiblockScaling.MIN_STAGE_COUNT, MultiblockScaling.MAX_STAGE_COUNT,
                "stage_count", errors);
        if (base == null || value == null || min == null || max == null) return null;
        try
        {
            return new MultiblockScaling.StageRamp(base, value, min, max);
        }
        catch (RuntimeException exception)
        {
            errors.add(error("PATTERN_BAD_SCALING", exception.getMessage()));
            return null;
        }
    }

    @Nullable
    private static Integer rampField(JsonObject spec, String key, boolean required, int defaultValue,
                                     int min, int max, String field, List<MultiblockDiagnostic> errors)
    {
        JsonElement element = spec.get(key);
        if (element == null)
        {
            if (!required) return defaultValue;
            errors.add(error("PATTERN_BAD_SCALING", field + " must declare an integer " + key));
            return null;
        }
        Integer value = intValue(element);
        if (value == null || value < min || value > max)
        {
            errors.add(error("PATTERN_BAD_SCALING", field + "." + key + " must be an integer in " + min + ".."
                    + max + ", found " + value));
            return null;
        }
        return value;
    }

    // -------------------------------------------------------------- warnings --

    /**
     * Reports allowed blocks / the controller that are not registered. The
     * pattern still loads; unknown ids simply never match at runtime.
     */
    public static List<MultiblockDiagnostic> unknownBlocks(MultiblockPattern pattern,
                                                           Predicate<String> knownBlocks)
    {
        List<MultiblockDiagnostic> warnings = new ArrayList<>();
        if (pattern == null || knownBlocks == null) return warnings;
        Set<String> seen = new LinkedHashSet<>();
        if (!knownBlocks.test(pattern.controller())) seen.add(pattern.controller());
        for (MultiblockPattern.Cell cell : pattern.cells().values())
            for (String block : cell.blocks())
                if (!knownBlocks.test(block)) seen.add(block);
        for (String block : seen)
            warnings.add(MultiblockDiagnostic.warning("UNKNOWN_BLOCK",
                    "block " + block + " is referenced by pattern " + pattern.id()
                            + " but is not registered; those cells can never match"));
        return warnings;
    }

    // --------------------------------------------------------------- helpers --

    private static ParseResult fail(MultiblockDiagnostic diagnostic)
    {
        return new ParseResult(null, List.of(diagnostic));
    }

    private static MultiblockDiagnostic error(String code, String message)
    {
        return MultiblockDiagnostic.error(code, message);
    }

    @Nullable
    private static String stringValue(JsonElement element)
    {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        return element.getAsString();
    }

    @Nullable
    private static Integer intValue(JsonElement element)
    {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return null;
        try
        {
            double value = element.getAsDouble();
            if (!Double.isFinite(value) || value != Math.rint(value)
                    || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) return null;
            return (int) value;
        }
        catch (RuntimeException exception)
        {
            return null;
        }
    }

    @Nullable
    private static int[] intArray(JsonElement element)
    {
        if (element == null || !element.isJsonArray()) return null;
        JsonArray array = element.getAsJsonArray();
        if (array.size() != 3) return null;
        int[] values = new int[3];
        for (int index = 0; index < 3; index++)
        {
            Integer value = intValue(array.get(index));
            if (value == null) return null;
            values[index] = value;
        }
        return values;
    }

    @Nullable
    private static Boolean boolValue(JsonObject object, String key)
    {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) return null;
        return element.getAsBoolean();
    }
}
