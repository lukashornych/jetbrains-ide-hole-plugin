package io.github.lukashornych.hole.idea.session;

import io.github.lukashornych.hole.idea.model.InstanceInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The tabs a note can go to: running agents ({@link SandboxSession#isRunningAgent()}), not Debug Shells and not
 * starting, stopping or exited tabs.
 */
public final class NoteTargets {

    private NoteTargets() {
    }

    /**
     * Returns the targets among the sessions, in their order.
     */
    @NotNull
    public static List<Target> of(@NotNull List<SandboxSession> sessions) {
        final List<Target> targets = new ArrayList<>();
        for (SandboxSession session : sessions) {
            if (!session.isRunningAgent()) {
                continue;
            }
            final SandboxSession.Snapshot snapshot = session.snapshot();
            final SandboxSession.Launch launch = session.launch();
            final InstanceInfo info = snapshot.info();
            final String directory = info != null && !info.projectPath().isEmpty()
                ? info.projectPath()
                : launch.projectDirectory().toString();
            targets.add(new Target(session, snapshot.instanceId(), label(launch, snapshot), directory));
        }
        return List.copyOf(targets);
    }

    /**
     * Returns the target to preselect: the one of the selected session when it is a target, else the first;
     * {@code null} without targets.
     */
    @Nullable
    public static Target preselect(@NotNull List<Target> targets, @Nullable SandboxSession selected) {
        for (Target target : targets) {
            if (target.session() == selected) {
                return target;
            }
        }
        return targets.isEmpty() ? null : targets.get(0);
    }

    /**
     * {@code agent · title · ID — folder}, the title only once the agent set one.
     */
    @NotNull
    static String label(@NotNull SandboxSession.Launch launch, @NotNull SandboxSession.Snapshot snapshot) {
        final String title = SessionPresentation.cleanTitle(snapshot.agentTitle());
        return launch.config().agentSpec()
            + (title.isEmpty() ? "" : SessionPresentation.SEPARATOR + title)
            + SessionPresentation.SEPARATOR + snapshot.instanceId()
            + " — " + SessionPresentation.projectFolder(launch.projectDirectory());
    }

    /**
     * A tab a note can go to.
     *
     * @param session          the session of the tab
     * @param instanceId       its instance ID when the list was taken; a send to another one is refused
     * @param label            what the dialog shows
     * @param projectDirectory the directory references are made relative to
     */
    public record Target(
        @NotNull SandboxSession session, @NotNull String instanceId, @NotNull String label, @NotNull String projectDirectory
    ) {
    }
}
