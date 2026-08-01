package com.dino.exec;

/**
 * Result of one tick of a {@link MovementExecutor}.
 *
 * <p>Each call to {@link MovementExecutor#onTick} returns one of these values
 * to tell the {@link PathExecutor} orchestrator what to do next.
 *
 * <p>The executor MUST set {@link MovementExecutor#lastFrame} to a complete
 * {@link InputFrame} before returning any value — even on error.  This is the
 * atomic-per-tick invariant that prevents control gaps.
 */
public enum TickResult {

    /** Keep ticking this same move next client tick. */
    CONTINUE,

    /** Move has reached its exit; advance to the next move in the path. */
    COMPLETE,

    /**
     * Unrecoverable failure — the bot cannot complete this move.
     * PathExecutor will add the move to the avoid-edge blacklist and
     * trigger a replan from the current position.
     */
    ERROR_CANCEL,

    /**
     * Fatal failure — abort the entire path.
     * PathExecutor will release all controls and signal the listener.
     */
    ERROR_ABORT;

    /**
     * Returns {@code true} for any of the error variants.
     */
    public boolean isError() {
        return this == ERROR_CANCEL || this == ERROR_ABORT;
    }
}
