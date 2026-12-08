package io.github.lukashornych.hole.idea.agent;

import com.google.gson.JsonParser;
import io.github.lukashornych.hole.idea.model.ResolvedSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Finding the host folder of the agent's sessions from the resolved settings, by Hole's mount rules.
 */
class AgentHomeTest {

    @TempDir
    Path temp;

    private Path home;
    private Path project;
    private Map<String, String> environment;

    @BeforeEach
    void setUp() throws Exception {
        this.home = Files.createDirectories(this.temp.resolve("home")).toRealPath();
        this.project = Files.createDirectories(this.temp.resolve("work/project")).toRealPath();
        this.environment = Map.of("HOME", this.home.toString(), "AGENTS", this.temp.resolve("agents").toString());
    }

    @Test
    void oneToOneInclude() throws Exception {
        Files.createDirectories(this.home.resolve(".claude"));
        final AgentHome found = find("{\"files\": {\"include\": {\"~/.claude\": \"~/.claude\"}}}", AgentKind.CLAUDE).orElseThrow();
        assertEquals(this.home.resolve(".claude/projects"), found.sessions());
        assertNull(found.sessionIndex());
    }

    @Test
    void remappedInclude() throws Exception {
        final Path agents = Files.createDirectories(this.home.resolve("hole/agents/claude"));
        final AgentHome found = find("{\"files\": {\"include\": {\"~/hole/agents/claude\": \"~/.claude\"}}}", AgentKind.CLAUDE).orElseThrow();
        assertEquals(agents.resolve("projects"), found.sessions());
    }

    @Test
    void parentInclude() throws Exception {
        final AgentHome found = find("{\"files\": {\"include\": {\"~\": {\"path\": \"~\"}}}}", AgentKind.CODEX).orElseThrow();
        assertEquals(this.home.resolve(".codex/sessions"), found.sessions());
        assertEquals(this.home.resolve(".codex/session_index.jsonl"), found.sessionIndex());
    }

    @Test
    void subFolderIncludeThatCoversTheSessions() throws Exception {
        final Path projects = Files.createDirectories(this.temp.resolve("transcripts"));
        final AgentHome found = find("{\"files\": {\"include\": {\"" + projects + "\": \"~/.claude/projects\"}}}", AgentKind.CLAUDE).orElseThrow();
        assertEquals(projects, found.sessions());

        Files.createDirectories(this.home.resolve(".claude/commands"));
        assertTrue(find("{\"files\": {\"include\": {\"~/.claude/commands\": \"~/.claude/commands\"}}}", AgentKind.CLAUDE).isEmpty(),
            "a sub-folder that does not cover the sessions is not enough");
    }

    @Test
    void codexSessionsWithoutTheIndex() throws Exception {
        final Path sessions = Files.createDirectories(this.temp.resolve("codex-sessions"));
        final AgentHome found = find("{\"libraries\": {\"" + sessions + "\": {\"path\": \"~/.codex/sessions\", \"readwrite\": true}}}",
            AgentKind.CODEX).orElseThrow();
        assertEquals(sessions, found.sessions());
        assertNull(found.sessionIndex());
    }

    @Test
    void longestContainerPathWins() throws Exception {
        Files.createDirectories(this.home.resolve(".claude"));
        final Path projects = Files.createDirectories(this.temp.resolve("transcripts"));
        final AgentHome found = find("{\"files\": {\"include\": {\"~/.claude\": \"~/.claude\", \"" + projects + "\": \"~/.claude/projects\"}}}",
            AgentKind.CLAUDE).orElseThrow();
        assertEquals(projects, found.sessions());
    }

    @Test
    void overrideVariableWithAVariable() throws Exception {
        final Path work = Files.createDirectories(this.temp.resolve("agents/claude-work"));
        final AgentHome found = find("""
            {"environment": {"CLAUDE_CONFIG_DIR": "$HOME/.claude-work"},
             "files": {"include": {"$AGENTS/claude-work": "~/.claude-work", "~/.claude": "~/.claude"}}}
            """, AgentKind.CLAUDE).orElseThrow();
        assertEquals(work.resolve("projects"), found.sessions());

        assertTrue(find("{\"environment\": {\"CODEX_HOME\": \"$UNDEFINED/codex\"}, \"files\": {\"include\": {\"~\": \"~\"}}}",
            AgentKind.CODEX).isEmpty(), "an undefined variable gives no folder");
    }

    @Test
    void missingHostPathMountsNothing() {
        assertTrue(find("{\"files\": {\"include\": {\"~/.claude\": \"~/.claude\"}}}", AgentKind.CLAUDE).isEmpty());
    }

    @Test
    void noMount() {
        assertTrue(find("{}", AgentKind.CLAUDE).isEmpty());
        assertTrue(find("{\"files\": {\"include\": {\"~/.claude\": \"~/.claude\"}}}", AgentKind.CODEX).isEmpty());
    }

    @Test
    void folderInsideTheProjectIsCoveredByTheProjectMount() {
        final AgentHome found = find("{\"environment\": {\"CODEX_HOME\": \"" + this.project + "/.codex\"}}", AgentKind.CODEX).orElseThrow();
        assertEquals(this.project.resolve(".codex/sessions"), found.sessions());
    }

    @Test
    void emptyOverrideIsUnsetAndARelativeOneIsNotInterpreted() throws Exception {
        Files.createDirectories(this.home.resolve(".claude"));
        assertEquals(this.home.resolve(".claude/projects"),
            find("{\"environment\": {\"CLAUDE_CONFIG_DIR\": \"\"}, \"files\": {\"include\": {\"~/.claude\": \"~/.claude\"}}}", AgentKind.CLAUDE)
                .orElseThrow().sessions());
        assertTrue(find("{\"environment\": {\"CODEX_HOME\": \".codex\"}}", AgentKind.CODEX).isEmpty());
        assertTrue(find("{\"environment\": {\"CODEX_HOME\": \"~/.codex\"}, \"files\": {\"include\": {\"~\": \"~\"}}}", AgentKind.CODEX).isEmpty());
    }

    private Optional<AgentHome> find(String json, AgentKind kind) {
        return AgentHome.find(new ResolvedSettings(JsonParser.parseString(json).getAsJsonObject()), kind, this.project, this.environment);
    }
}
