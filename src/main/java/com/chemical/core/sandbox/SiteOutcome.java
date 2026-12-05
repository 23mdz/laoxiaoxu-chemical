package com.chemical.core.sandbox;

import java.util.List;

/**
 * Outcome of attempting one {@link ReactionSite}. A rejected site contributes
 * its violations to the run but no products: partial/invalid products are never
 * reported.
 */
public record SiteOutcome(ReactionSite site, boolean accepted, List<Violation> violations)
{
    public SiteOutcome
    {
        if (site == null) throw new SandboxException("site outcome requires a site");
        violations = violations == null ? List.of() : List.copyOf(violations);
    }

    public static SiteOutcome accepted(ReactionSite site)
    {
        return new SiteOutcome(site, true, List.of());
    }

    public static SiteOutcome rejected(ReactionSite site, List<Violation> violations)
    {
        if (violations == null || violations.isEmpty())
            throw new SandboxException("rejected site must carry at least one violation");
        return new SiteOutcome(site, false, violations);
    }
}
