package com.chemical.api;

import java.util.Objects;

/**
 * Machine-readable failure of the public API contract.
 *
 * <p>Every ownership, registration and schema check in the V17 API throws this
 * exception instead of a bare {@link IllegalArgumentException}. The
 * {@link #code() code} names the rule, {@link #field() field} names the input
 * that failed, {@link #identifier() identifier} names the offending id or
 * version, and {@link #remedy() remedy} tells the caller how to fix it. The
 * message always has the stable shape</p>
 *
 * <pre>{@code
 * [CODE] field 'identifier': reason | fix: remedy
 * }</pre>
 *
 * <p>so a launcher log line, a unit test assertion and a third-party
 * developer can all locate the same problem without reading the Chemical
 * source. Loaders add their file and array index to {@link #field()}, for
 * example {@code pack.json:devices[0].owner}.</p>
 *
 * <p>The exception is unchecked because API misuse is a programming error and
 * loaders convert it into their report instead of aborting the game. It is
 * immutable and safe to share between threads.</p>
 */
public final class ApiContractException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    /** Stable machine-readable rule that was violated. */
    public enum Code
    {
        /** A namespaced id is not exactly {@code namespace:path} or has invalid characters. */
        INVALID_ID,
        /** An owner is invalid or does not own the namespace it claims. */
        INVALID_OWNER,
        /** A version string is not {@code MAJOR.MINOR.PATCH}. */
        INVALID_VERSION,
        /** The running API cannot satisfy the required API version. */
        UNSUPPORTED_API_VERSION,
        /** A legacy content-pack schema number is unknown or newer than supported. */
        UNSUPPORTED_SCHEMA,
        /** The id is already registered; registrations never overwrite. */
        DUPLICATE_ID,
        /** The requester is not the owner of the object it tries to change or delete. */
        NOT_OWNED,
        /** The referenced id or pack has not been registered. */
        UNKNOWN_ID,
        /** An extension tried to overwrite a base-definition attribute. */
        IMMUTABLE_BASE,
        /** Two extensions (or a repeated extension) claim the same attribute key. */
        EXTENSION_CONFLICT,
        /** A second default solver was registered. */
        DUPLICATE_DEFAULT,
        /** A device/solver/substance declaration is structurally invalid. */
        INVALID_DEFINITION,
        /** A pack manifest or payload document is malformed or inconsistent. */
        INVALID_PACK,
        /** A pack file could not be read. */
        IO_FAILURE
    }

    private final Code code;
    private final String identifier;
    private final String field;
    private final String reason;
    private final String remedy;

    /**
     * Creates one contract failure.
     *
     * @param code       rule that was violated, never {@code null}
     * @param identifier offending id/version; {@code null} becomes {@code <none>}
     * @param field      input location such as {@code substance.id} or
     *                   {@code pack.json:devices[0].ports}
     * @param reason     short explanation
     * @param remedy     short, actionable fix
     */
    public ApiContractException(Code code, String identifier, String field,
                                String reason, String remedy)
    {
        super(format(Objects.requireNonNull(code, "code"), identifier, field, reason, remedy));
        this.code = code;
        this.identifier = identifier == null ? "<none>" : identifier;
        this.field = field == null ? "<unknown>" : field;
        this.reason = reason == null ? "" : reason;
        this.remedy = remedy == null ? "" : remedy;
    }

    private static String format(Code code, String identifier, String field,
                                 String reason, String remedy)
    {
        return "[" + code + "] " + (field == null ? "<unknown>" : field)
                + " '" + (identifier == null ? "<none>" : identifier) + "': "
                + (reason == null ? "" : reason)
                + " | fix: " + (remedy == null ? "" : remedy);
    }

    /** Stable rule code; switch on it in tests and tooling. */
    public Code code()
    {
        return code;
    }

    /** Offending id, version or pack name (never {@code null}). */
    public String identifier()
    {
        return identifier;
    }

    /** Input location, including file/array index when a loader raised it. */
    public String field()
    {
        return field;
    }

    /** Short explanation of what failed. */
    public String reason()
    {
        return reason;
    }

    /** Actionable fix printed after {@code | fix:}. */
    public String remedy()
    {
        return remedy;
    }
}
