package io.github.lukashornych.hole.idea.session;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/**
 * Decides at the spawn which session a launch resumes; the pure part of a restart into the current session.
 */
final class ResumeDecision {

    private ResumeDecision() {
    }

    /**
     * @param policy            the policy of the launch
     * @param exitedSession     the session the exited attempt was running last (its last hook event, otherwise the
     *                          session it was started to resume), {@code null} when none or no attempt exited
     * @param exitedResumeFailed the exited attempt resumed a session and then exited non-zero by itself
     * @param hasConversation   whether resuming a session would find a conversation of this project
     * @return the session to resume, {@code null} for a new session
     */
    @Nullable
    static String resumeId(
        @NotNull ResumePolicy policy, @Nullable String exitedSession, boolean exitedResumeFailed,
        @NotNull Predicate<String> hasConversation
    ) {
        return switch (policy.mode()) {
            case NEW -> null;
            case RESUME -> policy.sessionId();
            case CONTINUE -> exitedResumeFailed || exitedSession == null || !hasConversation.test(exitedSession)
                ? null
                : exitedSession;
        };
    }
}
