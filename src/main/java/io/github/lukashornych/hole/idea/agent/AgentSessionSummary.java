package io.github.lukashornych.hole.idea.agent;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * One session of an agent in a project, as the session popup lists it. The texts come from the agent's files and can
 * hold anything the user typed: never logged ({@link #toString()} leaves them out).
 *
 * @param id           the session ID
 * @param title        the title the agent or the user gave the session, {@code null} when none
 * @param firstPrompt  the first prompt the user typed
 * @param gitBranch    the branch the session started on, {@code null} when unknown
 * @param lastActivity when the session's file was last written
 */
public record AgentSessionSummary(
    @NotNull String id,
    @Nullable String title,
    @NotNull String firstPrompt,
    @Nullable String gitBranch,
    @NotNull Instant lastActivity
) {

    public AgentSessionSummary {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(firstPrompt, "firstPrompt");
        Objects.requireNonNull(lastActivity, "lastActivity");
    }

    @Override
    public String toString() {
        return "AgentSessionSummary[" + this.id + ", " + this.lastActivity + "]";
    }
}
