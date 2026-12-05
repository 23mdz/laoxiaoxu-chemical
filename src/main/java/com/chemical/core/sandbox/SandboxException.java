package com.chemical.core.sandbox;

/**
 * Runtime failure raised by the P3.6 structure sandbox: malformed graphs,
 * unknown elements, template definitions that cannot be resolved, pattern JSON
 * errors or resource limits of the canonicalizer.
 *
 * <p>Expected chemistry events (an unbalanced product, a product valence
 * violation, an unregistered structure) are <em>not</em> exceptions: they are
 * reported as {@link Violation}s or as an unregistered {@link Product} so the
 * caller (and later the reaction engine) can log/reject data instead of
 * crashing a tick.</p>
 */
public class SandboxException extends RuntimeException
{
    public SandboxException(String message)
    {
        super(message);
    }

    public SandboxException(String message, Throwable cause)
    {
        super(message, cause);
    }
}
