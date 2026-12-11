package com.chemical.core.reaction.sandbox;

/**
 * Bounds one enumeration run. The candidate cap is a safety valve: a large
 * inventory combined with many capability-compatible species can produce an
 * exponential number of slot assignments, so the network counts candidate
 * assignments and stops with a
 * {@link SandboxReactionNetwork.DiagnosticCode#CANDIDATE_LIMIT} diagnostic
 * instead of exhausting the server tick.
 */
public record NetworkLimits(int maxCandidates)
{
    /** Default cap for one enumeration pass. */
    public static final NetworkLimits DEFAULT = new NetworkLimits(256);

    public NetworkLimits
    {
        if (maxCandidates <= 0)
            throw new IllegalArgumentException("maxCandidates must be positive, got " + maxCandidates);
    }
}
