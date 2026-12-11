package com.chemical.core.reaction.sandbox;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable, insertion-ordered set of templates available to one network.
 *
 * <p>Template ids are the dedupe identity, so a duplicate id is a data error
 * and is rejected instead of letting one template shadow another. Lookups by
 * family preserve registration order, which keeps candidate enumeration
 * deterministic.</p>
 */
public final class TemplateRegistry
{
    private final Map<String, ReactionTemplate> byId;

    public TemplateRegistry(Collection<? extends ReactionTemplate> templates)
    {
        if (templates == null)
            throw new IllegalArgumentException("templates are required");
        Map<String, ReactionTemplate> map = new LinkedHashMap<>();
        for (ReactionTemplate template : templates)
        {
            if (template == null)
                throw new IllegalArgumentException("null reaction template");
            if (template.id() == null || template.id().isBlank())
                throw new IllegalArgumentException("reaction template id is required");
            if (template.family() == null)
                throw new IllegalArgumentException("reaction template family is required for '"
                        + template.id() + "'");
            if (map.putIfAbsent(template.id(), template) != null)
                throw new IllegalArgumentException("duplicate reaction template id '" + template.id() + "'");
        }
        byId = Collections.unmodifiableMap(map);
    }

    public static TemplateRegistry of(ReactionTemplate... templates)
    {
        if (templates == null)
            throw new IllegalArgumentException("templates are required");
        return new TemplateRegistry(Arrays.asList(templates));
    }

    public static TemplateRegistry empty()
    {
        return new TemplateRegistry(List.of());
    }

    /** Templates in registration order. */
    public List<ReactionTemplate> all()
    {
        return List.copyOf(byId.values());
    }

    public Optional<ReactionTemplate> find(String templateId)
    {
        if (templateId == null) return Optional.empty();
        return Optional.ofNullable(byId.get(templateId));
    }

    /** Templates of one family in registration order. */
    public List<ReactionTemplate> byFamily(TemplateFamily family)
    {
        if (family == null)
            throw new IllegalArgumentException("template family is required");
        return byId.values().stream().filter(template -> template.family() == family).toList();
    }

    public int size()
    {
        return byId.size();
    }
}
