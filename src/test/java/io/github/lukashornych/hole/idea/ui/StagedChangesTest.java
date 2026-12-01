package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.session.SessionPresentation.RestartChange;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pill clicks stage changes relative to the running values; toggling back removes them.
 */
class StagedChangesTest {

    @Test
    void toggleTwiceReturnsToEmpty() {
        final StagedChanges docker = StagedChanges.none().toggleDocker(false);
        assertFalse(docker.isEmpty());
        assertTrue(docker.toggleDocker(false).isEmpty(), "no staged-but-equal state");
        assertTrue(StagedChanges.none().toggleUnrestricted(true).toggleUnrestricted(true).isEmpty());
    }

    @Test
    void toggleIsRelativeToTheRunningValue() {
        assertEquals(new StagedChanges(true, null), StagedChanges.none().toggleDocker(false));
        assertEquals(new StagedChanges(false, null), StagedChanges.none().toggleDocker(true));
        assertEquals(new StagedChanges(null, true), StagedChanges.none().toggleUnrestricted(false));
        assertEquals(new StagedChanges(null, false), StagedChanges.none().toggleUnrestricted(true));
    }

    @Test
    void effectiveValues() {
        final StagedChanges staged = new StagedChanges(true, null);
        assertTrue(staged.effectiveDocker(false));
        assertFalse(staged.effectiveUnrestricted(false), "not staged: the running value");
        assertTrue(staged.effectiveUnrestricted(true));
    }

    @Test
    void changesInPillOrderNetworkFirst() {
        assertEquals(List.of(), StagedChanges.none().changes());
        assertEquals(List.of(RestartChange.UNRESTRICTED_ON, RestartChange.DOCKER_OFF), new StagedChanges(false, true).changes());
        assertEquals(List.of(RestartChange.DOCKER_ON), new StagedChanges(true, null).changes());
        assertEquals(List.of(RestartChange.UNRESTRICTED_OFF), new StagedChanges(null, false).changes());
    }

    @Test
    void applySetsStagedFlagsAndKeepsTheRest() {
        final SandboxConfig config = SandboxConfig.defaults().withProfile("research").withTrustProject(true);
        assertEquals(config.withWithDocker(true).withUnrestrictedNetwork(true), new StagedChanges(true, true).apply(config));
        assertEquals(config, StagedChanges.none().apply(config));
        assertEquals(config.withWithDocker(true), new StagedChanges(null, false).apply(config.withWithDocker(true).withUnrestrictedNetwork(true))
            .withUnrestrictedNetwork(false));
    }

    @Test
    void withoutDropsWhatTheStartedConfigurationHas() {
        final StagedChanges staged = new StagedChanges(true, true);
        assertTrue(staged.without(SandboxConfig.defaults().withWithDocker(true).withUnrestrictedNetwork(true)).isEmpty());
        assertEquals(new StagedChanges(null, true), staged.without(SandboxConfig.defaults().withWithDocker(true)),
            "a retry with the old configuration keeps what it did not apply");
        assertEquals(staged, staged.without(SandboxConfig.defaults()));
    }
}
