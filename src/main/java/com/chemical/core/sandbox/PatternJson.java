package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * JSON loader for {@link FunctionalGroupPattern} definitions.
 *
 * <p>Schema (numbers may be exact integers or {@code {"min":..,"max":..}} range
 * objects; omitted constraints mean "any"):</p>
 * <pre>{@code
 * {
 *   "id": "aromatic_ch",
 *   "name": "Aromatic C-H",
 *   "description": "optional text",
 *   "atoms": [
 *     {"label": "c", "element": "C", "charge": 0,
 *      "implicit_h": {"min": 1, "max": 4}, "degree": 2},
 *     {"label": "c1", "elements": ["C"]}
 *   ],
 *   "bonds": [
 *     {"first": "c", "second": "c1", "orders": [1, 2]}
 *   ]
 * }
 * }</pre>
 *
 * <p>{@link #parsePatterns(String)} accepts an array of such objects or an
 * object {@code {"patterns":[...]}}. Unknown fields, duplicate JSON keys,
 * dangling bond labels and out-of-range orders are rejected so typos do not
 * silently widen a pattern.</p>
 */
public final class PatternJson
{
    private static final Set<String> PATTERN_FIELDS = Set.of("id", "name", "description", "atoms", "bonds");
    private static final Set<String> ATOM_FIELDS =
            Set.of("label", "element", "elements", "charge", "implicit_h", "degree");
    private static final Set<String> BOND_FIELDS = Set.of("first", "second", "order", "orders");
    private static final Set<String> RANGE_FIELDS = Set.of("min", "max");
    private static final Set<String> PATTERNS_CONTAINER_FIELDS = Set.of("patterns");

    private PatternJson()
    {
    }

    public static FunctionalGroupPattern parse(String json)
    {
        return parsePattern(SandboxJson.object(SandboxJson.parse(json), "pattern"), "pattern");
    }

    public static List<FunctionalGroupPattern> parsePatterns(String json)
    {
        Object root = SandboxJson.parse(json);
        if (root instanceof List<?> rawList)
        {
            List<Object> array = SandboxJson.array(rawList, "patterns");
            List<FunctionalGroupPattern> patterns = new ArrayList<>();
            for (int i = 0; i < array.size(); i++)
                patterns.add(parsePattern(SandboxJson.object(array.get(i), "patterns[" + i + "]"),
                        "patterns[" + i + "]"));
            return List.copyOf(patterns);
        }
        Map<String, Object> object = SandboxJson.object(root, "root");
        rejectUnknown(object, PATTERNS_CONTAINER_FIELDS, "root");
        Object patternsValue = object.get("patterns");
        if (patternsValue == null) throw new SandboxException("root.patterns is required");
        List<Object> array = SandboxJson.array(patternsValue, "root.patterns");
        List<FunctionalGroupPattern> patterns = new ArrayList<>();
        for (int i = 0; i < array.size(); i++)
            patterns.add(parsePattern(SandboxJson.object(array.get(i), "root.patterns[" + i + "]"),
                    "root.patterns[" + i + "]"));
        return List.copyOf(patterns);
    }

    private static FunctionalGroupPattern parsePattern(Map<String, Object> object, String where)
    {
        rejectUnknown(object, PATTERN_FIELDS, where);
        String id = requiredString(object, "id", where);
        String name = object.containsKey("name") ? SandboxJson.string(object.get("name"), where + ".name") : id;
        String description = object.containsKey("description")
                ? SandboxJson.string(object.get("description"), where + ".description")
                : "";
        Object atomsValue = object.get("atoms");
        if (atomsValue == null) throw new SandboxException(where + ".atoms is required");
        List<Object> atoms = SandboxJson.array(atomsValue, where + ".atoms");
        if (atoms.isEmpty()) throw new SandboxException(where + ".atoms must not be empty");
        FunctionalGroupPattern.Builder builder = FunctionalGroupPattern.builder(id, name).description(description);
        for (int i = 0; i < atoms.size(); i++)
            builder.atom(parseAtom(SandboxJson.object(atoms.get(i), where + ".atoms[" + i + "]"),
                    where + ".atoms[" + i + "]"));
        Object bondsValue = object.get("bonds");
        if (bondsValue != null)
        {
            List<Object> bonds = SandboxJson.array(bondsValue, where + ".bonds");
            for (int i = 0; i < bonds.size(); i++)
                parseBond(builder, SandboxJson.object(bonds.get(i), where + ".bonds[" + i + "]"),
                        where + ".bonds[" + i + "]");
        }
        return builder.build();
    }

    private static PatternAtom parseAtom(Map<String, Object> object, String where)
    {
        rejectUnknown(object, ATOM_FIELDS, where);
        String label = requiredString(object, "label", where);
        PatternAtom.Builder builder = PatternAtom.builder(label);
        boolean hasElement = object.containsKey("element");
        boolean hasElements = object.containsKey("elements");
        if (hasElement && hasElements)
            throw new SandboxException(where + " must not declare both element and elements");
        if (hasElement)
            builder.element(SandboxJson.string(object.get("element"), where + ".element"));
        if (hasElements)
        {
            List<Object> elements = SandboxJson.array(object.get("elements"), where + ".elements");
            if (elements.isEmpty()) throw new SandboxException(where + ".elements must not be empty");
            String[] values = new String[elements.size()];
            for (int i = 0; i < elements.size(); i++)
                values[i] = SandboxJson.string(elements.get(i), where + ".elements[" + i + "]");
            builder.elements(values);
        }
        if (object.containsKey("charge"))
        {
            int[] range = range(object.get("charge"), where + ".charge");
            builder.chargeRange(range[0], range[1]);
        }
        if (object.containsKey("implicit_h"))
        {
            int[] range = range(object.get("implicit_h"), where + ".implicit_h");
            builder.implicitHydrogens(range[0], range[1]);
        }
        if (object.containsKey("degree"))
        {
            int[] range = range(object.get("degree"), where + ".degree");
            builder.degreeRange(range[0], range[1]);
        }
        return builder.build();
    }

    private static void parseBond(FunctionalGroupPattern.Builder builder, Map<String, Object> object, String where)
    {
        rejectUnknown(object, BOND_FIELDS, where);
        String first = requiredString(object, "first", where);
        String second = requiredString(object, "second", where);
        boolean hasOrder = object.containsKey("order");
        boolean hasOrders = object.containsKey("orders");
        if (hasOrder && hasOrders)
            throw new SandboxException(where + " must not declare both order and orders");
        if (hasOrder)
        {
            builder.bond(first, second, SandboxJson.integer(object.get("order"), where + ".order"));
        }
        else if (hasOrders)
        {
            List<Object> orders = SandboxJson.array(object.get("orders"), where + ".orders");
            if (orders.isEmpty()) throw new SandboxException(where + ".orders must not be empty");
            int[] values = new int[orders.size()];
            for (int i = 0; i < orders.size(); i++)
                values[i] = SandboxJson.integer(orders.get(i), where + ".orders[" + i + "]");
            builder.bond(first, second, values);
        }
        else
        {
            builder.bond(first, second);
        }
    }

    private static int[] range(Object value, String where)
    {
        if (value instanceof Double)
        {
            int exact = SandboxJson.integer(value, where);
            return new int[]{exact, exact};
        }
        Map<String, Object> object = SandboxJson.object(value, where);
        rejectUnknown(object, RANGE_FIELDS, where);
        if (object.isEmpty()) throw new SandboxException(where + " range must declare min and/or max");
        int min = object.containsKey("min") ? SandboxJson.integer(object.get("min"), where + ".min") : Integer.MIN_VALUE;
        int max = object.containsKey("max") ? SandboxJson.integer(object.get("max"), where + ".max") : Integer.MAX_VALUE;
        if (min > max) throw new SandboxException(where + " range minimum exceeds maximum");
        return new int[]{min, max};
    }

    private static String requiredString(Map<String, Object> object, String field, String where)
    {
        Object value = object.get(field);
        if (value == null) throw new SandboxException(where + "." + field + " is required");
        String text = SandboxJson.string(value, where + "." + field);
        if (text.isBlank()) throw new SandboxException(where + "." + field + " must not be blank");
        return text;
    }

    private static void rejectUnknown(Map<String, Object> object, Set<String> allowed, String where)
    {
        for (String field : object.keySet())
            if (!allowed.contains(field))
                throw new SandboxException(where + " has unknown field '" + field + "'");
    }
}
