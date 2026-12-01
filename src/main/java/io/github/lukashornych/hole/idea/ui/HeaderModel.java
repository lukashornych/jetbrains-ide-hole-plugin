package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.git.Worktree;
import io.github.lukashornych.hole.idea.git.WorktreeLister;
import io.github.lukashornych.hole.idea.model.InstanceInfo;
import io.github.lukashornych.hole.idea.session.SandboxSession;
import io.github.lukashornych.hole.idea.session.SessionPresentation;
import io.github.lukashornych.hole.idea.session.SessionState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * What the sandbox header shows, derived from a session snapshot without Swing so it can be tested.
 *
 * @param instanceId      instance ID; known from the start, because the plugin chooses it
 * @param debug           show the Debug Shell pill
 * @param pending         metadata has not arrived yet: show skeleton placeholders
 * @param metadata        metadata fields are known
 * @param docker          Docker-in-Docker sidecar shown: the staged value, otherwise Hole's
 * @param dockerStaged    {@code docker} is staged for the next restart and differs from what the sandbox runs with
 * @param dockerToggle    the Docker pill stages Docker-in-Docker toggled (only while RUNNING)
 * @param unrestricted    unrestricted network shown: the staged value, otherwise the start flag Hole reports (`-u`,
 *                        `flags.unrestricted` of `hole list`)
 * @param unrestrictedStaged {@code unrestricted} is staged for the next restart
 * @param networkToggle   the Network pill stages unrestricted network toggled (only while RUNNING)
 * @param globalUsed      the sandbox uses a global settings file (a `global(<path>)` label)
 * @param projectUsed     the sandbox uses a project settings file (a `project` or `project(<path>)` label)
 * @param settingsTooltip settings labels as in `hole list`, e.g. `global(~/.hole/settings.json)+project`
 * @param project         `main` for the main worktree of the IDE project's repository; any other checkout as its
 *                        parent and project folder with the checkout kind, e.g. `app-worktrees/fix (worktree)`,
 *                        `tools/lib (external)`; outside git the project folder name
 * @param projectPath     absolute project path (tooltip)
 * @param stopping        "Stopping for N s" or "Restarting for N s", {@code null} when not stopping
 * @param forceStop       offer Force Stop
 * @param forceStopCloses Force Stop closes the tab (not during a restart, which goes on after the kill)
 * @param restart         enable the toolbar Restart (while RUNNING or EXITED)
 * @param network         offer the Network window (only while RUNNING)
 * @param libraries       offer the Libraries window (only while RUNNING)
 * @param exited          "Exited with code N", {@code null} unless EXITED
 * @param apply           offer Apply: changes are staged and the sandbox runs (with metadata) or has exited
 */
public record HeaderModel(
    @NotNull String instanceId,
    boolean debug,
    boolean pending,
    boolean metadata,
    boolean docker,
    boolean dockerStaged,
    boolean dockerToggle,
    boolean unrestricted,
    boolean unrestrictedStaged,
    boolean networkToggle,
    boolean globalUsed,
    boolean projectUsed,
    @NotNull String settingsTooltip,
    @NotNull String project,
    @NotNull String projectPath,
    @Nullable String stopping,
    boolean forceStop,
    boolean forceStopCloses,
    boolean restart,
    boolean network,
    boolean libraries,
    @Nullable String exited,
    boolean apply
) {

    /** Shown when Hole reported no settings files. */
    static final String NO_SETTINGS = "none";
    /** Prefix of the global settings label: `global(<path>)` (`internal/sandbox/list.go`). */
    private static final String GLOBAL_LABEL = "global";
    /** The in-repo project settings label `project`, or `project(<path>)` for a `HOLE_PROJECT_SETTINGS_FILE` override. */
    private static final String PROJECT_LABEL = "project";

    /**
     * Builds the model without staged changes.
     */
    @NotNull
    public static HeaderModel of(@NotNull SandboxSession.Snapshot snapshot, boolean debug, @NotNull Checkout checkout, @NotNull Instant now) {
        return of(snapshot, debug, checkout, now, StagedChanges.none());
    }

    /**
     * Builds the model.
     *
     * @param snapshot session state
     * @param debug    the session runs a debug shell
     * @param checkout the git checkout the project directory lies in
     * @param now      current time (stopping timer)
     * @param staged   pill changes waiting for the next restart of the tab
     */
    @NotNull
    static HeaderModel of(
        @NotNull SandboxSession.Snapshot snapshot, boolean debug, @NotNull Checkout checkout, @NotNull Instant now,
        @NotNull StagedChanges staged
    ) {
        final InstanceInfo info = snapshot.info();
        final boolean alive = snapshot.state().isAlive();
        final boolean running = snapshot.state() == SessionState.RUNNING;
        final boolean exitedState = snapshot.state() == SessionState.EXITED;
        String stopping = null;
        boolean forceStop = false;
        if (snapshot.state() == SessionState.STOPPING && snapshot.stoppingSince() != null) {
            final Duration since = nonNegative(Duration.between(snapshot.stoppingSince(), now));
            stopping = (snapshot.restartPending() ? "Restarting for " : "Stopping for ") + since.toSeconds() + " s";
            forceStop = since.compareTo(SandboxSession.FORCE_STOP_AFTER) >= 0 && !snapshot.relaunching();
        }
        final String exited = exitedState
            ? "Exited with code " + snapshot.exitCode()
            : null;
        final boolean runningDocker = info != null && info.docker();
        final boolean runningUnrestricted = info != null && info.flags().unrestricted();
        return new HeaderModel(
            snapshot.instanceId(),
            debug,
            info == null && alive,
            info != null,
            info != null && staged.effectiveDocker(runningDocker),
            info != null && staged.effectiveDocker(runningDocker) != runningDocker,
            running && info != null,
            info != null && staged.effectiveUnrestricted(runningUnrestricted),
            info != null && staged.effectiveUnrestricted(runningUnrestricted) != runningUnrestricted,
            running && info != null,
            info != null && info.settings().stream().anyMatch(label -> label.startsWith(GLOBAL_LABEL + "(")),
            info != null && info.settings().stream().anyMatch(
                label -> label.equals(PROJECT_LABEL) || label.startsWith(PROJECT_LABEL + "(")),
            info == null ? "" : info.settingsLabel().isEmpty() ? NO_SETTINGS : info.settingsLabel(),
            info == null ? "" : projectLabel(info.projectPath(), checkout),
            info == null ? "" : info.projectPath(),
            stopping,
            forceStop,
            forceStop && !snapshot.restartPending(),
            running || exitedState,
            running,
            running,
            exited,
            !staged.isEmpty() && (running && info != null || exitedState)
        );
    }

    /**
     * Returns the tooltip of a Network or Docker pill, {@code null} for a plain label.
     *
     * @param option    the option the pill shows, e.g. `Docker-in-Docker`
     * @param shown     the value the pill shows (the staged target when staged)
     * @param staged    the value is staged and not applied yet
     * @param clickable a click stages the toggled value
     */
    @Nullable
    static String pillTooltip(@NotNull String option, boolean shown, boolean staged, boolean clickable) {
        if (staged) {
            final String text = "Not applied: the sandbox runs with " + option + " " + onOff(!shown) + ". Apply restarts it with "
                + option + " " + onOff(shown) + ".";
            return clickable ? text + " Click again to undo." : text;
        }
        return clickable ? "Click to turn " + option + " " + onOff(!shown) + " (applies on restart)" : null;
    }

    @NotNull
    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    /**
     * Returns `main` for the main worktree of the IDE project's repository; for any other checkout the project folder
     * prefixed with its parent folder, which usually tells the repository apart, followed by the checkout kind (e.g.
     * `app-worktrees/fix (worktree)`); outside git the project folder name.
     */
    @NotNull
    static String projectLabel(@NotNull String projectPath, @NotNull Checkout checkout) {
        if (projectPath.isEmpty()) {
            return "";
        }
        if (checkout == Checkout.MAIN) {
            return "main";
        }
        final Path path = Path.of(projectPath);
        final String folder = SessionPresentation.projectFolder(path);
        final Path parent = path.getParent();
        final String label = checkout != Checkout.NONE && parent != null && parent.getFileName() != null
            ? parent.getFileName() + "/" + folder
            : folder;
        return switch (checkout) {
            case NONE, MAIN -> label;
            case WORKTREE -> label + " (worktree)";
            case EXTERNAL -> label + " (external)";
            case EXTERNAL_WORKTREE -> label + " (external worktree)";
        };
    }

    /**
     * The git checkout a project directory lies in.
     */
    public enum Checkout {
        /** Not a git repository, git failed, or not known yet. */
        NONE,
        /** The main worktree of the IDE project's repository. */
        MAIN,
        /** A linked worktree of the IDE project's repository. */
        WORKTREE,
        /** The main worktree of another repository. */
        EXTERNAL,
        /** A linked worktree of another repository. */
        EXTERNAL_WORKTREE;

        /**
         * Decides the checkout of {@code directory} from the worktrees of its repository. The repository is the IDE
         * project's when the IDE project root lies in one of its worktrees (the IDE may itself be opened in a linked
         * one). Both paths must be real paths, as git prints them.
         */
        @NotNull
        public static Checkout of(@NotNull List<Worktree> worktrees, @NotNull Path directory, @NotNull Path ideProjectRoot) {
            final boolean linked = WorktreeLister.isLinked(worktrees, directory);
            final boolean own = worktrees.stream().anyMatch(worktree -> ideProjectRoot.startsWith(Path.of(worktree.path())));
            if (own) {
                return linked ? WORKTREE : MAIN;
            }
            return linked ? EXTERNAL_WORKTREE : EXTERNAL;
        }
    }

    @NotNull
    private static Duration nonNegative(@NotNull Duration duration) {
        return duration.isNegative() ? Duration.ZERO : duration;
    }
}
