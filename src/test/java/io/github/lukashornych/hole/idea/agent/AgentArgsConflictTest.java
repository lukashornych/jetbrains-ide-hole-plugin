package io.github.lukashornych.hole.idea.agent;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Agent arguments that turn session tracking off.
 */
class AgentArgsConflictTest {

    @Test
    void claudeFlagsInBothForms() {
        for (String flag : List.of("--settings", "--resume", "-r", "--continue", "-c", "--session-id", "--fork-session")) {
            assertEquals(Optional.of(flag), claude(List.of("--model", "opus", flag, "value")), flag);
            assertEquals(Optional.of(flag), claude(List.of(flag + "=value")), flag);
        }
        assertEquals(Optional.empty(), claude(List.of("--model", "opus", "--dangerously-skip-permissions")));
        assertEquals(Optional.empty(), claude(List.of("--settings-file-like-value")), "only the exact flag");
    }

    @Test
    void claudeFlagFromTheSettingsCounts() {
        assertEquals(Optional.of("--settings"),
            AgentArgsConflict.check(AgentKind.CLAUDE, List.of(), List.of("--settings", "/home/user/s.json")));
    }

    @Test
    void codexSubcommandsAndHookOverrides() {
        for (String subcommand : List.of("resume", "fork", "exec", "review")) {
            assertEquals(Optional.of(subcommand), codex(List.of("--yolo", subcommand)), subcommand);
        }
        assertEquals(Optional.of("-c hooks.…"), codex(List.of("-c", "hooks.SessionStart=[]")));
        assertEquals(Optional.of("--config hooks.…"), codex(List.of("--config=hooks.PreToolUse=[]")));
        assertEquals(Optional.empty(), codex(List.of("-c", "model=\"o3\"", "--config=sandbox_mode=x")));
    }

    @Test
    void codexPositionalArgumentIsAConflictUnlessItFollowsAnOption() {
        assertEquals(Optional.of("a positional argument"), codex(List.of("fix the bug")));
        assertEquals(Optional.of("a positional argument"), codex(List.of("--model=o3", "fix the bug")));
        assertEquals(Optional.empty(), codex(List.of("--model", "o3", "-p", "work")));
        // the documented gap: after a value-less flag the prompt is taken for its value
        assertEquals(Optional.empty(), codex(List.of("--search", "fix the bug")));
    }

    @Test
    void separatorHooksTableAndTheListsAsOne() {
        assertEquals(Optional.of("--"), claude(List.of("--model", "opus", "--", "a prompt")));
        assertEquals(Optional.of("--"), codex(List.of("--")));
        assertEquals(Optional.of("-c hooks.…"), codex(List.of("-c", "hooks={SessionStart=[]}")));
        assertEquals(Optional.of("-c hooks.…"), codex(List.of("-c", " hooks.SessionStart=[]")));
        assertEquals(Optional.empty(), codex(List.of("-c", "hooksmith=1")));
        // a settings argument that takes the user's value
        assertEquals(Optional.empty(), AgentArgsConflict.check(AgentKind.CODEX, List.of("o3"), List.of("-m")));
    }

    @Test
    void resultNeverHoldsAValue() {
        assertEquals(Optional.of("a positional argument"), codex(List.of("sk-secret-token")));
        assertEquals(Optional.of("--resume"), claude(List.of("--resume=6f1c2d3e-4a5b-4c6d-8e7f-001122334455")));
    }

    private static Optional<String> claude(List<String> args) {
        return AgentArgsConflict.check(AgentKind.CLAUDE, args, List.of());
    }

    private static Optional<String> codex(List<String> args) {
        return AgentArgsConflict.check(AgentKind.CODEX, args, List.of());
    }
}
