package io.github.lukashornych.hole.idea.agent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reading Claude Code transcripts with synthetic, anonymised fixtures.
 */
class ClaudeSessionsTest {

    private static final String NORMAL = "6f1c2d3e-4a5b-4c6d-8e7f-001122334455";
    private static final String CLEARED = "7a1c2d3e-4a5b-4c6d-8e7f-001122334455";
    private static final String AFTER_CLEAR = "8b1c2d3e-4a5b-4c6d-8e7f-001122334455";
    private static final String NO_PROMPT = "9c1c2d3e-4a5b-4c6d-8e7f-001122334455";
    private static final Instant T0 = Instant.parse("2026-11-30T09:00:00Z");

    @TempDir
    Path temp;

    private Path project;
    private AgentHome home;
    private Path folder;

    @BeforeEach
    void setUp() throws Exception {
        this.project = Files.createDirectories(this.temp.resolve("work/my_project")).toRealPath();
        this.home = new AgentHome(AgentKind.CLAUDE, this.temp.resolve("claude/projects"), null);
        this.folder = this.home.sessions().resolve(ClaudeSessions.encode(this.project.toString()));
    }

    @Test
    void listsSessionsWithAPromptNewestFirst() throws Exception {
        copy("normal.jsonl", NORMAL, T0);
        copy("clear-only.jsonl", CLEARED, T0.plusSeconds(60));
        copy("after-clear.jsonl", AFTER_CLEAR, T0.plusSeconds(120));
        copy("no-prompt.jsonl", NO_PROMPT, T0.plusSeconds(180));
        Files.createDirectories(this.folder.resolve(NORMAL));

        final List<AgentSessionSummary> sessions = ClaudeSessions.list(this.home, this.project);

        assertEquals(List.of(AFTER_CLEAR, NORMAL), sessions.stream().map(AgentSessionSummary::id).toList(),
            "a /clear-only session and a session without a prompt are left out");
        final AgentSessionSummary afterClear = sessions.get(0);
        assertEquals("Release notes", afterClear.title(), "agent-name counts as a title");
        assertEquals("Write the release notes", afterClear.firstPrompt(), "meta records are skipped");
        assertEquals("main", afterClear.gitBranch());
        final AgentSessionSummary normal = sessions.get(1);
        assertEquals("Login form validation", normal.title(), "the last title wins");
        assertEquals("Fix the login form\nso that it validates the e-mail", normal.firstPrompt());
        assertEquals("feature/login", normal.gitBranch());
        assertEquals(T0, normal.lastActivity());
        assertFalse(normal.toString().contains("login"), "no texts in toString");
    }

    @Test
    void anotherWorkingDirectoryInTheSameFolderIsLeftOut() throws Exception {
        // `my_project` and `my-project` share a folder name
        final Path other = Files.createDirectories(this.temp.resolve("work/my-project")).toRealPath();
        AgentFixtures.copy("claude/normal.jsonl", this.folder.resolve(NORMAL + ".jsonl"), other, T0);
        assertEquals(List.of(), ClaudeSessions.list(this.home, this.project));
        assertFalse(ClaudeSessions.hasConversation(this.home, this.project, NORMAL));
    }

    @Test
    void titleOnlyInTheTailOfALargeTranscript() throws Exception {
        final Path transcript = copy("after-clear.jsonl", AFTER_CLEAR, T0);
        final String filler = "{\"type\":\"assistant\",\"message\":{\"content\":\"" + "x".repeat(1000) + "\"}}\n";
        Files.writeString(transcript, Files.readString(transcript).replace("{\"type\":\"agent-name\",\"agentName\":\"Release notes\"}\n", "")
            + filler.repeat(200) + "{\"type\":\"ai-title\",\"aiTitle\":\"Late title\"}\n");
        assertTrue(Files.size(transcript) > 128 * 1024);

        final List<AgentSessionSummary> sessions = ClaudeSessions.list(this.home, this.project);

        assertEquals(1, sessions.size());
        assertEquals("Late title", sessions.get(0).title());
        assertEquals("Write the release notes", sessions.get(0).firstPrompt());
    }

    @Test
    void sessionWithoutATitleHasNone() throws Exception {
        final Path transcript = copy("after-clear.jsonl", AFTER_CLEAR, T0);
        Files.writeString(transcript, Files.readString(transcript).replace("{\"type\":\"agent-name\",\"agentName\":\"Release notes\"}\n", ""));
        assertNull(ClaudeSessions.list(this.home, this.project).get(0).title());
    }

    @Test
    void longPathIsMatchedByItsFolderPrefixAndTheWorkingDirectory() throws Exception {
        final Path longProject = Files.createDirectories(this.temp.resolve("x".repeat(120)).resolve("y".repeat(120))).toRealPath();
        final String encoded = ClaudeSessions.encode(longProject.toString());
        assertTrue(encoded.length() > ClaudeSessions.MAX_FOLDER_NAME);
        final Path hashed = this.home.sessions().resolve(encoded.substring(0, ClaudeSessions.MAX_FOLDER_NAME) + "-1k2j3h");
        AgentFixtures.copy("claude/normal.jsonl", hashed.resolve(NORMAL + ".jsonl"), longProject, T0);

        assertEquals(List.of(NORMAL), ClaudeSessions.list(this.home, longProject).stream().map(AgentSessionSummary::id).toList());
        assertTrue(ClaudeSessions.hasConversation(this.home, longProject, NORMAL));
    }

    @Test
    void conversationNeedsATranscriptWithAPromptInThisProject() throws Exception {
        copy("normal.jsonl", NORMAL, T0);
        copy("clear-only.jsonl", CLEARED, T0);
        assertTrue(ClaudeSessions.hasConversation(this.home, this.project, NORMAL));
        assertFalse(ClaudeSessions.hasConversation(this.home, this.project, CLEARED), "only meta records");
        assertFalse(ClaudeSessions.hasConversation(this.home, this.project, AFTER_CLEAR), "no transcript");
        assertFalse(ClaudeSessions.hasConversation(this.home, this.project, "../" + NORMAL), "not a session ID");
    }

    @Test
    void encodingTurnsEveryOtherCharacterIntoADash() {
        assertEquals("-home-user-my-project-v2", ClaudeSessions.encode("/home/user/my_project.v2"));
    }

    @Test
    void missingFolderGivesNoSessions() {
        assertEquals(List.of(), ClaudeSessions.list(this.home, this.project));
    }

    private Path copy(String fixture, String id, Instant modified) throws Exception {
        return AgentFixtures.copy("claude/" + fixture, this.folder.resolve(id + ".jsonl"), this.project, modified);
    }
}
