package com.chemical.core.usecase;

import com.chemical.chemistry.hazard.Confidence;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One shipped use rule: {@code id + use_id + confidence + match + params}.
 *
 * <p>Rules are loaded in file order. Unlike the hazard classifier, a use
 * inference is <strong>not</strong> first-match-wins: every matching rule
 * contributes one use, which is how ammonium nitrate ends up as
 * {@code fertilizer + explosive} at the same time. Within one use id the first
 * matching rule supplies the params (so the shipped order is meaningful), and
 * duplicate rule ids are rejected.</p>
 *
 * @param id         stable rule id, unique in the table
 * @param useId      data-driven category id named by {@code use_id}; declared
 *                   in the document's {@code domains} array and validated there
 * @param confidence provenance; every shipped V7.2b rule is {@code ESTIMATED}
 * @param match      the conditions the substance must satisfy
 * @param params     free-form display parameters (strings) attached to a match
 * @param source     document location that supplied the rule, e.g.
 *                   {@code data/chemical/usecase/uses.json:rules[0]}
 */
public record UseRule(String id, String useId, Confidence confidence, UseMatch match,
                      Map<String, String> params, String source)
{
    public UseRule
    {
        id = id == null ? "" : id.trim();
        if (id.isEmpty()) throw new IllegalArgumentException("use rule id must not be blank");
        useId = UseDomain.normalizeId(useId);
        confidence = confidence == null ? Confidence.UNKNOWN : confidence;
        if (match == null)
            throw new IllegalArgumentException("use rule " + id + " has no match block");
        params = params == null ? Map.of() : Map.copyOf(params);
        source = source == null ? "" : source.trim();
    }

    /** Parses one rule object. */
    public static UseRule parse(JsonObject json, String where)
    {
        if (json == null || !json.has("id"))
            throw new IllegalArgumentException(where + ": use rule needs an 'id'");
        String id = json.get("id").getAsString().trim();
        if (id.isEmpty()) throw new IllegalArgumentException(where + ": use rule id is blank");
        String ruleWhere = where + ":" + id;

        if (!json.has("use_id") || json.get("use_id").getAsString().isBlank())
            throw new IllegalArgumentException(ruleWhere + ": use rule needs a 'use_id'");
        String useId;
        try
        {
            useId = UseDomain.normalizeId(json.get("use_id").getAsString());
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(ruleWhere + ": " + e.getMessage());
        }

        String confidenceText = json.has("confidence")
                ? json.get("confidence").getAsString() : "";
        Confidence confidence = Confidence.byKey(confidenceText).orElseThrow(() ->
                new IllegalArgumentException(ruleWhere + ": confidence '" + confidenceText
                        + "' must be ESTIMATED"));
        if (confidence != Confidence.ESTIMATED)
            throw new IllegalArgumentException(ruleWhere + ": confidence must be ESTIMATED, got "
                    + confidence);

        if (!json.has("match") || !json.get("match").isJsonObject())
            throw new IllegalArgumentException(ruleWhere + ": use rule needs a 'match' object");
        UseMatch match = UseMatch.parse(json.getAsJsonObject("match"), ruleWhere + ".match");

        Map<String, String> params = new LinkedHashMap<>();
        if (json.has("params"))
        {
            JsonElement paramsElement = json.get("params");
            if (!paramsElement.isJsonObject())
                throw new IllegalArgumentException(ruleWhere + ": params must be an object");
            for (String key : paramsElement.getAsJsonObject().keySet())
            {
                JsonElement value = paramsElement.getAsJsonObject().get(key);
                if (value.isJsonPrimitive()) params.put(key, value.getAsString());
                else throw new IllegalArgumentException(ruleWhere + ": param '" + key
                        + "' must be a string/number/boolean");
            }
        }
        return new UseRule(id, useId, confidence, match, params, where);
    }

    /** True when this rule's {@code use_id} is the requested domain id. */
    public boolean matchesUse(String useId)
    {
        return useId != null && this.useId.equals(useId.trim().toLowerCase(Locale.ROOT));
    }
}
