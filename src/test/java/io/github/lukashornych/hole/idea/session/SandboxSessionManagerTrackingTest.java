package io.github.lukashornych.hole.idea.session;

import com.pty4j.PtyProcess;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.agent.AgentSessionSummary;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.hole.HoleListClient;
import io.github.lukashornych.hole.idea.hole.InstanceIdGenerator;
import io.github.lukashornych.hole.idea.hole.MetadataPoller;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.process.CliRunner;
import io.github.lukashornych.hole.idea.testutil.FakeHole;
import io.github.lukashornych.hole.idea.testutil.TerminalDrain;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static io.github.lukashornych.hole.idea.testutil.Waiting.waitUntil;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * `hole settings resolve` and session tracking in the manager's starts and restarts, with the fake `hole` (version
 * 2.8.0 unless a test says otherwise) and scripted answers to the consent dialog and the session popup.
 */
class SandboxSessionManagerTrackingTest {

    private static final String S1 = "6f1c2d3e-4a5b-4c6d-8e7f-000000000001";
    private static final String S2 = "6f1c2d3e-4a5b-4c6d-8e7f-000000000002";

    @TempDir
    Path temp;

    private FakeHole hole;
    private Path project;
    private Path transcripts;
    private MetadataPoller poller;
    private ScheduledExecutorService pollerExecutor;
    private ExecutorService background;
    private ExecutorService ui;
    private SandboxSessionManager manager;
    private final List<String> notifications = new CopyOnWriteArrayList<>();
    private final TrackingServices.InMemoryPreferences preferences = new TrackingServices.InMemoryPreferences();
    private final Deque<TrackingServices.ConsentAnswer> consentAnswers = new ArrayDeque<>();
    private final AtomicInteger consentQuestions = new AtomicInteger();
    private volatile Function<List<AgentSessionSummary>, TrackingServices.Choice> chooser = sessions -> TrackingServices.Choice.newSession();
    private final List<List<String>> offered = new CopyOnWriteArrayList<>();
    private final List<Set<String>> openElsewhere = new CopyOnWriteArrayList<>();
    private volatile Runnable whileAsking = () -> { };
    /** The last probe found a Hole with `settings resolve`: the session question opens before anything is read. */
    private volatile boolean resolveLikely;
    /** What the user chose while the sessions were loading, {@code null} for nothing. */
    private volatile TrackingServices.Choice earlyAnswer;
    private final List<String> questionEvents = new CopyOnWriteArrayList<>();
    private final List<TerminalDrain> terminals = new CopyOnWriteArrayList<>();
    /** Every `hole start` of the test, restarts included. */
    private final List<PtyProcess> processes = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        this.hole = FakeHole.install(this.temp.resolve("fake"));
        this.hole.environment().put("FAKE_HOLE_RUNNING_AFTER", "0.3");
        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.8.0");
        this.project = Files.createDirectories(this.temp.resolve("demo")).toRealPath();
        final Path home = Path.of(this.hole.environment().get("HOME"));
        this.transcripts = Files.createDirectories(home.resolve(".claude/projects").resolve(this.project.toString().replaceAll("[^a-zA-Z0-9]", "-")));
        resolveTo("{\"files\": {\"include\": {\"~/.claude\": \"~/.claude\"}}}");

        final HoleListClient client = new HoleListClient(this.hole.executable().toString(), new CliRunner(this.hole::environment));
        this.pollerExecutor = Executors.newSingleThreadScheduledExecutor();
        this.poller = new MetadataPoller(client::listAll, this.pollerExecutor, true,
            Duration.ofMillis(100), Duration.ofMillis(300));
        this.background = Executors.newCachedThreadPool();
        this.ui = Executors.newSingleThreadExecutor();
        final SessionServices services = new SessionServices(
            new HoleTerminalRunner(), ProcessSignaller.PROCESS_GROUP, MetadataSource.of(this.poller),
            new InstanceIdGenerator()::generate, Clock.systemUTC(), this.background, PasteDirectory.disabled(), ClipboardSink.NONE,
            new SessionHookFolder(this.temp.resolve("hooks"), Clock.systemUTC())
        );
        final HoleExecutable executable = new HoleExecutable(() -> this.hole.executable().toString(), new CliRunner(this.hole::environment));
        final TrackingServices tracking = new TrackingServices(
            TrackingServices.SettingsResolver.CLI,
            this.preferences,
            kind -> {
                this.consentQuestions.incrementAndGet();
                this.whileAsking.run();
                return this.consentAnswers.isEmpty() ? TrackingServices.ConsentAnswer.CLOSED : this.consentAnswers.poll();
            },
            (agentSpec, folder) -> {
                this.questionEvents.add("open");
                final TrackingServices.SessionQuestion inner = TrackingServices.SessionChooser.answering((spec, f, sessions, open) -> {
                    this.offered.add(sessions.stream().map(AgentSessionSummary::id).toList());
                    this.openElsewhere.add(open);
                    this.whileAsking.run();
                    return this.chooser.apply(sessions);
                }).open(agentSpec, folder);
                return new TrackingServices.SessionQuestion() {
                    @Override
                    public void offer(@NotNull List<AgentSessionSummary> sessions, @NotNull Set<String> open) {
                        SandboxSessionManagerTrackingTest.this.questionEvents.add("offer");
                        inner.offer(sessions, open);
                    }

                    @Override
                    public void dismiss() {
                        SandboxSessionManagerTrackingTest.this.questionEvents.add("dismiss");
                    }

                    @Override
                    public TrackingServices.Choice answered() {
                        final TrackingServices.Choice early = SandboxSessionManagerTrackingTest.this.earlyAnswer;
                        return early != null ? early : inner.answered();
                    }

                    @NotNull
                    @Override
                    public TrackingServices.Choice await() {
                        final TrackingServices.Choice early = SandboxSessionManagerTrackingTest.this.earlyAnswer;
                        return early != null ? early : inner.await();
                    }
                };
            },
            () -> this.resolveLikely
        );
        this.manager = new SandboxSessionManager(this.project, executable::probe, () -> Map.copyOf(this.hole.environment()),
            services, this.ui, new Notifier(), tracking);
        this.ui.submit(() -> this.manager.attachView(new View())).get(20, TimeUnit.SECONDS);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (SandboxSession session : this.manager.sessions()) {
            session.forceStop();
        }
        this.poller.dispose();
        this.background.shutdownNow();
        try {
            // nothing may write into the temporary directory while JUnit deletes it: a `hole list` of the poller, a
            // `hole start` still tearing down (its pty reaper thread also ends only with it)
            assertTrue(this.pollerExecutor.awaitTermination(20, TimeUnit.SECONDS), "poller stopped");
            assertTrue(this.background.awaitTermination(20, TimeUnit.SECONDS), "background stopped");
            for (PtyProcess process : this.processes) {
                assertTrue(process.waitFor(20, TimeUnit.SECONDS), "hole start ended");
            }
        } finally {
            this.ui.shutdownNow();
        }
    }

    @Test
    void failingResolveOpensNoTabAndShowsHolesMessage() throws Exception {
        this.hole.environment().put("FAKE_HOLE_RESOLVE_EXIT", "1");
        this.hole.environment().put("FAKE_HOLE_RESOLVE_MESSAGE", "unknown profile 'nope'");

        assertNull(start(SandboxConfig.defaults().withProfile("nope"), false));

        assertEquals(List.of("resolveFailed claude:nope in demo: unknown profile 'nope'"), this.notifications);
        assertEquals(List.of(), startCalls(), "no tab, no sandbox");
    }

    @Test
    void debugStartIsResolvedToo() throws Exception {
        this.hole.environment().put("FAKE_HOLE_RESOLVE_EXIT", "1");
        assertNull(start(SandboxConfig.defaults(), true));
        assertEquals(1, this.notifications.size());
    }

    @Test
    void olderHoleIsNeverAskedToResolve() throws Exception {
        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.7.0");
        assertNotNull(start(SandboxConfig.defaults(), false));
        assertFalse(this.hole.calls().stream().anyMatch(call -> call.startsWith("settings resolve")), this.hole.calls().toString());
        assertEquals(0, this.consentQuestions.get());
        assertFalse(startCalls().get(0).contains("hole-idea-session"));
    }

    @Test
    void claudeGetsTheBuiltinVariableWithAHoleThatHasEnvAlsoOnRestartAndInTheDebugShell() throws Exception {
        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.9.0");
        final SandboxSession session = start(SandboxConfig.defaults(), false);
        assertNotNull(session);
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");
        assertTrue(this.manager.restart(session, null).get(20, TimeUnit.SECONDS));
        waitUntil(() -> startCalls().size() == 2, "restarted");
        assertNotNull(start(SandboxConfig.defaults(), true));

        assertEquals(3, startCalls().size());
        for (String call : startCalls()) {
            assertTrue(call.contains(" --env CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1 --instance-id "), call);
        }
    }

    @Test
    void olderHoleGetsNoEnv() throws Exception {
        assertNotNull(start(SandboxConfig.defaults(), false));
        assertFalse(startCalls().get(0).contains("--env"), startCalls().toString());
    }

    @Test
    void builtinVariableIsLeftOutForAnotherAgentOrWhenTheSettingsDefineIt() throws Exception {
        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.9.0");
        assertNotNull(start(SandboxConfig.defaults().withAgent("codex"), false));
        resolveTo("{\"environment\": {\"CLAUDE_CODE_DISABLE_MOUSE_CLICKS\": \"0\"}}");
        assertNotNull(start(SandboxConfig.defaults(), false));

        assertEquals(2, startCalls().size());
        assertTrue(startCalls().stream().noneMatch(call -> call.contains("--env")), startCalls().toString());
    }

    @Test
    void failingResolveOnARestartLeavesTheSandboxRunning() throws Exception {
        final SandboxSession session = start(SandboxConfig.defaults(), false);
        waitUntil(() -> session.snapshot().state() == SessionState.RUNNING, "running");
        this.hole.environment().put("FAKE_HOLE_RESOLVE_EXIT", "1");
        this.hole.environment().put("FAKE_HOLE_RESOLVE_MESSAGE", "agent 'claude' is not in the enabled agents list");

        assertFalse(this.manager.restart(session, null).get(20, TimeUnit.SECONDS));

        assertEquals(SessionState.RUNNING, session.snapshot().state());
        assertEquals(List.of("restartResolveFailed claude in demo: agent 'claude' is not in the enabled agents list"), this.notifications);
        assertEquals(1, startCalls().size());
    }

    @Test
    void consentIsAskedOnceAndTheStartGoesOnEitherWay() throws Exception {
        transcript(S1);
        this.consentAnswers.add(TrackingServices.ConsentAnswer.NOT_NOW);

        assertNotNull(start(SandboxConfig.defaults(), false));
        assertNotNull(start(SandboxConfig.defaults(), false));

        assertEquals(1, this.consentQuestions.get());
        assertEquals(Boolean.FALSE, this.preferences.sessionTracking(AgentKind.CLAUDE));
        assertEquals(List.of(), this.offered, "no tracking, no session popup");
        assertTrue(startCalls().stream().noneMatch(call -> call.contains("hole-idea-session")), startCalls().toString());
    }

    @Test
    void closedConsentDialogStoresNothingAndAsksAgain() throws Exception {
        assertNotNull(start(SandboxConfig.defaults(), false));
        assertNull(this.preferences.sessionTracking(AgentKind.CLAUDE));
        this.consentAnswers.add(TrackingServices.ConsentAnswer.TRACK);
        assertNotNull(start(SandboxConfig.defaults(), false));
        assertEquals(2, this.consentQuestions.get());
        assertEquals(Boolean.TRUE, this.preferences.sessionTracking(AgentKind.CLAUDE));
        assertFalse(startCalls().get(0).contains("hole-idea-session"));
        assertTrue(startCalls().get(1).contains(":/tmp/hole-idea-session:rw"));
    }

    @Test
    void chosenSessionIsResumed() throws Exception {
        transcript(S1);
        transcript(S2);
        this.consentAnswers.add(TrackingServices.ConsentAnswer.TRACK);
        this.chooser = sessions -> TrackingServices.Choice.resume(S1);

        assertNotNull(start(SandboxConfig.defaults(), false));

        assertEquals(1, this.offered.size());
        assertEquals(Set.of(S1, S2), Set.copyOf(this.offered.get(0)));
        assertTrue(startCalls().get(0).endsWith("--settings /tmp/hole-idea-session/claude-settings.json --resume " + S1), startCalls().toString());
    }

    @Test
    void newSessionStartsWithTheHookOnly() throws Exception {
        transcript(S1);
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);

        assertNotNull(start(SandboxConfig.defaults(), false));

        assertEquals(0, this.consentQuestions.get());
        assertTrue(startCalls().get(0).endsWith("-- --settings /tmp/hole-idea-session/claude-settings.json"), startCalls().toString());
    }

    @Test
    void cancelStartsNothingAndTellsNothing() throws Exception {
        transcript(S1);
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.chooser = sessions -> TrackingServices.Choice.cancel();

        assertNull(start(SandboxConfig.defaults(), false));

        assertEquals(List.of(), this.notifications);
        assertEquals(List.of(), startCalls());
    }

    @Test
    void noQuestionsWhenNoMountBringsTheAgentsFolder() throws Exception {
        transcript(S1);
        resolveTo("{}");
        assertNotNull(start(SandboxConfig.defaults(), false));
        assertEquals(0, this.consentQuestions.get());
        assertEquals(List.of(), this.offered);
        assertFalse(startCalls().get(0).contains("hole-idea-session"));
    }

    @Test
    void noSessionDialogForAnEmptyListADebugStartOrAConflict() throws Exception {
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        assertNotNull(start(SandboxConfig.defaults(), false));
        assertTrue(startCalls().get(0).contains(":/tmp/hole-idea-session:rw"), "tracked, nothing to offer");

        transcript(S1);
        assertNotNull(start(SandboxConfig.defaults(), true));
        assertNotNull(start(SandboxConfig.defaults().withAgentArgs("--continue"), false));

        assertEquals(List.of(), this.offered);
        assertFalse(startCalls().get(1).contains("hole-idea-session"), "debug shell");
        assertFalse(startCalls().get(2).contains("hole-idea-session"), "conflict");
        assertTrue(startCalls().get(2).endsWith("-- --continue"), startCalls().toString());
    }

    @Test
    void conflictInTheSettingsTurnsTrackingOff() throws Exception {
        transcript(S1);
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        resolveTo("{\"files\": {\"include\": {\"~/.claude\": \"~/.claude\"}}, \"agents\": {\"claude\": {\"args\": [\"--settings\", \"/x.json\"]}}}");
        assertNotNull(start(SandboxConfig.defaults(), false));
        assertEquals(List.of(), this.offered);
        assertFalse(startCalls().get(0).contains("hole-idea-session"));
    }

    @Test
    void projectClosedWhileTheConsentQuestionIsOpenStartsNothing() throws Exception {
        this.consentAnswers.add(TrackingServices.ConsentAnswer.TRACK);
        this.whileAsking = () -> this.manager.dispose();
        assertNull(start(SandboxConfig.defaults(), false));
        assertEquals(List.of(), startCalls());
    }

    @Test
    void projectClosedWhileTheSessionDialogIsOpenStartsNothing() throws Exception {
        transcript(S1);
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.chooser = sessions -> TrackingServices.Choice.resume(S1);
        this.whileAsking = () -> this.manager.dispose();
        assertNull(start(SandboxConfig.defaults(), false));
        assertEquals(1, this.offered.size());
        assertEquals(List.of(), startCalls());
    }

    @Test
    void twoFirstStartsAskOnce() throws Exception {
        this.consentAnswers.add(TrackingServices.ConsentAnswer.TRACK);
        final java.util.concurrent.CountDownLatch asking = new java.util.concurrent.CountDownLatch(1);
        this.whileAsking = () -> {
            asking.countDown();
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        final var first = this.manager.start(SandboxConfig.defaults(), false, null);
        assertTrue(asking.await(20, TimeUnit.SECONDS));
        final var second = this.manager.start(SandboxConfig.defaults(), false, null);
        assertNotNull(first.get(20, TimeUnit.SECONDS));
        assertNotNull(second.get(20, TimeUnit.SECONDS));
        assertEquals(1, this.consentQuestions.get());
        waitUntil(() -> startCalls().size() == 2, "both started");
        assertTrue(startCalls().stream().allMatch(call -> call.contains(":/tmp/hole-idea-session:rw")), startCalls().toString());
    }

    @Test
    void restartContinuesTheCurrentSessionAndSessionsOpenInATabAreMarked() throws Exception {
        transcript(S1);
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.hole.environment().put("FAKE_HOLE_SESSION_EVENT", "{\"session_id\":\"" + S1 + "\",\"source\":\"startup\"}");
        final SandboxSession first = start(SandboxConfig.defaults(), false);
        waitUntil(() -> first.snapshot().state() == SessionState.RUNNING, "running");
        waitUntil(() -> S1.equals(first.currentAgentSessionId()), "the hook reported");

        assertNotNull(start(SandboxConfig.defaults(), false));
        assertEquals(List.of(Set.of(), Set.of(S1)), this.openElsewhere, "the first tab's session is marked at the second start");

        this.hole.environment().remove("FAKE_HOLE_SESSION_EVENT");
        assertTrue(this.manager.restart(first, null).get(20, TimeUnit.SECONDS));
        waitUntil(() -> startCalls().size() == 3, "restarted");
        assertTrue(startCalls().get(2).endsWith("--resume " + S1), startCalls().toString());
        // the fake `hole` logs its call before the session installs the new launch
        waitUntil(() -> first.launch().tracking() != null
            && ResumePolicy.continueCurrent().equals(first.launch().tracking().policy()), "the restart's launch is installed");
        assertTrue(first.launch().tracksSession());
    }

    @Test
    void earlyQuestionIsOfferedTheSessionsOnceTheyAreListed() throws Exception {
        transcript(S1);
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.resolveLikely = true;
        this.chooser = sessions -> TrackingServices.Choice.resume(S1);

        assertNotNull(start(SandboxConfig.defaults(), false));

        assertEquals("open", this.questionEvents.get(0));
        assertEquals("offer", this.questionEvents.get(1));
        assertTrue(startCalls().get(0).endsWith("--resume " + S1), startCalls().toString());
    }

    @Test
    void newSessionChosenWhileLoadingSkipsTheList() throws Exception {
        transcript(S1);
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.resolveLikely = true;
        this.earlyAnswer = TrackingServices.Choice.newSession();

        assertNotNull(start(SandboxConfig.defaults(), false));

        assertFalse(this.questionEvents.contains("offer"));
        assertEquals(List.of(), this.offered);
        assertTrue(startCalls().get(0).endsWith("-- --settings /tmp/hole-idea-session/claude-settings.json"), startCalls().toString());
    }

    @Test
    void cancelWhileLoadingStartsNothingAndTellsNothing() throws Exception {
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.resolveLikely = true;
        this.earlyAnswer = TrackingServices.Choice.cancel();

        assertNull(start(SandboxConfig.defaults(), false));

        assertEquals(List.of(), this.notifications);
        assertEquals(List.of(), startCalls());
    }

    @Test
    void earlyQuestionSaysNothingWasFoundAndWaitsForTheUser() throws Exception {
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.resolveLikely = true;
        assertNotNull(start(SandboxConfig.defaults(), false), "New Session chosen");
        assertEquals(List.of("open", "offer"), this.questionEvents.subList(0, 2));
        assertEquals(List.of(List.of()), this.offered, "an empty offer: no sessions found");

        this.chooser = sessions -> TrackingServices.Choice.cancel();
        assertNull(start(SandboxConfig.defaults(), false), "Esc");
        assertEquals(1, startCalls().size());
        assertEquals(List.of(), this.notifications);
    }

    @Test
    void earlyQuestionIsDismissedWhenResolveFails() throws Exception {
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        this.resolveLikely = true;
        this.hole.environment().put("FAKE_HOLE_RESOLVE_EXIT", "1");
        assertNull(start(SandboxConfig.defaults(), false));
        assertEquals("open", this.questionEvents.get(0));
        assertTrue(this.questionEvents.contains("dismiss") && !this.questionEvents.contains("offer"), this.questionEvents.toString());
        assertEquals(1, this.notifications.size());
    }

    @Test
    void noEarlyQuestionWithoutConsentOrInDebugShell() throws Exception {
        this.resolveLikely = true;
        assertNotNull(start(SandboxConfig.defaults(), false));
        this.preferences.setSessionTracking(AgentKind.CLAUDE, true);
        assertNotNull(start(SandboxConfig.defaults(), true));
        assertEquals(List.of(), this.questionEvents);
    }

    private SandboxSession start(SandboxConfig config, boolean debug) throws Exception {
        final int before = startCalls().size();
        final SandboxSession session = this.manager.start(config, debug, null).get(20, TimeUnit.SECONDS);
        if (session != null) {
            waitUntil(() -> this.manager.sessions().contains(session), "tab added");
            // the spawn returns before the script logged its call
            waitUntil(() -> startCalls().size() > before, "hole start ran");
        }
        return session;
    }

    private void resolveTo(String json) throws IOException {
        final Path file = Files.writeString(this.temp.resolve("resolved.json"), json);
        this.hole.environment().put("FAKE_HOLE_RESOLVE_JSON", file.toString());
    }

    private void transcript(String sessionId) throws IOException {
        Files.writeString(this.transcripts.resolve(sessionId + ".jsonl"),
            "{\"type\":\"user\",\"cwd\":\"" + this.project + "\",\"message\":{\"role\":\"user\",\"content\":\"Fix the build\"}}\n");
    }

    private List<String> startCalls() {
        return this.hole.calls().stream().filter(call -> call.startsWith("start ")).toList();
    }

    private final class View implements SessionView {

        @Override
        public void add(@NotNull SandboxSession session) {
            started(session);
        }

        @Override
        public void update(@NotNull SandboxSession session) {
        }

        @Override
        public void processRestarted(@NotNull SandboxSession session) {
            started(session);
        }

        private void started(@NotNull SandboxSession session) {
            final PtyProcess process = session.process();
            if (process != null) {
                SandboxSessionManagerTrackingTest.this.processes.add(process);
            }
            SandboxSessionManagerTrackingTest.this.terminals.add(TerminalDrain.start(session.createConnector()));
        }

        @Override
        public void select(@NotNull SandboxSession session) {
        }

        @Override
        public void remove(@NotNull SandboxSession session) {
        }

        @Override
        public @NotNull CompletableFuture<NoteOutcome> type(
            @NotNull SandboxSession session, @NotNull String message, @NotNull BooleanSupplier sameProcess
        ) {
            return CompletableFuture.completedFuture(NoteOutcome.NOT_READY);
        }
    }

    private final class Notifier implements StartFailureNotifier {

        @Override
        public void cannotStart(@NotNull HoleCapability capability) {
            SandboxSessionManagerTrackingTest.this.notifications.add("cannotStart " + capability.status());
        }

        @Override
        public void environmentUnavailable(@NotNull String shell, @NotNull String reason, @NotNull Runnable retry) {
            SandboxSessionManagerTrackingTest.this.notifications.add("environmentUnavailable");
        }

        @Override
        public void spawnFailed(@NotNull String reason) {
            SandboxSessionManagerTrackingTest.this.notifications.add("spawnFailed " + reason);
        }

        @Override
        public void restartFailed(@NotNull String reason) {
            SandboxSessionManagerTrackingTest.this.notifications.add("restartFailed " + reason);
        }

        @Override
        public void resolveFailed(@NotNull String agentSpec, @NotNull String project, @NotNull String message, boolean restart) {
            SandboxSessionManagerTrackingTest.this.notifications.add(
                (restart ? "restartResolveFailed " : "resolveFailed ") + agentSpec + " in " + project + ": " + message);
        }
    }
}
