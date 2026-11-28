package com.chemical.apparatus;

/**
 * Seal state of a single port or of a vessel's neck assembly.
 */
public enum SealState
{
    /** Mated pieces - gas stays inside. */
    SEALED,
    /** Nothing mounted - open to air (expected for an open vessel). */
    OPEN,
    /** Pieces do not match - the joint leaks gas. */
    LEAK
}
