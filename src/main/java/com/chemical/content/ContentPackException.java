package com.chemical.content;

import java.util.List;

/**
 * Thrown when a content pack fails validation. The pack is rejected as a whole
 * and nothing is registered into the global tables.
 *
 * <p>{@link #problems()} is bounded (see {@link ContentPackLoadReport#MAX_REPORT_ENTRIES});
 * the first problem is also the exception message.</p>
 */
public final class ContentPackException extends RuntimeException
{
    private final List<String> problems;

    public ContentPackException(List<String> problems)
    {
        this(problems, null);
    }

    public ContentPackException(List<String> problems, Throwable cause)
    {
        super(problems == null || problems.isEmpty() ? "content pack rejected" : problems.get(0), cause);
        this.problems = problems == null ? List.of() : List.copyOf(problems);
    }

    public List<String> problems()
    {
        return problems;
    }
}
