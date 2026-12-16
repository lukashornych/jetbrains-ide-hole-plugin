package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.terminal.JBTerminalWidget;
import com.jediterm.terminal.TerminalMode;
import com.jediterm.terminal.TtyConnector;
import com.jediterm.terminal.model.JediTerminal;
import io.github.lukashornych.hole.idea.session.NoteOutcome;
import io.github.lukashornych.hole.idea.session.NoteText;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/**
 * Types a note into the terminal widget of one process: one bracketed paste, then Enter. Bound to a widget; a
 * restart replaces the widget and with it the typer, so a bracketed paste mode of the old process cannot survive.
 *
 * <p>Unlike the image paste, a note is never typed plain: when the program has not asked for bracketed paste (the
 * agent still starts, or the tab is not at an agent's input), the note is refused, because its line breaks would
 * arrive as Enter keys. The mode is read from jediterm's emulator, which tracks {@code CSI ? 2004 h/l} itself.</p>
 *
 * <p>The pty write blocks while the program does not read, so writes run on a pooled thread, one after the other:
 * each Enter stays behind its paste and two notes keep their order. The Enter follows {@link #ENTER_DELAY_MS} later,
 * so the agent takes the paste as a whole first, and only while the same process still runs. Neither the note nor
 * the message is logged.</p>
 */
final class NoteTyper {

    /** The pause between the paste and its Enter. */
    static final long ENTER_DELAY_MS = 50;

    private static final Logger LOG = Logger.getInstance(NoteTyper.class);

    private final JBTerminalWidget widget;
    private final Executor pooled;
    /** The last write; the next one runs after it. EDT only. */
    private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);

    NoteTyper(@NotNull JBTerminalWidget widget) {
        this(widget, task -> ApplicationManager.getApplication().executeOnPooledThread(task));
    }

    /**
     * @param pooled runs the blocking writes
     */
    NoteTyper(@NotNull JBTerminalWidget widget, @NotNull Executor pooled) {
        this.widget = widget;
        this.pooled = pooled;
    }

    /**
     * Types the message as one bracketed paste and presses Enter. Call on the EDT.
     *
     * @param instanceId  the instance ID of the session, for the log
     * @param message     the message without the paste markers
     * @param sameProcess checked before the Enter (on the pooled thread)
     * @return {@link NoteOutcome#NOT_READY} at once without a connector or without bracketed paste mode;
     * {@link NoteOutcome#SENT} once the paste was written, {@link NoteOutcome#FAILED} when the write failed
     */
    @NotNull
    CompletableFuture<NoteOutcome> type(@NotNull String instanceId, @NotNull String message, @NotNull BooleanSupplier sameProcess) {
        final TtyConnector connector = this.widget.getTtyConnector();
        if (connector == null
            || !(this.widget.getTerminal() instanceof JediTerminal terminal)
            || !terminal.isModelEnabled(TerminalMode.BracketedPasteMode)) {
            return CompletableFuture.completedFuture(NoteOutcome.NOT_READY);
        }
        final String text = NoteText.bracketed(message);
        final CompletableFuture<NoteOutcome> result = new CompletableFuture<>();
        // a failed predecessor must not cancel this write
        this.tail = this.tail.handle((ignored, error) -> (Void) null).thenRunAsync(() -> {
            try {
                write(connector, instanceId, text, sameProcess, result);
            } finally {
                result.complete(NoteOutcome.FAILED);
            }
        }, this.pooled);
        return result;
    }

    private static void write(
        @NotNull TtyConnector connector, @NotNull String instanceId, @NotNull String text, @NotNull BooleanSupplier sameProcess,
        @NotNull CompletableFuture<NoteOutcome> result
    ) {
        try {
            connector.write(text);
        } catch (Exception e) {
            LOG.info("Note of " + text.length() + " characters not typed into sandbox " + instanceId + ": " + e.getMessage());
            result.complete(NoteOutcome.FAILED);
            return;
        }
        result.complete(NoteOutcome.SENT);
        try {
            Thread.sleep(ENTER_DELAY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        try {
            if (sameProcess.getAsBoolean()) {
                connector.write("\r");
            }
        } catch (Exception e) {
            LOG.info("Enter after a note not typed into sandbox " + instanceId + ": " + e.getMessage());
        }
    }
}
