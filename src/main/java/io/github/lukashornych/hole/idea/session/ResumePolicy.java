package io.github.lukashornych.hole.idea.session;

import io.github.lukashornych.hole.idea.agent.AgentKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Which agent session a launch starts in.
 *
 * @param mode      the policy
 * @param sessionId the session to resume for {@link Mode#RESUME}, {@code null} otherwise
 */
public record ResumePolicy(@NotNull Mode mode, @Nullable String sessionId) {

    /**
     * The policies.
     */
    public enum Mode {
        /** A new session. */
        NEW,
        /** The session chosen in the session popup. */
        RESUME,
        /** A restart: the session the exited attempt was running, when it can be resumed. */
        CONTINUE
    }

    public ResumePolicy {
        Objects.requireNonNull(mode, "mode");
        if ((mode == Mode.RESUME) != (sessionId != null)) {
            throw new IllegalArgumentException("A session ID belongs to RESUME only");
        }
    }

    @NotNull
    public static ResumePolicy newSession() {
        return new ResumePolicy(Mode.NEW, null);
    }

    @NotNull
    public static ResumePolicy resume(@NotNull String sessionId) {
        return new ResumePolicy(Mode.RESUME, sessionId);
    }

    @NotNull
    public static ResumePolicy continueCurrent() {
        return new ResumePolicy(Mode.CONTINUE, null);
    }

    /**
     * Returns {@code true} when the session ID has the shape of the agent's IDs (it reaches the agent's arguments).
     */
    boolean isValidFor(@NotNull AgentKind kind) {
        return this.sessionId == null || kind.isSessionId(this.sessionId);
    }
}
