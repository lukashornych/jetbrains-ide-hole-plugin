package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.NioFiles;
import com.intellij.terminal.JBTerminalWidget;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.content.ContentFactory;
import com.intellij.ui.content.ContentManager;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.hole.HoleListClient;
import io.github.lukashornych.hole.idea.hole.InstanceIdGenerator;
import io.github.lukashornych.hole.idea.hole.MetadataPoller;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.process.CliRunner;
import io.github.lukashornych.hole.idea.session.ClipboardSink;
import io.github.lukashornych.hole.idea.session.HoleTerminalRunner;
import io.github.lukashornych.hole.idea.session.MetadataSource;
import io.github.lukashornych.hole.idea.session.NoteOutcome;
import io.github.lukashornych.hole.idea.session.NoteReference;
import io.github.lukashornych.hole.idea.session.NoteTargets;
import io.github.lukashornych.hole.idea.session.NoteText;
import io.github.lukashornych.hole.idea.session.PasteDirectory;
import io.github.lukashornych.hole.idea.session.ProcessSignaller;
import io.github.lukashornych.hole.idea.session.SandboxSession;
import io.github.lukashornych.hole.idea.session.SandboxSessionManager;
import io.github.lukashornych.hole.idea.session.SessionServices;
import io.github.lukashornych.hole.idea.session.SessionState;
import io.github.lukashornych.hole.idea.session.StartFailureNotifier;
import io.github.lukashornych.hole.idea.testutil.FakeHole;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.plugins.terminal.JBTerminalSystemSettingsProvider;

import javax.swing.JComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * A note from the dialog's message to the program in the pty, end to end: the manager's checks, the tool window view,
 * a real terminal widget connected to a real session on the fake `hole`, and what the program read.
 */
public class NoteDeliveryTest extends BasePlatformTestCase {

    private Path temp;
    private Path project;
    private FakeHole hole;
    private MetadataPoller poller;
    private ExecutorService background;
    private SandboxSessionManager manager;
    /** The screen text of each tab's terminal. */
    private final List<Supplier<String>> screens = new CopyOnWriteArrayList<>();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        this.temp = Files.createTempDirectory("hole-note-test");
        this.hole = FakeHole.install(this.temp.resolve("fake"));
        this.hole.environment().put("FAKE_HOLE_RUNNING_AFTER", "0.3");
        this.project = Files.createDirectories(this.temp.resolve("demo")).toRealPath();
        final HoleListClient client = new HoleListClient(this.hole.executable().toString(), new CliRunner(this.hole::environment));
        this.poller = new MetadataPoller(client::listAll, Executors.newSingleThreadScheduledExecutor(), true,
            Duration.ofMillis(100), Duration.ofMillis(300));
        this.background = Executors.newCachedThreadPool();
        final HoleExecutable executable = new HoleExecutable(() -> this.hole.executable().toString(), new CliRunner(this.hole::environment));
        final SessionServices services = new SessionServices(
            new HoleTerminalRunner(), ProcessSignaller.PROCESS_GROUP, MetadataSource.of(this.poller),
            new InstanceIdGenerator()::generate, Clock.systemUTC(), this.background, PasteDirectory.disabled(), ClipboardSink.NONE
        );
        this.manager = new SandboxSessionManager(
            this.project, executable::probe, this.hole::environment, services,
            runnable -> ApplicationManager.getApplication().invokeLater(runnable, ModalityState.any()),
            new StartFailureNotifier() {
                @Override
                public void cannotStart(@NotNull HoleCapability capability) {
                    fail("cannot start: " + capability.message());
                }

                @Override
                public void environmentUnavailable(@NotNull String shell, @NotNull String reason, @NotNull Runnable retry) {
                    fail("environment unavailable: " + reason);
                }

                @Override
                public void spawnFailed(@NotNull String reason) {
                    fail("spawn failed: " + reason);
                }

                @Override
                public void restartFailed(@NotNull String reason) {
                    fail("restart failed: " + reason);
                }

                @Override
                public void resolveFailed(@NotNull String agentSpec, @NotNull String project, @NotNull String message, boolean restart) {
                    fail("resolve failed: " + message);
                }
            }
        );
        final ContentManager contents = ContentFactory.getInstance().createContentManager(true, getProject());
        Disposer.register(getTestRootDisposable(), contents);
        this.manager.attachView(new HoleToolWindowView(getProject(), contents, this.manager, TerminalTab::new));
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            for (SandboxSession session : this.manager.sessions()) {
                session.forceStop();
            }
            this.manager.dispose();
            this.poller.dispose();
            this.background.shutdownNow();
            NioFiles.deleteRecursively(this.temp);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testAnAgentThatAskedForBracketedPasteReadsTheReferenceAndTheNote() throws Exception {
        this.hole.environment().put("FAKE_HOLE_BRACKETED_PASTE", "1");
        final SandboxSession session = startRunning("aaaaaa");
        final NoteTargets.Target target = NoteTargets.of(this.manager.sessions()).get(0);
        final String message = NoteText.message(
            NoteText.references(List.of(new NoteReference(this.project.resolve("src/Main.java").toString(), 3, 7)), target.projectDirectory()),
            "Why does this\nfail?"
        );

        final CompletableFuture<NoteOutcome> outcome = sendWhenReady(session, "aaaaaa", message);

        waitOnEdt(outcome::isDone, "the paste");
        assertEquals(NoteOutcome.SENT, outcome.join());
        // cooked input: a line reaches the log with its line break, the last one with the Enter after the paste
        waitOnEdt(() -> this.hole.input().contains("fail?"), "the note in the program's input: " + this.hole.input());
        final String input = this.hole.input();
        assertTrue(input, input.contains("@src/Main.java:3-7\n"));
        assertTrue(input, input.contains("Why does this\n"));
        assertTrue(input, input.contains("\u001b[200~"));
    }

    public void testAProgramThatDidNotAskForBracketedPasteGetsNothing() throws Exception {
        final SandboxSession session = startRunning("aaaaaa");
        // the program's output up to where an agent would ask for bracketed paste is on the screen
        waitOnEdt(() -> this.screens.stream().anyMatch(screen -> screen.get().contains("Instance ID: aaaaaa")), "the instance ID on the screen");

        final CompletableFuture<NoteOutcome> outcome = this.manager.sendNote(session, "aaaaaa", "@a.md\nWhy?");

        assertEquals(NoteOutcome.NOT_READY, outcome.getNow(null));
        assertEquals("", this.hole.input());
    }

    @NotNull
    private SandboxSession startRunning(@NotNull String id) {
        final CompletableFuture<SandboxSession> future = this.manager.start(SandboxConfig.defaults(), false, id);
        waitOnEdt(future::isDone, "started " + id);
        final SandboxSession session = future.join();
        assertNotNull(session);
        waitOnEdt(() -> session.snapshot().state() == SessionState.RUNNING, "running");
        return session;
    }

    /**
     * Sends the note once the emulator, which applies the program's output on its own thread, has seen the request
     * for bracketed paste: retries while the answer is {@link NoteOutcome#NOT_READY}.
     */
    @NotNull
    private CompletableFuture<NoteOutcome> sendWhenReady(@NotNull SandboxSession session, @NotNull String id, @NotNull String message) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            final CompletableFuture<NoteOutcome> outcome = this.manager.sendNote(session, id, message);
            if (outcome.getNow(null) != NoteOutcome.NOT_READY) {
                return outcome;
            }
            waitOnEdt(() -> true, "events");
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("The emulator never applied the bracketed paste mode");
    }

    private static void waitOnEdt(@NotNull BooleanSupplier condition, @NotNull String what) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
        fail("Timed out waiting for " + what);
    }

    /**
     * A tab body with only the terminal of the session's process and its note typer, as in the sandbox tab.
     */
    private final class TerminalTab extends HoleToolWindowView.Tab {
        private final SandboxSession session;
        private NoteTyper typer;

        private TerminalTab(@NotNull SandboxSession session) {
            this.session = session;
        }

        @Override
        void connect(@NotNull Disposable parent) {
            final JBTerminalWidget widget = new JBTerminalWidget(getProject(), new JBTerminalSystemSettingsProvider(), parent);
            widget.start(this.session.createConnector());
            this.typer = new NoteTyper(widget);
            NoteDeliveryTest.this.screens.add(() -> {
                final var buffer = widget.getTerminalTextBuffer();
                buffer.lock();
                try {
                    return buffer.getScreenLines();
                } finally {
                    buffer.unlock();
                }
            });
        }

        @Override
        void reconnect() {
            fail("no restart in this test");
        }

        @Override
        void render() {
        }

        @Override
        @Nullable
        JComponent focusComponent() {
            return null;
        }

        @Override
        @NotNull
        CompletableFuture<NoteOutcome> type(@NotNull String message, @NotNull BooleanSupplier sameProcess) {
            return this.typer.type(this.session.snapshot().instanceId(), message, sameProcess);
        }

        @Override
        public void dispose() {
        }
    }
}
