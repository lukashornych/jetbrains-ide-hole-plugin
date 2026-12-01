package io.github.lukashornych.hole.idea.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.ListPopup;
import com.intellij.openapi.vfs.VirtualFile;
import io.github.lukashornych.hole.idea.git.Worktree;
import io.github.lukashornych.hole.idea.git.WorktreeLister;
import io.github.lukashornych.hole.idea.hole.HoleSettingsLocator;
import io.github.lukashornych.hole.idea.model.Favourite;
import io.github.lukashornych.hole.idea.process.CliException;
import io.github.lukashornych.hole.idea.process.CliRunner;
import io.github.lukashornych.hole.idea.session.SandboxSessionManager;
import io.github.lukashornych.hole.idea.storage.RecentExternalFolders;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.SwingConstants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Starts a favourite (favourites popup, empty start page). A favourite with a stored project path starts there at
 * once; otherwise, or when that path does not exist on this machine, the popup <i>Start '&lt;name&gt;' in</i> asks
 * where: <i>Project root</i> (first and selected), the git worktrees of the project, and an <i>External</i> section
 * with <i>Open External Folder…</i> and the recent external folders ({@link RecentExternalFolders}). The worktrees and
 * the existence of the recent folders are looked up anew for every start, on a pooled thread.
 *
 * <p>The popup is an action group popup, because only that offers titled separators, grey secondary text and inline
 * row buttons through public API. Clicking the inline X of a recent folder closes the popup like any action; it is
 * then re-opened through the same placement from the already computed locations.</p>
 */
final class FavouriteStarter {

    private static final Logger LOG = Logger.getInstance(FavouriteStarter.class);

    private FavouriteStarter() {
    }

    /**
     * Starts the favourite at its stored path, or lists the locations in the background and asks where. Called on the
     * EDT.
     *
     * @param favourite what to start
     * @param debug     open a debug shell instead of the agent; decided by the click on the favourite
     * @param placement shows the location popup, e.g. underneath the component the favourite was chosen from
     */
    static void start(@NotNull Project project, @NotNull Favourite favourite, boolean debug, @NotNull Consumer<ListPopup> placement) {
        final Path projectRoot = SandboxSessionManager.getInstance(project).projectRoot();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final String stored = favourite.projectPath();
            if (!stored.isBlank()) {
                final String direct = storedStartPath(stored, projectRoot, CliRunner.SHELL_ENVIRONMENT.get(), Files::isDirectory);
                if (direct != null) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (!project.isDisposed()) {
                            start(project, favourite, debug, direct);
                        }
                    }, ModalityState.nonModal());
                    return;
                }
            }
            final List<StartLocations.Location> locations = StartLocations.of(
                projectRoot, worktrees(projectRoot), RecentExternalFolders.getInstance().list(), Files::isDirectory
            );
            ApplicationManager.getApplication().invokeLater(() -> {
                if (project.isDisposed()) {
                    return;
                }
                if (!stored.isBlank()) {
                    new HoleNotifications(project).favouritePathMissing(stored, favourite.name());
                }
                showPopup(project, favourite, debug, placement, locations);
            }, ModalityState.nonModal());
        });
    }

    /**
     * Returns the project path a favourite with a stored path starts with, or {@code null} when the stored path is
     * not a directory here (then the location is asked). Relative paths are resolved against the IDE project root and
     * `~` against the home directory of the user's shell; a path starting with `~` is returned expanded, because Hole
     * gets it without a shell, any other one as stored (so `.` stays `.` in the command).
     *
     * @param stored      the favourite's project path, not blank
     * @param env         environment of the user's shell (`HOME`)
     * @param isDirectory blocking for the real file system
     */
    @Nullable
    static String storedStartPath(
        @NotNull String stored, @NotNull Path projectRoot, @NotNull Map<String, String> env, @NotNull Predicate<Path> isDirectory
    ) {
        final Optional<Path> directory = new HoleSettingsLocator(() -> env).resolveProjectDirectory(projectRoot, stored);
        if (directory.isEmpty() || !isDirectory.test(directory.get())) {
            return null;
        }
        return stored.trim().startsWith("~") ? directory.get().toString() : stored.trim();
    }

    @NotNull
    private static List<Worktree> worktrees(@NotNull Path projectRoot) {
        try {
            return new WorktreeLister(new CliRunner(CliRunner.SHELL_ENVIRONMENT)).list(projectRoot);
        } catch (CliException e) {
            // not a git repository, or git missing: no worktree section
            LOG.debug("No worktrees for " + projectRoot + ": " + e.getMessage());
            return List.of();
        } catch (RuntimeException e) {
            // a click must still offer the project root when listing fails unexpectedly
            LOG.warn("Could not list worktrees for " + projectRoot, e);
            return List.of();
        }
    }

    private static void showPopup(
        @NotNull Project project, @NotNull Favourite favourite, boolean debug, @NotNull Consumer<ListPopup> placement,
        @NotNull List<StartLocations.Location> locations
    ) {
        final Context context = new Context(project, favourite, debug, placement, locations);
        final DefaultActionGroup group = new DefaultActionGroup();
        StartLocations.Kind previous = null;
        for (StartLocations.Location location : locations) {
            if (location.kind() == StartLocations.Kind.WORKTREE && previous != StartLocations.Kind.WORKTREE) {
                group.add(Separator.create("Worktrees"));
            } else if (location.kind() == StartLocations.Kind.OPEN_EXTERNAL) {
                group.add(Separator.create("External"));
            }
            group.add(new LocationAction(context, location));
            previous = location.kind();
        }
        final ListPopup popup = JBPopupFactory.getInstance().createActionGroupPopup(
            "Start '" + favourite.name() + "' in", group, SimpleDataContext.getProjectContext(project),
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, false
        );
        if (debug) {
            popup.setAdText("Debug Shell", SwingConstants.LEFT);
        }
        placement.accept(popup);
    }

    private static void start(@NotNull Project project, @NotNull Favourite favourite, boolean debug, @NotNull String projectPath) {
        SandboxStarter.start(project, favourite.config().withProjectPath(projectPath), debug, null);
    }

    /**
     * Opens the folder chooser and starts in the chosen folder, which becomes the most recent external folder.
     */
    private static void openExternal(@NotNull Context context) {
        final VirtualFile chosen = FileChooser.chooseFile(
            FileChooserDescriptorFactory.singleDir().withTitle("Start '" + context.favourite().name() + "' in Folder"),
            context.project(), null
        );
        if (chosen == null) {
            return;
        }
        final String path = Path.of(chosen.getPath()).toAbsolutePath().normalize().toString();
        RecentExternalFolders.getInstance().add(path);
        start(context.project(), context.favourite(), context.debug(), path);
    }

    /**
     * Starts in a recent external folder after checking off the EDT that it still exists; the launch would otherwise
     * fall back to the project root without a word.
     */
    private static void startRecent(@NotNull Context context, @NotNull String path) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final boolean exists = Files.isDirectory(Path.of(path));
            ApplicationManager.getApplication().invokeLater(() -> {
                if (context.project().isDisposed()) {
                    return;
                }
                if (!exists) {
                    new HoleNotifications(context.project()).externalFolderMissing(path);
                    return;
                }
                RecentExternalFolders.getInstance().add(path);
                start(context.project(), context.favourite(), context.debug(), path);
            }, ModalityState.nonModal());
        });
    }

    /**
     * What a popup was opened for; kept to re-open it after a recent folder was removed.
     */
    private record Context(
        @NotNull Project project, @NotNull Favourite favourite, boolean debug, @NotNull Consumer<ListPopup> placement,
        @NotNull List<StartLocations.Location> locations
    ) {
    }

    /**
     * One row of the location popup. Shift is not read here: the click on the favourite already decided the mode.
     */
    private static final class LocationAction extends DumbAwareAction {
        private final Context context;
        private final StartLocations.Location location;
        private final RemoveRecentAction remove;

        private LocationAction(@NotNull Context context, @NotNull StartLocations.Location location) {
            this.context = context;
            this.location = location;
            this.remove = location.kind() == StartLocations.Kind.RECENT_EXTERNAL ? new RemoveRecentAction(context, location) : null;
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            // no mnemonic parsing: folder and branch names contain `_`
            event.getPresentation().setText(this.location.label(), false);
            if (this.location.kind() == StartLocations.Kind.OPEN_EXTERNAL) {
                event.getPresentation().setIcon(AllIcons.Nodes.Folder);
            }
            if (!this.location.secondary().isEmpty()) {
                event.getPresentation().putClientProperty(ActionUtil.SECONDARY_TEXT, this.location.secondary());
            }
            if (this.remove != null) {
                event.getPresentation().putClientProperty(ActionUtil.INLINE_ACTIONS, List.of(this.remove));
            }
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            // reads only data computed before the popup opened
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            switch (this.location.kind()) {
                case PROJECT_ROOT, WORKTREE ->
                    start(this.context.project(), this.context.favourite(), this.context.debug(), this.location.projectPath());
                case OPEN_EXTERNAL -> openExternal(this.context);
                case RECENT_EXTERNAL -> startRecent(this.context, this.location.projectPath());
            }
        }
    }

    /**
     * The inline X of a recent external folder: forgets it and re-opens the popup without the row.
     */
    private static final class RemoveRecentAction extends DumbAwareAction {
        private final Context context;
        private final StartLocations.Location location;

        private RemoveRecentAction(@NotNull Context context, @NotNull StartLocations.Location location) {
            super("Remove from Recent Folders", "Remove from Recent Folders", AllIcons.Actions.Close);
            this.context = context;
            this.location = location;
            getTemplatePresentation().putClientProperty(ActionUtil.ALWAYS_VISIBLE_INLINE_ACTION, true);
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            event.getPresentation().putClientProperty(ActionUtil.ALWAYS_VISIBLE_INLINE_ACTION, true);
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            RecentExternalFolders.getInstance().remove(this.location.projectPath());
            final List<StartLocations.Location> remaining = StartLocations.withoutRecent(this.context.locations(), this.location.projectPath());
            // the popup closes after the action; open the new one once it is gone
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!this.context.project().isDisposed()) {
                    showPopup(this.context.project(), this.context.favourite(), this.context.debug(), this.context.placement(), remaining);
                }
            }, ModalityState.nonModal());
        }
    }
}
