package com.chemical.reaction;

/**
 * One pluggable reaction operation ({@code op} in reaction JSON). The engine
 * dispatches through {@link OperationRegistry} instead of a hard-coded switch,
 * so third-party mods can add operations such as electrolysis or extraction
 * variants without touching the engine.
 *
 * <p>The operation id is the registry key, so the interface is a plain
 * function of (engine, reaction).</p>
 */
@FunctionalInterface
public interface ReactionOperation
{
    /** Runs the operation; returns true when the reaction completed. */
    boolean run(ReactionEngine engine, Reaction reaction);
}
