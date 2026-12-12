package com.chemical.core.search;

/** Outcome of one online knowledge search. */
public enum SearchStatus
{
    /** The feature or the network gate is closed; no request was made. */
    DISABLED,
    /** At least one reviewable result was returned. */
    OK,
    /** The provider was asked but returned nothing usable. */
    EMPTY,
    /** The request itself was invalid (blank/oversized query) or the provider failed. */
    ERROR
}
