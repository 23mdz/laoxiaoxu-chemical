package com.chemical.apparatus;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * P3b-2 visible-listing rule shared by the creative tab and JEI.
 *
 * <p>The visible apparatus listing is the set of active families. Every other
 * id in the registration shell - the 71 legacy variant id, a family removed by
 * a content pack and, when the internal official active filter is enabled,
 * every hidden official type - is not listed. With no active family at all
 * every apparatus stack is hidden instead of leaking the legacy items; the
 * registration shell and old NBT keep working.</p>
 */
public final class ApparatusVisibility
{
    private ApparatusVisibility()
    {
    }

    /** Active family ids, in families.json order. */
    public static Set<String> activeFamilyIds()
    {
        Set<String> ids = new LinkedHashSet<>();
        for (ApparatusType family : ApparatusRegistry.families()) ids.add(family.id());
        return Collections.unmodifiableSet(ids);
    }

    /**
     * Registration-shell ids that are not active families (legacy variants and
     * inactive or filtered families), sorted by id.
     */
    public static Set<String> hiddenRegistrationIds()
    {
        Set<String> families = activeFamilyIds();
        Set<String> hidden = new TreeSet<>();
        for (ApparatusType type : ApparatusRegistry.registrationCatalog())
            if (!families.contains(type.id())) hidden.add(type.id());
        return Collections.unmodifiableSet(hidden);
    }

    /** True when an apparatus id must be hidden from listings (not an active family). */
    public static boolean isHiddenForListing(String apparatusId)
    {
        return isHiddenForListing(apparatusId, activeFamilyIds());
    }

    /** Same test against an already computed {@link #activeFamilyIds()} set. */
    public static boolean isHiddenForListing(String apparatusId, Set<String> activeFamilyIds)
    {
        return apparatusId != null && !apparatusId.isEmpty()
                && (activeFamilyIds == null || !activeFamilyIds.contains(apparatusId));
    }
}
