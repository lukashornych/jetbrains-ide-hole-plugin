package io.github.lukashornych.hole.idea.agent;

import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.List;

/**
 * The session readers of the tracked agents behind one entry point. Blocking; call off the EDT.
 */
public final class AgentSessions {

    private AgentSessions() {
    }

    /**
     * Lists the agent's sessions of a project, newest first; empty when there are none or they cannot be read.
     */
    @NotNull
    public static List<AgentSessionSummary> list(@NotNull AgentHome home, @NotNull Path projectDirectory) {
        return switch (home.kind()) {
            case CLAUDE -> ClaudeSessions.list(home, projectDirectory);
            case CODEX -> CodexSessions.list(home, projectDirectory);
        };
    }

    /**
     * Returns {@code true} when resuming the session would find a conversation of this project.
     */
    public static boolean hasConversation(@NotNull AgentHome home, @NotNull Path projectDirectory, @NotNull String sessionId) {
        return switch (home.kind()) {
            case CLAUDE -> ClaudeSessions.hasConversation(home, projectDirectory, sessionId);
            case CODEX -> CodexSessions.hasConversation(home, projectDirectory, sessionId);
        };
    }
}
