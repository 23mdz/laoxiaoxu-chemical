package com.chemical.apparatus;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Capability component vocabulary for apparatus. A data pack declares
 * {@code "behaviors": ["heatable", "reactable"]}; legacy content keeps working
 * because the set is derived from the old {@code flags} as well.
 *
 * <p>This is a plain-Java component registry (not a Forge Capability) so it can
 * be queried on both sides and reloaded with the apparatus data.</p>
 */
public final class ApparatusBehaviors
{
    /** Marker interface for one behavior component. */
    public interface Behavior
    {
        String id();
    }

    public interface Heatable extends Behavior
    {
        @Override
        default String id() { return "heatable"; }
    }

    public interface Condensable extends Behavior
    {
        @Override
        default String id() { return "condensable"; }
    }

    public interface Separable extends Behavior
    {
        @Override
        default String id() { return "separable"; }
    }

    public interface Sealable extends Behavior
    {
        @Override
        default String id() { return "sealable"; }
    }

    public interface Pumpable extends Behavior
    {
        @Override
        default String id() { return "pumpable"; }
    }

    public interface Stirrable extends Behavior
    {
        @Override
        default String id() { return "stirrable"; }
    }

    public interface Reactable extends Behavior
    {
        @Override
        default String id() { return "reactable"; }
    }

    private static final Map<String, Behavior> REGISTRY = new LinkedHashMap<>();

    static
    {
        register(new Heatable() { });
        register(new Condensable() { });
        register(new Separable() { });
        register(new Sealable() { });
        register(new Pumpable() { });
        register(new Stirrable() { });
        register(new Reactable() { });
    }

    private ApparatusBehaviors()
    {
    }

    public static void register(Behavior behavior)
    {
        if (behavior != null && behavior.id() != null)
            REGISTRY.put(behavior.id().toLowerCase(Locale.ROOT), behavior);
    }

    public static Set<String> known()
    {
        return Set.copyOf(REGISTRY.keySet());
    }

    /** Resolved behavior ids for an apparatus (JSON declaration + legacy flags). */
    public static Set<String> of(ApparatusType type)
    {
        Set<String> result = new LinkedHashSet<>();
        for (String declared : type.behaviors())
            result.add(declared.toLowerCase(Locale.ROOT));
        if (type.hasFlag("CAN_HEAT")) result.add("heatable");
        if (type.hasFlag("CONDENSES")) result.add("condensable");
        if (type.hasFlag("SEPARATES")) result.add("separable");
        if (type.hasFlag("SEALED")) result.add("sealable");
        if (type.hasFlag("PUMP")) result.add("pumpable");
        if (type.hasFlag("STIRRER")) result.add("stirrable");
        if (type.hasFlag("REACTOR")) result.add("reactable");
        result.retainAll(REGISTRY.keySet());
        return result;
    }

    public static boolean has(ApparatusType type, String behaviorId)
    {
        return behaviorId != null && of(type).contains(behaviorId.toLowerCase(Locale.ROOT));
    }
}
