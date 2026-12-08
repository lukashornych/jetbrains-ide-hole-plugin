package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleVersion;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * When the consent and the older-Hole notice are shown, and their texts.
 */
class SessionTrackingConsentTest {

    private static final HoleCapability RECENT = new HoleCapability(HoleCapability.Status.SUPPORTED, Path.of("/h"), "", HoleVersion.RESOLVE);
    private static final HoleCapability OLD = new HoleCapability(HoleCapability.Status.SUPPORTED, Path.of("/h"), "", HoleVersion.MINIMUM);

    @Test
    void askedOnlyWithResolveNoAnswerAHomeAndNoDebugShell() {
        for (boolean resolve : new boolean[]{true, false}) {
            for (Boolean stored : new Boolean[]{null, true, false}) {
                for (boolean home : new boolean[]{true, false}) {
                    for (boolean debug : new boolean[]{true, false}) {
                        assertEquals(resolve && stored == null && home && !debug,
                            SessionTrackingConsent.shouldAsk(resolve, stored, home, debug),
                            "resolve " + resolve + ", stored " + stored + ", home " + home + ", debug " + debug);
                    }
                }
            }
        }
    }

    @Test
    void olderHoleNoticeOnceForASupportedHoleWithoutResolve() {
        assertTrue(SessionTrackingConsent.shouldShowOlderHoleNotice(OLD, false, false));
        assertFalse(SessionTrackingConsent.shouldShowOlderHoleNotice(OLD, true, false), "dismissed");
        assertFalse(SessionTrackingConsent.shouldShowOlderHoleNotice(OLD, false, true), "shown in this IDE run");
        assertFalse(SessionTrackingConsent.shouldShowOlderHoleNotice(RECENT, false, false));
        assertFalse(SessionTrackingConsent.shouldShowOlderHoleNotice(
            new HoleCapability(HoleCapability.Status.UNSUPPORTED, Path.of("/h"), "", new HoleVersion(2, 5, 0, false)), false, false),
            "too old: the update notice instead");
        assertFalse(SessionTrackingConsent.shouldShowOlderHoleNotice(new HoleCapability(HoleCapability.Status.NOT_FOUND, null, ""), false, false));
    }

    @Test
    void recheckTellsWhatTheProbeFound() {
        assertEquals("Session tracking will be offered at the next start of Claude Code or Codex.", SessionTrackingConsent.recheckResult(RECENT));
        assertEquals("Still Hole 2.6.0.", SessionTrackingConsent.recheckResult(OLD));
    }

    @Test
    void texts() {
        assertEquals("Track Claude Code sessions in Hole sandboxes?", SessionTrackingConsent.question(AgentKind.CLAUDE));
        assertFalse(SessionTrackingConsent.reason(AgentKind.CLAUDE).contains("trust"));
        assertTrue(SessionTrackingConsent.reason(AgentKind.CODEX).contains("Codex will ask you once to trust this hook."));
        assertTrue(SessionTrackingConsent.reason(AgentKind.CODEX).contains("Settings | Tools | Hole"));
        assertEquals("Agent session tracking needs Hole 2.8.0 or newer. Run `hole update`.", SessionTrackingConsent.OLDER_HOLE_NOTICE);
        assertEquals("Cannot start 'claude:x' in 'demo': unknown profile 'x'",
            SessionTrackingConsent.resolveFailed("claude:x", "demo", "unknown profile 'x'", false));
        assertEquals("Cannot restart 'claude' in 'demo': Hole gave no reason.", SessionTrackingConsent.resolveFailed("claude", "demo", "", true));
    }
}
