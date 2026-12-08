package io.github.lukashornych.hole.idea.agent;

import io.github.lukashornych.hole.idea.hole.HoleCommandBuilder;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The agents whose sessions the plugin tracks, recognised by the agent part of an agent spec whatever the profile
 * (`claude:work` is {@link #CLAUDE}).
 */
public enum AgentKind {

    /** Claude Code: transcripts under `<folder>/projects/<encoded cwd>/<id>.jsonl`. */
    CLAUDE("claude", "Claude Code", ".claude", "CLAUDE_CONFIG_DIR", "projects"),
    /** Codex: rollouts under `<folder>/sessions/YYYY/MM/DD/`, names in `<folder>/session_index.jsonl`. */
    CODEX("codex", "Codex", ".codex", "CODEX_HOME", "sessions");

    /** The file in the session hook folder that Claude reads with `--settings`. */
    public static final String CLAUDE_SETTINGS_FILE = "claude-settings.json";
    /** The file the hook appends to. */
    public static final String EVENTS_FILE = "events.jsonl";

    private static final Pattern SESSION_ID = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );

    private final String agent;
    private final String displayName;
    private final String folderName;
    private final String overrideVariable;
    private final String sessionsFolder;

    AgentKind(
        @NotNull String agent, @NotNull String displayName, @NotNull String folderName, @NotNull String overrideVariable,
        @NotNull String sessionsFolder
    ) {
        this.agent = agent;
        this.displayName = displayName;
        this.folderName = folderName;
        this.overrideVariable = overrideVariable;
        this.sessionsFolder = sessionsFolder;
    }

    /**
     * Returns the kind of an agent spec (`agent` or `agent:profile`), empty for an agent whose sessions are not
     * tracked.
     */
    @NotNull
    public static Optional<AgentKind> of(@NotNull String agentSpec) {
        final String agentName = agentSpec.trim().split(":", 2)[0].toLowerCase(Locale.ROOT);
        for (AgentKind kind : values()) {
            if (kind.agent.equals(agentName)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }

    /**
     * Returns the agent name as Hole knows it (`claude`, `codex`), also the key of `agents.<name>` in the settings.
     */
    @NotNull
    public String agent() {
        return this.agent;
    }

    /**
     * Returns the name shown to the user, e.g. `Claude Code`.
     */
    @NotNull
    public String displayName() {
        return this.displayName;
    }

    /**
     * Returns the agent's folder in the home directory when no override variable moves it (`.claude`, `.codex`).
     */
    @NotNull
    public String folderName() {
        return this.folderName;
    }

    /**
     * Returns the variable that moves the agent's folder (`CLAUDE_CONFIG_DIR`, `CODEX_HOME`).
     */
    @NotNull
    public String overrideVariable() {
        return this.overrideVariable;
    }

    /**
     * Returns the sub-folder of the agent's folder that holds the sessions (`projects`, `sessions`).
     */
    @NotNull
    public String sessionsFolder() {
        return this.sessionsFolder;
    }

    /**
     * Returns {@code true} when a value read from the hook's events file can be a session ID of this agent: both agents
     * use UUIDs. The file is writable by the sandbox, so nothing else reaches the agent's arguments.
     */
    public boolean isSessionId(@NotNull String value) {
        return SESSION_ID.matcher(value).matches();
    }

    /**
     * Returns the agent arguments that install the `SessionStart` hook: Claude reads a settings layer from the
     * session folder (`--settings` adds to the user's settings; only the hook is in it), Codex gets the hook as a
     * config override, which it asks the user to trust once.
     */
    @NotNull
    public List<String> hookArguments() {
        return switch (this) {
            case CLAUDE -> List.of("--settings", HoleCommandBuilder.SESSION_MOUNT + "/" + CLAUDE_SETTINGS_FILE);
            case CODEX -> List.of("-c", "hooks.SessionStart=[{hooks=[{type=\"command\",command=\""
                + HoleCommandBuilder.SESSION_HOOK_COMMAND + "\"}]}]");
        };
    }

    /**
     * Returns the agent arguments that resume a session: `--resume <id>` for Claude, the `resume <id>` subcommand for
     * Codex. They follow every option.
     */
    @NotNull
    public List<String> resumeArguments(@NotNull String sessionId) {
        if (!isSessionId(sessionId)) {
            throw new IllegalArgumentException("Not a session ID");
        }
        return switch (this) {
            case CLAUDE -> List.of("--resume", sessionId);
            case CODEX -> List.of("resume", sessionId);
        };
    }

    /**
     * Returns the content of {@link #CLAUDE_SETTINGS_FILE}: the hook and nothing else, because a scalar key there
     * would win over the user's own settings.
     */
    @NotNull
    public static String claudeSettings() {
        final String command = HoleCommandBuilder.SESSION_HOOK_COMMAND.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"hooks\":{\"SessionStart\":[{\"hooks\":[{\"type\":\"command\",\"command\":\"" + command + "\"}]}]}}\n";
    }
}
