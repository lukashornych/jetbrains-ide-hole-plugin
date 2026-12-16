package io.github.lukashornych.hole.idea.session;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * The tabs that show sessions: the Hole tool window in the IDE, a recording fake in tests. All methods are called on
 * the UI thread of {@link SandboxSessionManager} (the EDT in the IDE).
 */
public interface SessionView {

    /**
     * Shows a new tab for the session, connected to its current process.
     */
    void add(@NotNull SandboxSession session);

    /**
     * The session's state, metadata or title changed; refresh its tab.
     */
    void update(@NotNull SandboxSession session);

    /**
     * The session replaced its process (retry with a new instance ID, or a restart); connect the terminal to the new
     * process.
     */
    void processRestarted(@NotNull SandboxSession session);

    /**
     * Selects the session's tab. The view reports the change back through
     * {@link SandboxSessionManager#selected(SandboxSession)}.
     */
    void select(@NotNull SandboxSession session);

    /**
     * Removes the session's tab and disposes its terminal.
     */
    void remove(@NotNull SandboxSession session);

    /**
     * Types a note into the session's terminal as one bracketed paste and presses Enter after it. Refuses with
     * {@link NoteOutcome#NOT_READY} when the session has no tab or its program has not asked for bracketed paste.
     *
     * @param message     the message without the bracketed paste markers
     * @param sameProcess checked before the Enter: the Enter goes only to the process the paste went to. Unlike the
     *                    rest of this interface it is called off the UI thread (on the thread that writes to the pty),
     *                    so it must be thread-safe
     * @return completes with {@link NoteOutcome#SENT} once the terminal took the paste (it blocks while the program
     * does not read), {@link NoteOutcome#FAILED} when the pty refused it
     */
    @NotNull
    CompletableFuture<NoteOutcome> type(@NotNull SandboxSession session, @NotNull String message, @NotNull BooleanSupplier sameProcess);
}
