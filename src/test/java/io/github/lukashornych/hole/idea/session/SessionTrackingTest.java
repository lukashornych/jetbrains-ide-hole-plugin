package io.github.lukashornych.hole.idea.session;

import io.github.lukashornych.hole.idea.agent.AgentHome;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.hole.HoleListClient;
import io.github.lukashornych.hole.idea.hole.MetadataPoller;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.process.CliRunner;
import io.github.lukashornych.hole.idea.testutil.FakeHole;
import io.github.lukashornych.hole.idea.testutil.MutableClock;
import io.github.lukashornych.hole.idea.testutil.TerminalDrain;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.lukashornych.hole.idea.testutil.Waiting.waitUntil;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Session tracking of a {@link SandboxSession} against the fake `hole` in a real pty: the hook folder of each attempt,
 * the session it reports, and the session a restart, a relaunch or the duplicate-ID retry resumes. The fake writes
 * the hook's event into the mounted folder (`FAKE_HOLE_SESSION_EVENT`); the transcripts are synthetic.
 */
class SessionTrackingTest {

    private static final String S1 = "6f1c2d3e-4a5b-4c6d-8e7f-000000000001";
    private static final String S2 = "6f1c2d3e-4a5b-4c6d-8e7f-000000000002";
    private static final String UNKNOWN = "6f1c2d3e-4a5b-4c6d-8e7f-0000000000ff";

    @TempDir
    Path temp;

    private FakeHole hole;
    private Path project;
    private Path hooksRoot;
    private AgentHome home;
    private MetadataPoller poller;
    private ScheduledExecutorService pollerExecutor;
    private ExecutorService background;
    private MutableClock clock;
    private final Deque<String> nextIds = new ArrayDeque<>();
    private final List<SandboxSession> started = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        this.hole = FakeHole.install(this.temp.resolve("fake"));
        this.hole.environment().put("FAKE_HOLE_RUNNING_AFTER", "0.3");
        // a missing hook folder fails the start: the folder exists when `hole start` runs
        this.hole.environment().put("FAKE_HOLE_REQUIRE_LIBRARIES", "1");
        this.project = Files.createDirectories(this.temp.resolve("demo")).toRealPath();
        this.hooksRoot = this.temp.resolve("hooks");
        this.home = new AgentHome(AgentKind.CLAUDE, Files.createDirectories(this.temp.resolve("claude/projects")), null);
        transcript(S1);
        transcript(S2);
        final HoleListClient client = new HoleListClient(this.hole.executable().toString(), new CliRunner(this.hole::environment));
        this.pollerExecutor = Executors.newSingleThreadScheduledExecutor();
        this.poller = new MetadataPoller(client::listAll, this.pollerExecutor, true, Duration.ofMillis(100), Duration.ofMillis(300));
        this.background = Executors.newCachedThreadPool();
        this.clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        for (SandboxSession session : this.started) {
            session.forceStop();
        }
        this.poller.dispose();
        this.background.shutdownNow();
        assertTrue(this.pollerExecutor.awaitTermination(20, TimeUnit.SECONDS), "poller stopped");
        assertTrue(this.background.awaitTermination(20, TimeUnit.SECONDS), "background stopped");
        for (SandboxSession session : this.started) {
            final com.pty4j.PtyProcess process = session.process();
            if (process != null) {
                assertTrue(process.waitFor(20, TimeUnit.SECONDS), "hole start ended");
            }
        }
    }

    @Test
    void hookFolderIsMountedForTheAttemptAndDeletedAfterTheExit() {
        this.hole.environment().put("FAKE_HOLE_SESSION_EVENT", event(S2, "startup"));
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.newSession(), this.hole.environment()), "aaaaaa", recorder);
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");

        final Path folder = this.hooksRoot.resolve("aaaaaa");
        assertTrue(Files.isRegularFile(folder.resolve("claude-settings.json")));
        assertEquals(List.of("start claude . --library " + folder + ":/tmp/hole-idea-session:rw --instance-id aaaaaa"
            + " -- --settings /tmp/hole-idea-session/claude-settings.json"), startCalls());
        assertEquals(S2, session.currentAgentSessionId(), "the session the hook reported");

        session.requestClose();
        waitUntil(() -> session.snapshot().state() == SessionState.CLOSED, "closed");
        waitUntil(() -> !Files.exists(folder), "hook folder deleted");
        assertNull(session.currentAgentSessionId());
    }

    @Test
    void sessionChosenAtTheStartIsResumed() {
        final SandboxSession session = start(launch(ResumePolicy.resume(S1), this.hole.environment()), "aaaaaa", new Recorder());
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");
        assertTrue(startCalls().get(0).endsWith(" -- --settings /tmp/hole-idea-session/claude-settings.json --resume " + S1), startCalls().toString());
        assertEquals(S1, session.currentAgentSessionId(), "no event yet: the resumed session");
    }

    @Test
    void restartContinuesTheSessionTheHookReported() {
        this.nextIds.add("bbbbbb");
        this.hole.environment().put("FAKE_HOLE_SESSION_EVENT", event(S2, "clear"));
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.resume(S1), this.hole.environment()), "aaaaaa", recorder);
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");

        assertTrue(session.restart(launch(ResumePolicy.continueCurrent(), withoutKey("FAKE_HOLE_SESSION_EVENT"))));
        waitUntil(() -> recorder.restarts.get() == 1 && session.snapshot().state() == SessionState.RUNNING, "restarted");

        assertTrue(startCalls().get(1).endsWith("--resume " + S2), "the post-/clear session: " + startCalls());
        assertFalse(Files.exists(this.hooksRoot.resolve("aaaaaa")), "the old attempt's folder is gone");
        assertTrue(Files.isDirectory(this.hooksRoot.resolve("bbbbbb")));
    }

    @Test
    void withoutAnEventTheResumedSessionIsCarriedAgain() {
        // Codex reports a resumed session only with the first prompt: a restart before it keeps the session
        this.nextIds.add("bbbbbb");
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.resume(S1), this.hole.environment()), "aaaaaa", recorder);
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");

        assertTrue(session.restart(launch(ResumePolicy.continueCurrent(), this.hole.environment())));
        waitUntil(() -> recorder.restarts.get() == 1 && session.snapshot().state() == SessionState.RUNNING, "restarted");
        assertTrue(startCalls().get(1).endsWith("--resume " + S1), startCalls().toString());
    }

    @Test
    void newSessionWithoutAnEventRestartsNew() {
        this.nextIds.add("bbbbbb");
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.newSession(), this.hole.environment()), "aaaaaa", recorder);
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");

        assertTrue(session.restart(launch(ResumePolicy.continueCurrent(), this.hole.environment())));
        waitUntil(() -> recorder.restarts.get() == 1 && session.snapshot().state() == SessionState.RUNNING, "restarted");
        assertFalse(startCalls().get(1).contains("--resume"), startCalls().toString());
    }

    @Test
    void sessionWithoutAConversationIsNotResumed() {
        this.nextIds.add("bbbbbb");
        this.hole.environment().put("FAKE_HOLE_SESSION_EVENT", event(UNKNOWN, "startup"));
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.newSession(), this.hole.environment()), "aaaaaa", recorder);
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");

        assertTrue(session.restart(launch(ResumePolicy.continueCurrent(), withoutKey("FAKE_HOLE_SESSION_EVENT"))));
        waitUntil(() -> recorder.restarts.get() == 1 && session.snapshot().state() == SessionState.RUNNING, "restarted");
        assertFalse(startCalls().get(1).contains("--resume"), "no transcript, no resume: " + startCalls());
    }

    @Test
    void resumedRunThatExitsNonZeroByItselfMakesTheNextRestartNew() {
        this.nextIds.add("bbbbbb");
        this.hole.environment().put("FAKE_HOLE_START_EXIT", "1");
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.resume(S1), this.hole.environment()), "aaaaaa", recorder);
        waitUntil(() -> session.snapshot().state() == SessionState.EXITED, "exited");

        assertTrue(session.relaunch(launch(ResumePolicy.continueCurrent(), withoutKey("FAKE_HOLE_START_EXIT"))));
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "relaunched");
        assertFalse(startCalls().get(1).contains("--resume"), "no second failed resume: " + startCalls());
    }

    @Test
    void resumedRunWhoseHookReportedKeepsItsSessionAfterACrash() {
        this.nextIds.add("bbbbbb");
        this.hole.environment().put("FAKE_HOLE_SESSION_EVENT", event(S1, "resume"));
        this.hole.environment().put("FAKE_HOLE_START_EXIT", "137");
        final SandboxSession session = start(launch(ResumePolicy.resume(S1), this.hole.environment()), "aaaaaa", new Recorder());
        waitUntil(() -> session.snapshot().state() == SessionState.EXITED, "exited");

        final Map<String, String> environment = new HashMap<>(this.hole.environment());
        environment.remove("FAKE_HOLE_START_EXIT");
        environment.remove("FAKE_HOLE_SESSION_EVENT");
        assertTrue(session.relaunch(launch(ResumePolicy.continueCurrent(), environment)));
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "relaunched");
        assertTrue(startCalls().get(1).endsWith("--resume " + S1), "the resume had worked: " + startCalls());
    }

    @Test
    void relaunchOfAnExitedTabContinuesTheSessionReadBeforeItsFolderWasDeleted() {
        this.nextIds.add("bbbbbb");
        this.hole.environment().put("FAKE_HOLE_SESSION_EVENT", event(S2, "startup"));
        this.hole.environment().put("FAKE_HOLE_START_EXIT", "1");
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.newSession(), this.hole.environment()), "aaaaaa", recorder);
        waitUntil(() -> session.snapshot().state() == SessionState.EXITED, "exited");
        waitUntil(() -> !Files.exists(this.hooksRoot.resolve("aaaaaa")), "the folder is gone");

        final Map<String, String> environment = new HashMap<>(this.hole.environment());
        environment.remove("FAKE_HOLE_START_EXIT");
        environment.remove("FAKE_HOLE_SESSION_EVENT");
        assertTrue(session.relaunch(launch(ResumePolicy.continueCurrent(), environment)));
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "relaunched");
        assertTrue(startCalls().get(1).endsWith("--resume " + S2), "a new session that failed is not a failed resume: " + startCalls());
    }

    @Test
    void duplicateIdRetryKeepsTheSessionAndGetsANewFolder() {
        this.hole.putInstance("aaaaaa", "running");
        this.nextIds.add("bbbbbb");
        final Recorder recorder = new Recorder();
        final SandboxSession session = start(launch(ResumePolicy.resume(S1), this.hole.environment()), "aaaaaa", recorder);

        waitUntil(() -> recorder.restarts.get() == 1 && session.snapshot().state() == SessionState.RUNNING, "retry runs");
        assertEquals(2, startCalls().size());
        assertTrue(startCalls().get(1).contains("--library " + this.hooksRoot.resolve("bbbbbb") + ":/tmp/hole-idea-session:rw"));
        assertTrue(startCalls().get(1).endsWith("--resume " + S1), startCalls().toString());
        assertFalse(Files.exists(this.hooksRoot.resolve("aaaaaa")), "the rejected attempt's folder is gone");
    }

    @Test
    void debugShellHasNoHook() {
        final SandboxSession.Launch launch = new SandboxSession.Launch(SandboxConfig.defaults(), true, this.hole.executable(),
            this.project, this.project, this.hole.environment(), tracking(ResumePolicy.resume(S1)));
        final SandboxSession session = start(launch, "aaaaaa", new Recorder());
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");
        assertEquals(List.of("start claude . -d --instance-id aaaaaa"), startCalls());
        assertFalse(launch.tracksSession());
        assertFalse(Files.exists(this.hooksRoot.resolve("aaaaaa")));
    }

    @NotNull
    private SessionTracking tracking(@NotNull ResumePolicy policy) {
        return new SessionTracking(AgentKind.CLAUDE, this.home, policy);
    }

    @NotNull
    private SandboxSession.Launch launch(@NotNull ResumePolicy policy, @NotNull Map<String, String> environment) {
        return new SandboxSession.Launch(SandboxConfig.defaults().withImagePaste(false), false, this.hole.executable(),
            this.project, this.project, environment, tracking(policy));
    }

    @NotNull
    private Map<String, String> withoutKey(@NotNull String key) {
        final Map<String, String> copy = new HashMap<>(this.hole.environment());
        copy.remove(key);
        return copy;
    }

    @NotNull
    private static String event(@NotNull String sessionId, @NotNull String source) {
        return "{\"session_id\":\"" + sessionId + "\",\"hook_event_name\":\"SessionStart\",\"source\":\"" + source + "\"}";
    }

    private void transcript(@NotNull String sessionId) throws IOException {
        final Path folder = Files.createDirectories(this.home.sessions().resolve(this.project.toString().replaceAll("[^a-zA-Z0-9]", "-")));
        Files.writeString(folder.resolve(sessionId + ".jsonl"),
            "{\"type\":\"user\",\"cwd\":\"" + this.project + "\",\"message\":{\"role\":\"user\",\"content\":\"Fix the build\"}}\n");
    }

    @NotNull
    private List<String> startCalls() {
        return this.hole.calls().stream().filter(call -> call.startsWith("start ")).toList();
    }

    @NotNull
    private SandboxSession start(@NotNull SandboxSession.Launch launch, @NotNull String id, @NotNull Recorder recorder) {
        final SessionServices services = new SessionServices(
            new HoleTerminalRunner(), ProcessSignaller.PROCESS_GROUP, MetadataSource.of(this.poller),
            () -> this.nextIds.isEmpty() ? "zzzzzz" : this.nextIds.poll(), this.clock, this.background,
            PasteDirectory.disabled(), ClipboardSink.NONE, new SessionHookFolder(this.hooksRoot, this.clock)
        );
        final SandboxSession session = new SandboxSession(launch, id, services, recorder);
        try {
            session.start();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        TerminalDrain.start(session.createConnector());
        this.started.add(session);
        return session;
    }

    private static final class Recorder implements SandboxSession.Listener {
        final AtomicInteger restarts = new AtomicInteger();

        @Override
        public void sessionChanged(@NotNull SandboxSession session) {
        }

        @Override
        public void processRestarted(@NotNull SandboxSession session) {
            TerminalDrain.start(session.createConnector());
            this.restarts.incrementAndGet();
        }
    }
}
