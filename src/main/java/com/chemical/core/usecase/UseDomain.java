package com.chemical.core.usecase;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One use category declared in the rule document's {@code domains} array.
 *
 * <p>V14-04 makes the category list data-driven: ids, display labels,
 * descriptions, optional icons and provenance come from
 * {@code data/chemical/usecase/uses.json} (or a data-pack extension), not
 * from a Java enum. A pack adds a category by declaring it in {@code domains}
 * and attaching at least one rule with the same {@code use_id}.</p>
 *
 * @param id          lower-case category id, matching {@code [a-z][a-z0-9_]*}
 * @param label       display label; defaults to the id when blank
 * @param description one-line description of the abstract use
 * @param icon        optional display icon reference; empty when not authored
 * @param source      provenance note from the rule document
 */
public record UseDomain(String id, String label, String description, String icon, String source)
{
    private static final Pattern ID_PATTERN = Pattern.compile("[a-z][a-z0-9_]*");

    public UseDomain
    {
        id = normalizeId(id);
        label = label == null || label.isBlank() ? id : label.trim();
        description = description == null ? "" : description.trim();
        icon = icon == null ? "" : icon.trim();
        source = source == null ? "" : source.trim();
    }

    /**
     * Normalises and validates a category id.
     *
     * @throws IllegalArgumentException when the id does not match
     *                                  {@code [a-z][a-z0-9_]*}
     */
    public static String normalizeId(String raw)
    {
        String id = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!ID_PATTERN.matcher(id).matches())
            throw new IllegalArgumentException("use id '" + (raw == null ? "" : raw)
                    + "' must match " + ID_PATTERN.pattern());
        return id;
    }
}
