package io.github.lukashornych.hole.idea.session;

import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.testutil.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The per-attempt folders of session tracking: modes, the events file, the current session, the sweep and the delete.
 */
class SessionHookFolderTest {

    private static final String ID = "6f1c2d3e-4a5b-4c6d-8e7f-000000000001";
    private static final String NEXT = "6f1c2d3e-4a5b-4c6d-8e7f-000000000002";

    @TempDir
    Path temp;

    private MutableClock clock;
    private SessionHookFolder folders;
    private Path root;

    @BeforeEach
    void setUp() {
        this.clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        this.root = this.temp.resolve(".hole/idea-session");
        this.folders = new SessionHookFolder(this.root, this.clock);
    }

    @Test
    void createsTheFolderWithExplicitModes() throws Exception {
        final Path folder = this.folders.create("aaaaaa", AgentKind.CLAUDE);
        assertEquals(this.root.resolve("aaaaaa"), folder);
        assertEquals("rwx------", mode(this.root));
        assertEquals("rwxrwxrwx", mode(folder));
        assertEquals("rw-rw-rw-", mode(folder.resolve("events.jsonl")));
        assertEquals("", Files.readString(folder.resolve("events.jsonl")));
        assertEquals("rw-r--r--", mode(folder.resolve("claude-settings.json")));
        assertEquals(AgentKind.claudeSettings(), Files.readString(folder.resolve("claude-settings.json")));
    }

    @Test
    void codexNeedsNoSettingsFile() {
        final Path folder = this.folders.create("aaaaaa", AgentKind.CODEX);
        assertTrue(Files.isRegularFile(folder.resolve("events.jsonl")));
        assertFalse(Files.exists(folder.resolve("claude-settings.json")));
    }

    @Test
    void currentSessionIsTheLastEventWithAValidId() throws Exception {
        final Path folder = this.folders.create("aaaaaa", AgentKind.CLAUDE);
        assertNull(SessionHookFolder.currentSession(folder, AgentKind.CLAUDE), "no event yet");

        Files.writeString(folder.resolve("events.jsonl"), event(ID, "startup") + "\n\n" + event(NEXT, "clear") + "\n\n");
        assertEquals(NEXT, SessionHookFolder.currentSession(folder, AgentKind.CLAUDE));

        Files.writeString(folder.resolve("events.jsonl"), event(ID, "startup") + "\n{\"session_id\":\"--settings /x\"}\n");
        assertNull(SessionHookFolder.currentSession(folder, AgentKind.CLAUDE), "not a session ID");

        Files.writeString(folder.resolve("events.jsonl"), event(ID, "startup") + "\n{\"session_id\":");
        assertNull(SessionHookFolder.currentSession(folder, AgentKind.CLAUDE), "a cut line");

        assertNull(SessionHookFolder.currentSession(null, AgentKind.CLAUDE));
        assertNull(SessionHookFolder.currentSession(this.root.resolve("gone"), AgentKind.CLAUDE));
    }

    @Test
    void onlyTheTailOfALongEventsFileIsRead() throws Exception {
        final Path folder = this.folders.create("aaaaaa", AgentKind.CLAUDE);
        Files.writeString(folder.resolve("events.jsonl"), (event(ID, "startup") + "\n").repeat(5000) + event(NEXT, "clear") + "\n");
        assertTrue(Files.size(folder.resolve("events.jsonl")) > SessionHookFolder.EVENTS_TAIL);
        assertEquals(NEXT, SessionHookFolder.currentSession(folder, AgentKind.CLAUDE));
    }

    @Test
    void deleteRemovesOnlyFoldersUnderTheRoot() throws Exception {
        final Path folder = this.folders.create("aaaaaa", AgentKind.CLAUDE);
        final Path outside = Files.createDirectories(this.temp.resolve("outside"));
        this.folders.delete(outside);
        this.folders.delete(this.root);
        this.folders.delete(null);
        assertTrue(Files.isDirectory(outside));
        this.folders.delete(folder);
        assertFalse(Files.exists(folder));
        assertTrue(Files.isDirectory(this.root));
    }

    @Test
    void sweepRemovesStaleFoldersOfEndedSandboxes() throws Exception {
        final Path live = this.folders.create("aaaaaa", AgentKind.CLAUDE);
        final Path ended = this.folders.create("bbbbbb", AgentKind.CLAUDE);
        final Path fresh = this.folders.create("cccccc", AgentKind.CLAUDE);
        final Path other = Files.createDirectories(this.root.resolve("not-an-instance"));
        final FileTime old = FileTime.from(this.clock.instant().minus(Duration.ofHours(1)));
        for (Path folder : List.of(live, ended, other)) {
            Files.setLastModifiedTime(folder, old);
        }
        Files.setLastModifiedTime(fresh, FileTime.from(this.clock.instant()));

        assertEquals(1, this.folders.sweep(List.of("aaaaaa")));
        assertTrue(Files.isDirectory(live));
        assertFalse(Files.exists(ended));
        assertTrue(Files.isDirectory(fresh), "a start in progress");
        assertTrue(Files.isDirectory(other));
    }

    @Test
    void disabledCreatesNothing() {
        assertNull(SessionHookFolder.disabled().create("aaaaaa", AgentKind.CLAUDE));
    }

    private static String mode(Path path) throws Exception {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    private static String event(String id, String source) {
        return "{\"session_id\":\"" + id + "\",\"source\":\"" + source + "\"}";
    }
}
