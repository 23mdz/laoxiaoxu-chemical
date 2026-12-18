package com.chemical.api;

/**
 * Owned content identity: {@code namespace:path}.
 *
 * <p>The namespace is the Forge mod id of the registrant and must match
 * {@code [a-z][a-z0-9_]{1,63}}; the path is lower-case and must match
 * {@code [a-z0-9][a-z0-9_./-]{0,127}}. The canonical form is
 * {@code namespace:path} with exactly one colon and no whitespace. Uppercase,
 * spaces, a missing colon, a second colon and empty segments are rejected with
 * {@link ApiContractException} code {@code INVALID_ID}.</p>
 *
 * <p>Built-in Chemical content still carries legacy un-namespaced ids
 * ({@code water}); the V17 ownership registry only accepts namespaced ids and
 * documents that built-ins belong to the reserved {@code chemical} namespace.
 * A data pack or mod that owns {@code examplepack} may only register
 * {@code examplepack:*}; ownership is checked on registration and again when
 * the base definition is changed or deleted.</p>
 *
 * @param namespace lower-case owner/mod namespace
 * @param path      lower-case content path inside that namespace
 */
public record NamespacedId(String namespace, String path) implements Comparable<NamespacedId>
{
    /** Validates both segments; see the class comment for the exact grammar. */
    public NamespacedId
    {
        if (namespace == null || !ApiChecks.isOwner(namespace))
            throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                    namespace, "namespace",
                    "namespace must match [a-z][a-z0-9_]{1,63} (a Forge mod id)",
                    "use the mod id that owns the content, e.g. 'examplepack'");
        if (path == null || path.isEmpty())
            throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                    path, "path", "path must not be empty",
                    "use a lower-case path such as 'demo_coolant'");
        if (!path.matches("[a-z0-9][a-z0-9_./-]{0,127}"))
            throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                    path, "path",
                    "path must match [a-z0-9][a-z0-9_./-]{0,127}",
                    "use a lower-case path such as 'demo_coolant'");
    }

    /**
     * Parses {@code namespace:path}.
     *
     * @param text raw id, never {@code null}
     * @return the validated id
     * @throws ApiContractException code {@code INVALID_ID} for a malformed id
     */
    public static NamespacedId parse(String text)
    {
        if (text == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                    "<null>", "id", "id must not be null",
                    "use namespace:path, e.g. 'examplepack:demo_coolant'");
        int colon = text.indexOf(':');
        if (colon <= 0 || colon != text.lastIndexOf(':') || colon == text.length() - 1)
            throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                    text, "id", "id must be exactly 'namespace:path'",
                    "use namespace:path with exactly one colon, e.g. 'examplepack:demo_coolant'");
        return new NamespacedId(text.substring(0, colon), text.substring(colon + 1));
    }

    /** True when {@code owner} is the namespace of this id. */
    public boolean ownedBy(String owner)
    {
        return namespace.equals(owner);
    }

    /**
     * True when {@code namespace} is a valid owner/mod id shape
     * ({@code [a-z][a-z0-9_]{1,63}}). Useful for validating a declared owner
     * before an id is available.
     */
    public static boolean isValidNamespace(String namespace)
    {
        return ApiChecks.isOwner(namespace);
    }

    @Override
    public String toString()
    {
        return namespace + ":" + path;
    }

    @Override
    public int compareTo(NamespacedId other)
    {
        return toString().compareTo(other.toString());
    }
}
