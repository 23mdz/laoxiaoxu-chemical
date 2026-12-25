package com.chemical.core.guide;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Server-side view of the currently enabled guide set (ADR-001 D6, §8.4).
 *
 * <p>A request is authorized only when its exact {@code (pack_id, guide_id,
 * guide_version)} key is installed and enabled on the server. Disabled guide
 * ids are reported as {@link GuideAckStatus#GUIDE_DISABLED}; every other
 * unknown/mismatched key is {@link GuideAckStatus#UNKNOWN_GUIDE}. The catalog
 * is built from the content runtime on the server thread and is immutable.</p>
 */
public final class GuideCatalog
{
    /** One enabled guide the server is willing to store progress for. */
    public record Guide(GuideProgressKey key, int pageCount, long digest)
    {
        public Guide
        {
            if (key == null) throw new IllegalArgumentException("guide key is required");
            if (pageCount < 1 || pageCount > GuideProgressModel.MAX_PAGE)
                throw new IllegalArgumentException("page count out of range: " + pageCount);
        }
    }

    /** Authorization outcome for one key. */
    public record Authorization(GuideAckStatus status, int pageCount)
    {
    }

    private final Map<GuideProgressKey, Guide> guides;
    private final Set<String> declaredGuideIds;
    private final Set<String> disabledGuideIds;
    private final GuideState state;

    private GuideCatalog(Map<GuideProgressKey, Guide> guides,
                         Set<String> declaredGuideIds, Set<String> disabledGuideIds,
                         GuideState state)
    {
        this.guides = guides;
        this.declaredGuideIds = declaredGuideIds;
        this.disabledGuideIds = disabledGuideIds;
        this.state = state;
    }

    /**
     * Builds a catalog. At most {@link GuideProgressModel#MAX_ENTRIES} enabled
     * guides are kept; the protocol itself cannot carry more. Duplicate keys
     * keep the first entry so application order (first pack wins) is stable.
     */
    public static GuideCatalog of(Collection<Guide> entries,
                                  Collection<String> declaredGuideIds,
                                  Collection<String> disabledGuideIds,
                                  boolean guideDeclared, boolean guideRejected,
                                  boolean guideDisabledSignal)
    {
        Map<GuideProgressKey, Guide> map = new LinkedHashMap<>();
        if (entries != null)
        {
            for (Guide entry : entries)
            {
                if (entry == null) continue;
                if (!map.containsKey(entry.key()))
                    map.put(entry.key(), entry);
                if (map.size() >= GuideProgressModel.MAX_ENTRIES) break;
            }
        }
        Set<String> declared = boundedSet(declaredGuideIds);
        Set<String> disabled = boundedSet(disabledGuideIds);
        GuideState state = GuideState.resolve(!map.isEmpty(), guideDeclared,
                guideDisabledSignal, guideRejected);
        return new GuideCatalog(Collections.unmodifiableMap(map),
                Collections.unmodifiableSet(declared), Collections.unmodifiableSet(disabled), state);
    }

    public GuideState state()
    {
        return state;
    }

    public Collection<Guide> guides()
    {
        return guides.values();
    }

    public Map<GuideProgressKey, Guide> map()
    {
        return guides;
    }

    public Set<String> declaredGuideIds()
    {
        return declaredGuideIds;
    }

    public Set<String> disabledGuideIds()
    {
        return disabledGuideIds;
    }

    public boolean contains(GuideProgressKey key)
    {
        return key != null && guides.containsKey(key);
    }

    public int pageCount(GuideProgressKey key)
    {
        Guide guide = key == null ? null : guides.get(key);
        return guide == null ? 0 : guide.pageCount();
    }

    /** Authorizes one key and returns the page count when accepted. */
    public Authorization authorize(GuideProgressKey key)
    {
        if (key == null) return new Authorization(GuideAckStatus.UNKNOWN_GUIDE, 0);
        Guide guide = guides.get(key);
        if (guide != null) return new Authorization(GuideAckStatus.OK, guide.pageCount());
        if (disabledGuideIds.contains(key.guideId()))
            return new Authorization(GuideAckStatus.GUIDE_DISABLED, 0);
        return new Authorization(GuideAckStatus.UNKNOWN_GUIDE, 0);
    }

    /** Keys of the enabled guides in application order. */
    public List<GuideProgressKey> keys()
    {
        return List.copyOf(guides.keySet());
    }

    private static Set<String> boundedSet(Collection<String> values)
    {
        Set<String> copy = new LinkedHashSet<>();
        if (values != null)
            for (String value : values)
                if (value != null && !value.isBlank()
                        && value.length() <= GuideProgressKey.MAX_GUIDE_ID_LENGTH)
                    copy.add(value);
        return copy;
    }
}
