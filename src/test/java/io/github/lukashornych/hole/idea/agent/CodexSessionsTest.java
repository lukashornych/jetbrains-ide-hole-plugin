package io.github.lukashornych.hole.idea.agent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reading Codex rollouts with synthetic, anonymised fixtures.
 */
class CodexSessionsTest {

    private static final String EXEC = "019ad3c1-1111-7222-8333-444455556666";
    private static final String TUI = "019ad3c1-aaaa-7bbb-8ccc-ddddeeeeffff";
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneId.systemDefault());

    @TempDir
    Path temp;

    private Path project;
    private AgentHome home;

    @BeforeEach
    void setUp() throws Exception {
        this.project = Files.createDirectories(this.temp.resolve("project")).toRealPath();
        final Path codex = this.temp.resolve("codex");
        this.home = new AgentHome(AgentKind.CODEX, codex.resolve("sessions"), codex.resolve("session_index.jsonl"));
    }

    @Test
    void listsMatchingRolloutsNewestFirstWithTheirNames() throws Exception {
        rollout("exec-rollout.jsonl", "2026/11/30", "rollout-2026-11-30T10-00-00-" + EXEC + ".jsonl", this.project);
        rollout("tui-rollout.jsonl", "2026/11/29", "rollout-2026-11-29T08-00-00-" + TUI + ".jsonl", this.project);
        final Path other = Files.createDirectories(this.temp.resolve("other")).toRealPath();
        rollout("exec-rollout.jsonl", "2026/11/30", "rollout-2026-11-30T11-00-00-" + EXEC.replace('1', '2') + ".jsonl", other);
        AgentFixtures.copy("codex/session_index.jsonl", this.home.sessionIndex(), this.project, Instant.now());

        final List<AgentSessionSummary> sessions = CodexSessions.list(this.home, this.project, NOW);

        assertEquals(List.of(EXEC, TUI), sessions.stream().map(AgentSessionSummary::id).toList());
        assertNull(sessions.get(0).title());
        assertEquals("Add a health check endpoint", sessions.get(0).firstPrompt(), "injected context is skipped");
        assertEquals("main", sessions.get(0).gitBranch());
        assertEquals("API client refactoring", sessions.get(1).title(), "the newest name wins");
        assertEquals("Refactor the API client", sessions.get(1).firstPrompt(), "the user_message event");
        assertEquals("feature/api", sessions.get(1).gitBranch());
    }

    @Test
    void scanStopsThirtyDaysBack() throws Exception {
        rollout("exec-rollout.jsonl", "2026/10/20", "rollout-2026-10-20T10-00-00-" + EXEC + ".jsonl", this.project);
        rollout("tui-rollout.jsonl", "2026/11/05", "rollout-2026-11-05T08-00-00-" + TUI + ".jsonl", this.project);
        assertEquals(List.of(TUI), CodexSessions.list(this.home, this.project, NOW).stream().map(AgentSessionSummary::id).toList());
    }

    @Test
    void scanStopsAfterTheFileLimit() throws Exception {
        final Path day = Files.createDirectories(this.home.sessions().resolve("2026/11/30"));
        final String foreign = "{\"type\":\"session_meta\",\"payload\":{\"id\":\"019ad3c1-0000-7000-8000-000000000000\",\"cwd\":\"/elsewhere\"}}\n";
        for (int i = 0; i < CodexSessions.MAX_FILES; i++) {
            Files.writeString(day.resolve("rollout-2026-11-30T23-%04d-x.jsonl".formatted(i)), foreign);
        }
        rollout("exec-rollout.jsonl", "2026/11/30", "rollout-2026-11-30T00-00-00-" + EXEC + ".jsonl", this.project);
        assertEquals(List.of(), CodexSessions.list(this.home, this.project, NOW), "the matching file sorts after the limit");
    }

    @Test
    void compressedRolloutsAreSkipped() throws Exception {
        final Path day = Files.createDirectories(this.home.sessions().resolve("2026/11/30"));
        Files.write(day.resolve("rollout-2026-11-30T12-00-00-" + TUI + ".jsonl.zst"), new byte[]{40, -75, 47, -3});
        rollout("exec-rollout.jsonl", "2026/11/30", "rollout-2026-11-30T10-00-00-" + EXEC + ".jsonl", this.project);
        assertEquals(List.of(EXEC), CodexSessions.list(this.home, this.project, NOW).stream().map(AgentSessionSummary::id).toList());
    }

    @Test
    void conversationNeedsARolloutWithAPromptInThisProject() throws Exception {
        rollout("tui-rollout.jsonl", "2026/09/01", "rollout-2026-09-01T08-00-00-" + TUI + ".jsonl", this.project);
        assertTrue(CodexSessions.hasConversation(this.home, this.project, TUI), "found also beyond the listing's days");
        assertFalse(CodexSessions.hasConversation(this.home, this.project, EXEC));
        final Path other = Files.createDirectories(this.temp.resolve("other")).toRealPath();
        assertFalse(CodexSessions.hasConversation(this.home, other, TUI));
    }

    @Test
    void rolloutWithoutAPromptIsNoSession() throws Exception {
        final Path file = rollout("exec-rollout.jsonl", "2026/11/30", "rollout-2026-11-30T10-00-00-" + EXEC + ".jsonl", this.project);
        final List<String> lines = Files.readAllLines(file);
        Files.write(file, lines.subList(0, 3));
        assertEquals(List.of(), CodexSessions.list(this.home, this.project, NOW));
        assertFalse(CodexSessions.hasConversation(this.home, this.project, EXEC));
    }

    private Path rollout(String fixture, String day, String name, Path project) throws Exception {
        return AgentFixtures.copy("codex/" + fixture, this.home.sessions().resolve(day).resolve(name), project, Instant.now());
    }
}
