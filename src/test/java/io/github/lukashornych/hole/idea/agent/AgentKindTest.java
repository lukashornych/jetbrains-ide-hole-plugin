package io.github.lukashornych.hole.idea.agent;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The agents, their hook and resume arguments.
 */
class AgentKindTest {

    @Test
    void recognisedByTheAgentPartOfTheSpec() {
        assertEquals(Optional.of(AgentKind.CLAUDE), AgentKind.of("claude"));
        assertEquals(Optional.of(AgentKind.CLAUDE), AgentKind.of("claude:work"));
        assertEquals(Optional.of(AgentKind.CODEX), AgentKind.of("codex:review"));
        assertEquals(Optional.empty(), AgentKind.of("gemini"));
        assertEquals(Optional.empty(), AgentKind.of("claude-custom"));
    }

    @Test
    void codexHookIsTheTrustedStringByteForByte() {
        // Codex trusts the hook by the hash of its definition: a change makes every user review it again
        assertEquals(List.of("-c", "hooks.SessionStart=[{hooks=[{type=\"command\",command=\"cat >> /tmp/hole-idea-session/events.jsonl; "
            + "echo >> /tmp/hole-idea-session/events.jsonl\"}]}]"), AgentKind.CODEX.hookArguments());
    }

    @Test
    void claudeHookIsASettingsLayerWithOnlyTheHook() {
        assertEquals(List.of("--settings", "/tmp/hole-idea-session/claude-settings.json"), AgentKind.CLAUDE.hookArguments());
        final var settings = JsonParser.parseString(AgentKind.claudeSettings()).getAsJsonObject();
        assertEquals(1, settings.size());
        assertEquals("cat >> /tmp/hole-idea-session/events.jsonl; echo >> /tmp/hole-idea-session/events.jsonl",
            settings.getAsJsonObject("hooks").getAsJsonArray("SessionStart").get(0).getAsJsonObject()
                .getAsJsonArray("hooks").get(0).getAsJsonObject().get("command").getAsString());
    }

    @Test
    void resumeArgumentsNeedASessionId() {
        final String id = "6f1c2d3e-4a5b-4c6d-8e7f-001122334455";
        assertEquals(List.of("--resume", id), AgentKind.CLAUDE.resumeArguments(id));
        assertEquals(List.of("resume", id), AgentKind.CODEX.resumeArguments(id));
        assertTrue(AgentKind.CODEX.isSessionId("019ad3c1-aaaa-7bbb-8ccc-ddddeeeeffff"));
        assertFalse(AgentKind.CLAUDE.isSessionId("--settings"));
        assertFalse(AgentKind.CLAUDE.isSessionId(id + "\n--settings"));
        assertThrows(IllegalArgumentException.class, () -> AgentKind.CLAUDE.resumeArguments("x; rm -rf ~"));
    }
}
