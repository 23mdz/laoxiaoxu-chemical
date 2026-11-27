package com.chemical.apparatus;

import java.util.Map;

/**
 * Which three-dimensional model family an apparatus shape is drawn with.
 *
 * <p>This is plain data with no client classes, so the dedicated server (and
 * the self-test) can check that every mountable apparatus has a model without
 * loading any rendering code. {@code client/AttachmentModels} owns the actual
 * geometry per kind.</p>
 */
public final class AttachmentShape
{
    /** One modelled family per apparatus shape. */
    public enum Kind
    {
        THERMOMETER,
        CONDENSER,
        COLUMN,
        STIR_ROD,
        STOPPER,
        VALVE,
        Y_TUBE,
        T_TUBE,
        SIPHON,
        CONNECTOR,
        FUNNEL,
        SEP_FUNNEL
    }

    private static final Map<String, Kind> SHAPES = Map.ofEntries(
            Map.entry("thermometer", Kind.THERMOMETER),
            Map.entry("condenser", Kind.CONDENSER),
            Map.entry("column", Kind.COLUMN),
            Map.entry("stir_rod", Kind.STIR_ROD),
            Map.entry("stopper", Kind.STOPPER),
            Map.entry("valve", Kind.VALVE),
            Map.entry("y_tube", Kind.Y_TUBE),
            Map.entry("t_tube", Kind.T_TUBE),
            Map.entry("siphon", Kind.SIPHON),
            Map.entry("connector", Kind.CONNECTOR),
            Map.entry("funnel", Kind.FUNNEL),
            Map.entry("sep_funnel", Kind.SEP_FUNNEL)
    );

    private AttachmentShape()
    {
    }

    public static Kind kindFor(String shape)
    {
        return SHAPES.getOrDefault(shape, Kind.CONNECTOR);
    }

    public static boolean hasModel(String shape)
    {
        return SHAPES.containsKey(shape);
    }

    public static int modelCount()
    {
        return SHAPES.size();
    }

    /** All shapes that have a dedicated model. */
    public static java.util.Set<String> modelledShapes()
    {
        return SHAPES.keySet();
    }
}
