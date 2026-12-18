package com.chemical.testindustry.research;

import com.chemical.api.NamespacedId;

import java.util.List;

/**
 * One independent, data-driven research record of the test addon.
 *
 * <p>The record is intentionally unrelated to Chemical's own research or
 * progression systems: the addon reads its own JSON and decides availability
 * locally. {@code requires} names other addon research records, {@code
 * unlocks} names content ids (which may belong to Chemical).</p>
 */
public record ResearchRecord(NamespacedId id, String title, List<String> requires,
                             List<String> unlocks, String notes)
{
    public ResearchRecord
    {
        if (id == null) throw new IllegalArgumentException("research id is required");
        if (title == null || title.isBlank())
            throw new IllegalArgumentException("research '" + id + "' needs a non-blank title");
        requires = requires == null ? List.of() : List.copyOf(requires);
        unlocks = unlocks == null ? List.of() : List.copyOf(unlocks);
        notes = notes == null ? "" : notes;
        for (String required : requires)
        {
            if (required == null || required.isBlank())
                throw new IllegalArgumentException("research '" + id + "' has a blank prerequisite");
            NamespacedId.parse(required);
        }
        for (String unlock : unlocks)
        {
            if (unlock == null || unlock.isBlank())
                throw new IllegalArgumentException("research '" + id + "' has a blank unlock id");
            NamespacedId.parse(unlock);
        }
    }
}
