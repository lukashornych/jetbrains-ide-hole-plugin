package io.github.lukashornych.hole.idea.ui;

import com.intellij.terminal.JBTerminalWidget;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jediterm.terminal.TerminalMode;
import com.jediterm.terminal.TtyConnector;
import com.jediterm.terminal.model.JediTerminal;
import io.github.lukashornych.hole.idea.session.NoteOutcome;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.plugins.terminal.JBTerminalSystemSettingsProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Typing a note into a real {@link JBTerminalWidget} whose program output is fed by hand: jediterm tracks the bracketed
 * paste mode, the typer reads it and writes through the widget's connector.
 */
public class NoteTyperTest extends BasePlatformTestCase {

    private static final String BRACKETED_PASTE_ON = "\u001b[?2004h";
    private static final String BRACKETED_PASTE_OFF = "\u001b[?2004l";

    private JBTerminalWidget widget;
    private RecordingConnector connector;
    private NoteTyper typer;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        this.widget = new JBTerminalWidget(getProject(), new JBTerminalSystemSettingsProvider(), getTestRootDisposable());
        this.connector = new RecordingConnector();
        this.widget.start(this.connector);
        assertTrue("the emulator did not start", this.connector.reading.await(20, TimeUnit.SECONDS));
        this.typer = new NoteTyper(this.widget);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            if (this.connector != null) {
                this.connector.release();
                this.connector.close();
            }
        } finally {
            super.tearDown();
        }
    }

    public void testTheNoteIsOneBracketedPasteFollowedByEnter() {
        output(BRACKETED_PASTE_ON);

        final CompletableFuture<NoteOutcome> outcome = typeWhenReady("@a.md:3\nWhy?", () -> true);

        waitOnEdt(outcome::isDone, "the paste");
        assertEquals(NoteOutcome.SENT, outcome.join());
        waitOnEdt(() -> this.connector.written().endsWith("\r"), "the Enter");
        assertEquals("\u001b[200~@a.md:3\nWhy?\u001b[201~\r", this.connector.written());
    }

    public void testWithoutBracketedPasteModeNothingIsTyped() {
        output(BRACKETED_PASTE_ON);
        waitOnEdt(() -> bracketedPaste(true), "the mode on");
        output(BRACKETED_PASTE_OFF);
        waitOnEdt(() -> bracketedPaste(false), "the mode off");

        final CompletableFuture<NoteOutcome> outcome = this.typer.type("test-id", "x", () -> true);

        // refused at once: nothing was handed to the writer
        assertEquals(NoteOutcome.NOT_READY, outcome.getNow(null));
        assertEquals("", this.connector.written());
    }

    public void testTheModeIsNeverAssumed() {
        // the program has not asked for bracketed paste yet (an agent that still starts)
        assertEquals(NoteOutcome.NOT_READY, this.typer.type("test-id", "x", () -> true).getNow(null));
    }

    public void testNoEnterWhenTheProcessChangedMeanwhile() {
        output(BRACKETED_PASTE_ON);

        final CompletableFuture<NoteOutcome> outcome = typeWhenReady("x", () -> false);
        // the writes are serial: once the next note's Enter is written, the first one's Enter was decided
        final CompletableFuture<NoteOutcome> next = this.typer.type("test-id", "y", () -> true);

        waitOnEdt(() -> outcome.isDone() && next.isDone() && this.connector.written().endsWith("\r"), "the next note");
        assertEquals("\u001b[200~x\u001b[201~\u001b[200~y\u001b[201~\r", this.connector.written());
    }

    public void testAFailingWriteIsReported() {
        output(BRACKETED_PASTE_ON);
        this.connector.failure = new IOException("the process is gone");

        final CompletableFuture<NoteOutcome> outcome = typeWhenReady("x", () -> true);

        waitOnEdt(outcome::isDone, "the failure");
        assertEquals(NoteOutcome.FAILED, outcome.join());
    }

    public void testTwoNotesKeepTheirOrderAndEachEnterFollowsItsPaste() {
        output(BRACKETED_PASTE_ON);

        final CompletableFuture<NoteOutcome> first = typeWhenReady("one", () -> true);
        final CompletableFuture<NoteOutcome> second = this.typer.type("test-id", "two", () -> true);

        waitOnEdt(() -> first.isDone() && second.isDone() && this.connector.written().endsWith("two\u001b[201~\r"), "both");
        assertEquals("\u001b[200~one\u001b[201~\r\u001b[200~two\u001b[201~\r", this.connector.written());
    }

    public void testAProgramThatDoesNotReadLeavesTheSendPending() {
        output(BRACKETED_PASTE_ON);
        this.connector.block = new CountDownLatch(1);

        final CompletableFuture<NoteOutcome> outcome = typeWhenReady("x", () -> true);

        waitOnEdt(() -> this.connector.writing.getCount() == 0, "the write");
        assertFalse("the write blocks", outcome.isDone());
        this.connector.release();
        waitOnEdt(outcome::isDone, "the paste once the program reads");
        assertEquals(NoteOutcome.SENT, outcome.join());
    }

    /**
     * Feeds program output; the emulator applies it on its own thread.
     */
    private void output(@NotNull String text) {
        this.connector.output.add(text);
    }

    /**
     * Types the note once the emulator has applied the program's request for bracketed paste: retries while the typer
     * answers {@link NoteOutcome#NOT_READY}.
     */
    @NotNull
    private CompletableFuture<NoteOutcome> typeWhenReady(@NotNull String message, @NotNull BooleanSupplier sameProcess) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            final CompletableFuture<NoteOutcome> outcome = this.typer.type("test-id", message, sameProcess);
            if (outcome.getNow(null) != NoteOutcome.NOT_READY) {
                return outcome;
            }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            sleep();
        }
        throw new AssertionError("The emulator never applied the bracketed paste mode");
    }

    private boolean bracketedPaste(boolean on) {
        return this.widget.getTerminal() instanceof JediTerminal terminal && terminal.isModelEnabled(TerminalMode.BracketedPasteMode) == on;
    }

    private void waitOnEdt(@NotNull BooleanSupplier condition, @NotNull String what) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            if (condition.getAsBoolean()) {
                return;
            }
            sleep();
        }
        fail("Timed out waiting for " + what);
    }

    private static void sleep() {
        try {
            Thread.sleep(20);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /**
     * A pty stand-in: serves queued program output and records what is written; a write may fail or block.
     */
    private static final class RecordingConnector implements TtyConnector {

        private static final String CLOSED = "";

        final BlockingQueue<String> output = new LinkedBlockingQueue<>();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch writing = new CountDownLatch(1);
        private final StringBuilder written = new StringBuilder();
        private volatile boolean connected = true;
        volatile IOException failure;
        volatile CountDownLatch block;

        @Override
        public int read(char[] buf, int offset, int length) {
            this.reading.countDown();
            final String next;
            try {
                next = this.output.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return -1;
            }
            if (!this.connected) {
                return -1;
            }
            next.getChars(0, next.length(), buf, offset);
            return next.length();
        }

        @Override
        public void write(byte[] bytes) throws IOException {
            write(new String(bytes, StandardCharsets.UTF_8));
        }

        @Override
        public void write(String string) throws IOException {
            this.writing.countDown();
            final CountDownLatch latch = this.block;
            if (latch != null) {
                try {
                    latch.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (this.failure != null) {
                throw this.failure;
            }
            synchronized (this) {
                this.written.append(string);
            }
        }

        synchronized String written() {
            return this.written.toString();
        }

        void release() {
            final CountDownLatch latch = this.block;
            if (latch != null) {
                latch.countDown();
            }
        }

        @Override
        public boolean isConnected() {
            return this.connected;
        }

        @Override
        public int waitFor() {
            return 0;
        }

        @Override
        public boolean ready() {
            return !this.output.isEmpty();
        }

        @Override
        public String getName() {
            return "test";
        }

        @Override
        public void close() {
            this.connected = false;
            this.output.add(CLOSED);
        }
    }
}
