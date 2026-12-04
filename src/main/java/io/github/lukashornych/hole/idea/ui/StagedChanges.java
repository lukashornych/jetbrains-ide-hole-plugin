package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.session.SessionPresentation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Options clicked on the Network and Docker pills of a sandbox header, waiting for the next restart of the tab.
 * An entry is only ever a change: toggling back to the value the sandbox runs with drops it.
 *
 * @param docker       Docker-in-Docker the next start gets, {@code null} when not staged
 * @param unrestricted unrestricted network the next start gets, {@code null} when not staged
 */
record StagedChanges(@Nullable Boolean docker, @Nullable Boolean unrestricted) {

    private static final StagedChanges NONE = new StagedChanges(null, null);

    /**
     * Returns the empty staging.
     */
    @NotNull
    static StagedChanges none() {
        return NONE;
    }

    /**
     * Returns {@code true} when nothing is staged.
     */
    boolean isEmpty() {
        return this.docker == null && this.unrestricted == null;
    }

    /**
     * Toggles Docker-in-Docker.
     *
     * @param running the value the sandbox runs with, as Hole reports it
     */
    @NotNull
    StagedChanges toggleDocker(boolean running) {
        final boolean target = !effectiveDocker(running);
        return new StagedChanges(target == running ? null : target, this.unrestricted);
    }

    /**
     * Toggles unrestricted network.
     *
     * @param running the value the sandbox runs with, as Hole reports it
     */
    @NotNull
    StagedChanges toggleUnrestricted(boolean running) {
        final boolean target = !effectiveUnrestricted(running);
        return new StagedChanges(this.docker, target == running ? null : target);
    }

    /**
     * Returns the Docker-in-Docker value the header shows: the staged one, or {@code running}.
     */
    boolean effectiveDocker(boolean running) {
        return this.docker == null ? running : this.docker;
    }

    /**
     * Returns the unrestricted network value the header shows: the staged one, or {@code running}.
     */
    boolean effectiveUnrestricted(boolean running) {
        return this.unrestricted == null ? running : this.unrestricted;
    }

    /**
     * Returns the staged changes in the order of the header pills: network first, then Docker.
     */
    @NotNull
    List<SessionPresentation.RestartChange> changes() {
        final List<SessionPresentation.RestartChange> changes = new ArrayList<>(2);
        if (this.unrestricted != null) {
            changes.add(this.unrestricted ? SessionPresentation.RestartChange.UNRESTRICTED_ON : SessionPresentation.RestartChange.UNRESTRICTED_OFF);
        }
        if (this.docker != null) {
            changes.add(this.docker ? SessionPresentation.RestartChange.DOCKER_ON : SessionPresentation.RestartChange.DOCKER_OFF);
        }
        return List.copyOf(changes);
    }

    /**
     * Returns the configuration the next start uses.
     */
    @NotNull
    SandboxConfig apply(@NotNull SandboxConfig config) {
        SandboxConfig result = config;
        if (this.docker != null) {
            result = result.withWithDocker(this.docker);
        }
        if (this.unrestricted != null) {
            result = result.withUnrestrictedNetwork(this.unrestricted);
        }
        return result;
    }

    /**
     * Drops the entries a newly started configuration already has. A restart may be refused or retried, so the
     * staging is reconciled with what actually started instead of being cleared when the restart is requested.
     */
    @NotNull
    StagedChanges without(@NotNull SandboxConfig started) {
        return new StagedChanges(
            this.docker != null && this.docker == started.withDocker() ? null : this.docker,
            this.unrestricted != null && this.unrestricted == started.unrestrictedNetwork() ? null : this.unrestricted
        );
    }
}
