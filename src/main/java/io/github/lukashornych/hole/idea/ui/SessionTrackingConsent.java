package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleVersion;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The decisions and texts of the session tracking consent, the settings page group and the notice for an older Hole;
 * free of Swing, so they are tested with plain JUnit.
 */
public final class SessionTrackingConsent {

    /** Title of the notice for a Hole without `settings resolve`. */
    public static final String OLDER_HOLE_TITLE = "Agent session tracking";
    /** The notice for a Hole without `settings resolve`. */
    public static final String OLDER_HOLE_NOTICE =
        "Agent session tracking needs Hole " + HoleVersion.RESOLVE + " or newer. Run `hole update`.";
    /** The answer to <i>I have updated</i> with a new enough Hole. */
    public static final String OLDER_HOLE_UPDATED = "Session tracking will be offered at the next start of Claude Code or Codex.";
    /** The hint of the disabled settings with an older Hole. */
    public static final String NEEDS_NEWER_HOLE = "Needs Hole " + HoleVersion.RESOLVE + " or newer.";
    /** The button that allows tracking. */
    public static final String TRACK = "Track Sessions";
    /** The button that declines it. */
    public static final String NOT_NOW = "Not Now";

    private SessionTrackingConsent() {
    }

    /**
     * Returns {@code true} when the consent question is asked at a start: Hole has `settings resolve`, the user has not
     * answered for this agent yet, a mount brings the agent's folder from the host (otherwise there is nothing to
     * track), and it is not a debug shell.
     */
    public static boolean shouldAsk(boolean supportsResolve, @Nullable Boolean stored, boolean agentHomeFound, boolean debug) {
        return supportsResolve && stored == null && agentHomeFound && !debug;
    }

    /**
     * Returns {@code true} when the notice for an older Hole is shown: a Hole the plugin supports but without
     * `settings resolve` (a too old one gets the update notice instead), not dismissed for good, and not shown in
     * this IDE run yet.
     */
    public static boolean shouldShowOlderHoleNotice(@NotNull HoleCapability capability, boolean dismissed, boolean shownThisRun) {
        return capability.isSupported() && !capability.supportsResolve() && !dismissed && !shownThisRun;
    }

    /**
     * Returns the answer to <i>I have updated</i> after a new probe.
     */
    @NotNull
    public static String recheckResult(@NotNull HoleCapability capability) {
        if (capability.supportsResolve()) {
            return OLDER_HOLE_UPDATED;
        }
        return capability.version() == null
            ? "Hole could not be checked: " + (capability.message().isBlank() ? "no version found." : capability.message())
            : "Still Hole " + capability.version() + ".";
    }

    /**
     * Returns the title of the consent dialog, e.g. <i>Track Claude Code sessions in Hole sandboxes?</i>.
     */
    @NotNull
    public static String question(@NotNull AgentKind kind) {
        return "Track " + kind.displayName() + " sessions in Hole sandboxes?";
    }

    /**
     * Returns the reason shown in the consent dialog.
     */
    @NotNull
    public static String reason(@NotNull AgentKind kind) {
        final String reason = "The plugin reads the session files of " + kind.displayName()
            + " to offer them when a sandbox starts, and adds a hook that reports the current session, so a Restart "
            + "can continue it.";
        final String trust = kind == AgentKind.CODEX ? " Codex will ask you once to trust this hook." : "";
        return reason + trust + " You can change this later in Settings | Tools | Hole.";
    }

    /**
     * Returns the label of the checkbox on the settings page.
     */
    @NotNull
    public static String checkbox(@NotNull AgentKind kind) {
        return "Track " + kind.displayName() + " sessions";
    }

    /**
     * Returns the one-line reason under the checkbox.
     */
    @NotNull
    public static String checkboxHint(@NotNull AgentKind kind) {
        final String hint = "Offers its sessions at start and continues the current one on Restart; reads its session "
            + "files and adds a SessionStart hook.";
        return kind == AgentKind.CODEX ? hint + " Codex asks once to trust the hook." : hint;
    }

    /**
     * Returns the text of the balloon for settings Hole refused.
     */
    @NotNull
    public static String resolveFailed(@NotNull String agentSpec, @NotNull String project, @NotNull String message, boolean restart) {
        return (restart ? "Cannot restart '" : "Cannot start '") + agentSpec + "' in '" + project + "': "
            + (message.isBlank() ? "Hole gave no reason." : message);
    }
}
