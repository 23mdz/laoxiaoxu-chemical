package com.chemical.core.search;

/**
 * Small text helpers shared by the search core. Everything here is pure Java
 * so the review gate stays testable without a Forge or Minecraft bootstrap.
 */
final class SearchTexts
{
    private SearchTexts()
    {
    }

    /**
     * Clips {@code raw} to at most {@code max} characters, removes ISO control
     * characters (line breaks/tabs become spaces) and trims the result.
     */
    static String clip(String raw, int max)
    {
        if (raw == null || max <= 0) return "";
        StringBuilder out = new StringBuilder(Math.min(raw.length(), max));
        for (int i = 0; i < raw.length() && out.length() < max; i++)
        {
            char c = raw.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t')
            {
                out.append(' ');
            }
            else if (c < 0x20 || c == 0x7f)
            {
                // drop other control characters: never render them in chat/json
            }
            else
            {
                out.append(c);
            }
        }
        return out.toString().trim();
    }

    /**
     * Query sent to a provider: trimmed, whitespace-collapsed and capped at
     * {@link SearchService#MAX_QUERY_CHARS}. Returns {@code null} for an
     * unusable query (blank, too long, or with control characters).
     */
    static String normalizeQuery(String raw)
    {
        if (raw == null) return null;
        String clipped = clip(raw, SearchService.MAX_QUERY_CHARS + 1);
        StringBuilder collapsed = new StringBuilder(clipped.length());
        boolean pendingSpace = false;
        for (int i = 0; i < clipped.length(); i++)
        {
            char c = clipped.charAt(i);
            if (Character.isWhitespace(c))
            {
                pendingSpace = collapsed.length() > 0;
                continue;
            }
            if (pendingSpace)
            {
                collapsed.append(' ');
                pendingSpace = false;
            }
            collapsed.append(c);
        }
        String query = collapsed.toString();
        if (query.isEmpty() || query.length() > SearchService.MAX_QUERY_CHARS) return null;
        return query;
    }
}
