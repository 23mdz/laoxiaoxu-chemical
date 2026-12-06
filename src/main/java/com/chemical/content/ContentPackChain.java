package com.chemical.content;

import com.chemical.core.reaction.sandbox.ReactionTemplate;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One ordered sandbox template chain of a schema 3 content pack.
 *
 * <p>JSON format ({@code {"schema":1,"chains":[...]}}):</p>
 * <pre>{@code
 * {
 *   "id": "p4_brine_to_bleach_chain",
 *   "name_en": "Brine to bleach",
 *   "name_zh": "盐水制漂白液",
 *   "target": "sodium_hypochlorite",
 *   "raw_materials": ["sodium_chloride", "water"],
 *   "steps": ["p4_brine_electrolysis", "p4_chlorine_absorption"],
 *   "note": "runs the two sandbox templates in one vessel"
 * }
 * }</pre>
 *
 * <p>A chain is the sandbox counterpart of a route declaration: instead of
 * vessel reaction ids it lists {@code sandbox_templates} ids in execution
 * order. The loader verifies that every step is declared by the same pack, that
 * the target and raw materials are known substances, and that the last step's
 * fixed product list contains the target. Capability-based inputs cannot be
 * checked without a concrete vessel inventory, so per-step input connectivity is
 * not validated.</p>
 *
 * @param id           declaration id, unique inside the pack
 * @param nameEn       English display name, defaults to the id
 * @param nameZh       Chinese display name, defaults to {@code nameEn}
 * @param target       substance the last step must produce
 * @param rawMaterials substances the chain starts from (documentation/audit only)
 * @param steps        ordered sandbox template ids, first step first
 * @param note         free-form note (documentation only)
 */
public record ContentPackChain(String id, String nameEn, String nameZh, String target,
                               List<String> rawMaterials, List<String> steps, String note)
{
    public ContentPackChain
    {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("chain id must not be blank");
        id = id.trim();
        if (target == null || target.isBlank())
            throw new IllegalArgumentException("chain '" + id + "' needs a target");
        target = target.trim();
        if (steps == null || steps.isEmpty())
            throw new IllegalArgumentException("chain '" + id + "' needs at least one step");
        steps = List.copyOf(steps);
        rawMaterials = rawMaterials == null ? List.of() : List.copyOf(rawMaterials);
        for (String step : steps)
            if (step == null || step.isBlank())
                throw new IllegalArgumentException("chain '" + id + "' has a blank step id");
        for (String material : rawMaterials)
            if (material == null || material.isBlank())
                throw new IllegalArgumentException("chain '" + id + "' has a blank raw material id");
        nameEn = nameEn == null || nameEn.isBlank() ? id : nameEn.trim();
        nameZh = nameZh == null || nameZh.isBlank() ? nameEn : nameZh.trim();
        note = note == null ? "" : note;
    }

    private static final Set<String> FIELDS =
            Set.of("id", "name_en", "name_zh", "target", "raw_materials", "steps", "note");

    /**
     * One-line description for a command/diagnostic: id, target, raw materials
     * and the ordered steps (the same shape as the content-pack route output).
     */
    public String summary()
    {
        return "chain " + id + " target=" + target + " raw=" + rawMaterials + " steps=" + steps;
    }

    /**
     * Parses and validates one entry.
     *
     * @param knownSubstances every known substance id (packed and globally loaded)
     * @param sandboxTemplates sandbox templates declared by the same pack, keyed by id
     */
    static ContentPackChain parse(JsonObject object, String where, Set<String> knownSubstances,
                                  Map<String, ReactionTemplate> sandboxTemplates)
    {
        ContentPackJson.rejectUnknown(object, FIELDS, where);
        String id = ContentPackJson.requiredString(object, "id", where);
        String nameEn = ContentPackJson.optionalString(object, "name_en", id, where);
        String nameZh = ContentPackJson.optionalString(object, "name_zh", nameEn, where);
        String target = ContentPackJson.requiredString(object, "target", where);
        List<String> rawMaterials = ContentPackJson.stringList(object, "raw_materials", where);
        List<String> steps = ContentPackJson.stringList(object, "steps", where);
        String note = ContentPackJson.optionalString(object, "note", "", where);
        if (!knownSubstances.contains(target))
            throw new IllegalArgumentException(where + " chain '" + id
                    + "' targets unknown substance '" + target + "'");
        for (String material : rawMaterials)
            if (!knownSubstances.contains(material))
                throw new IllegalArgumentException(where + " chain '" + id
                        + "' uses unknown raw material '" + material + "'");
        ReactionTemplate last = null;
        for (String step : steps)
        {
            ReactionTemplate template = sandboxTemplates.get(step);
            if (template == null)
                throw new IllegalArgumentException(where + " chain '" + id
                        + "' references unknown sandbox template '" + step
                        + "' (declare it in the same pack)");
            last = template;
        }
        ContentPackChain chain = new ContentPackChain(id, nameEn, nameZh, target, rawMaterials,
                steps, note);
        Set<String> products = ContentPack.sandboxProducts(last);
        if (!products.contains(target))
            throw new IllegalArgumentException(where + " chain '" + id + "' target '" + target
                    + "' is not produced by the last step '" + last.id() + "' (products "
                    + products + ")");
        return chain;
    }
}
