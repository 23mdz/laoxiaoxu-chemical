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
 * @param domain     the use domain named by {@code use_id}
 * @param confidence provenance; every shipped V7.2b rule is {@code ESTIMATED}
 * @param match      the conditions the substance must satisfy
 * @param params     free-form display parameters (strings) attached to a match
 */
public record UseRule(String id, UseDomain domain, Confidence confidence, UseMatch match,
                      Map<String, String> params)
{
    public UseRule
    {
        id = id == null ? "" : id.trim();
        if (id.isEmpty()) throw new IllegalArgumentException("use rule id must not be blank");
        if (domain == null) throw new IllegalArgumentException("use rule " + id + " has no domain");
        confidence = confidence == null ? Confidence.UNKNOWN : confidence;
        if (match == null)
            throw new IllegalArgumentException("use rule " + id + " has no match block");
        params = params == null ? Map.of() : Map.copyOf(params);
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
        UseDomain domain = UseDomain.byId(json.get("use_id").getAsString()).orElseThrow(() ->
                new IllegalArgumentException(ruleWhere + ": unknown use_id '"
                        + json.get("use_id").getAsString() + "' (known: " + UseDomain.ids() + ")"));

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
        return new UseRule(id, domain, confidence, match, params);
    }

    /** Lower-case domain id, used by the command and the JEI line. */
    public String useId()
    {
        return domain.id();
    }

    /** True when this rule's {@code use_id} is the requested domain id. */
    public boolean matchesUse(String useId)
    {
        return useId != null && domain.id().equals(useId.trim().toLowerCase(Locale.ROOT));
    }
}
