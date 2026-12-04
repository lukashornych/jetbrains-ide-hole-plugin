package io.github.lukashornych.hole.idea.session;

import io.github.lukashornych.hole.idea.agent.AgentHome;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * Session tracking of a launch: present only when it is active, i.e. Hole has `settings resolve`, the user agreed for
 * this agent, a mount brings the agent's folder from the host, the agent arguments do not conflict and the launch is
 * not a debug shell. Holds only facts derived from the resolved settings, never the settings themselves.
 *
 * @param kind   the agent
 * @param home   where the agent's sessions are on the host
 * @param policy which session the launch starts in
 */
public record SessionTracking(@NotNull AgentKind kind, @NotNull AgentHome home, @NotNull ResumePolicy policy) {

    public SessionTracking {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(home, "home");
        Objects.requireNonNull(policy, "policy");
        if (home.kind() != kind || !policy.isValidFor(kind)) {
            throw new IllegalArgumentException("Session tracking of " + kind + " with a home or a session of another agent");
        }
    }

    /**
     * Returns the same tracking with another policy.
     */
    @NotNull
    public SessionTracking withPolicy(@NotNull ResumePolicy policy) {
        return new SessionTracking(this.kind, this.home, policy);
    }
}
