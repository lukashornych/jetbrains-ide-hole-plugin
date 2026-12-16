package io.github.lukashornych.hole.idea.session;

/**
 * What became of a note typed into an agent's tab.
 */
public enum NoteOutcome {
    /** The terminal took the bracketed paste. */
    SENT,
    /** The tab ended or restarted (another instance ID), or it is not a running agent. */
    NOT_RUNNING,
    /** The program in the tab has not asked for bracketed paste: the agent still starts, or is not at its input. */
    NOT_READY,
    /** The pty refused the write: the process is gone. */
    FAILED
}
