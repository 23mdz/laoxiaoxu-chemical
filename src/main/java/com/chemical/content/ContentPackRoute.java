package com.chemical.content;

import java.util.List;

/**
 * One route declaration loaded from a content pack: an ordered chain of
 * reactions that turns the declared raw materials into {@link #target()}.
 *
 * <p>The loader validates the chain (every reaction exists, consecutive steps
 * are connected, every input is a declared raw material or produced earlier,
 * the last step produces the target). The record itself only enforces shape.</p>
 *
 * <p>JSON format ({@code {"routes":[...]}}):</p>
 * <pre>{@code
 * {
 *   "id": "p39_diethylamine_route",
 *   "target": "p39_diethylamine",
 *   "raw_materials": ["p39_nitroethane", "hydrogen", "ethene"],
 *   "steps": ["p39_nitroethane_hydrogenation", "p39_ethylamine_ethylation"]
 * }
 * }</pre>
 *
 * @param id           declaration id (unique inside the pack)
 * @param target       substance the last step must produce
 * @param rawMaterials substances the route starts from (first-step inputs)
 * @param steps        ordered reaction ids, dependencies first
 */
public record ContentPackRoute(String id, String target, List<String> rawMaterials, List<String> steps)
{
    public ContentPackRoute
    {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("route id must not be blank");
        if (target == null || target.isBlank()) throw new IllegalArgumentException("route target must not be blank");
        id = id.trim();
        target = target.trim();
        rawMaterials = rawMaterials == null ? List.of() : List.copyOf(rawMaterials);
        steps = steps == null ? List.of() : List.copyOf(steps);
        if (steps.isEmpty()) throw new IllegalArgumentException("route '" + id + "' needs at least one step");
        for (String step : steps)
            if (step == null || step.isBlank())
                throw new IllegalArgumentException("route '" + id + "' has a blank step id");
        for (String material : rawMaterials)
            if (material == null || material.isBlank())
                throw new IllegalArgumentException("route '" + id + "' has a blank raw material id");
    }
}
