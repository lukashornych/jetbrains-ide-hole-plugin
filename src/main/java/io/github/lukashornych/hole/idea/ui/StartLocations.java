package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.git.Worktree;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Where a favourite can start, in the order of the location popup: the IDE project root first, then every other
 * non-bare git worktree of the project, then <i>Open External Folder…</i> and the recent external folders. A worktree
 * starts at its top level, also when the IDE project is a sub-directory of its repository.
 */
final class StartLocations {

    private StartLocations() {
    }

    /** Label of the row that opens the folder chooser. */
    static final String OPEN_EXTERNAL = "Open External Folder…";
    /** Appended to the path of a recent folder that does not exist any more. */
    static final String NOT_FOUND = " (not found)";

    /**
     * Returns the locations without recent external folders.
     *
     * @param projectRoot IDE project root
     * @param worktrees   `git worktree list` of the project root (the main worktree included), empty when unknown
     */
    @NotNull
    static List<Location> of(@NotNull Path projectRoot, @NotNull List<Worktree> worktrees) {
        return of(projectRoot, worktrees, List.of(), path -> true);
    }

    /**
     * Returns the locations.
     *
     * @param projectRoot   IDE project root
     * @param worktrees     `git worktree list` of the project root (the main worktree included), empty when unknown
     * @param recentFolders recent external folders, most recent first
     * @param exists        whether a recent folder is still a directory; blocking for the real file system
     */
    @NotNull
    static List<Location> of(
        @NotNull Path projectRoot, @NotNull List<Worktree> worktrees, @NotNull List<String> recentFolders,
        @NotNull Predicate<Path> exists
    ) {
        final List<Location> locations = new ArrayList<>();
        locations.add(new Location(Kind.PROJECT_ROOT, "Project root", projectRoot.toString(), SandboxConfig.DEFAULT_PROJECT_PATH, false));
        final Path root = real(projectRoot);
        Worktree own = null;
        int ownLength = -1;
        for (Worktree worktree : worktrees) {
            final Path path = realOrNull(worktree.path());
            if (!worktree.bare() && path != null && root.startsWith(path) && path.getNameCount() > ownLength) {
                own = worktree;
                ownLength = path.getNameCount();
            }
        }
        for (Worktree worktree : worktrees) {
            if (worktree.bare() || worktree == own) {
                continue;
            }
            final String label;
            if (worktree.branch() != null) {
                label = worktree.branch();
            } else {
                final Path name = Path.of(worktree.path()).getFileName();
                label = name == null ? worktree.path() : name.toString();
            }
            locations.add(new Location(Kind.WORKTREE, label, worktree.path(), worktree.path(), false));
        }
        locations.add(new Location(Kind.OPEN_EXTERNAL, OPEN_EXTERNAL, "", "", false));
        for (String folder : recentFolders) {
            final Path path;
            try {
                path = Path.of(folder);
            } catch (InvalidPathException e) {
                continue;
            }
            final boolean missing = !exists.test(path);
            final Path name = path.getFileName();
            locations.add(new Location(
                Kind.RECENT_EXTERNAL, name == null ? folder : name.toString(), missing ? folder + NOT_FOUND : folder, folder, missing
            ));
        }
        return List.copyOf(locations);
    }

    /**
     * Returns {@code locations} without the recent external folder {@code projectPath}.
     */
    @NotNull
    static List<Location> withoutRecent(@NotNull List<Location> locations, @NotNull String projectPath) {
        return locations.stream()
            .filter(location -> location.kind() != Kind.RECENT_EXTERNAL || !location.projectPath().equals(projectPath))
            .toList();
    }

    /**
     * Git prints real paths, while the IDE project root may go through a symlink (e.g. `/var` → `/private/var` on
     * macOS).
     */
    @NotNull
    private static Path real(@NotNull Path path) {
        final Path normalized = path.toAbsolutePath().normalize();
        try {
            return normalized.toRealPath();
        } catch (IOException e) {
            return normalized;
        }
    }

    @Nullable
    private static Path realOrNull(@NotNull String path) {
        try {
            return real(Path.of(path));
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * The section of the popup a location belongs to.
     */
    enum Kind { PROJECT_ROOT, WORKTREE, OPEN_EXTERNAL, RECENT_EXTERNAL }

    /**
     * One choice.
     *
     * @param kind        what the row is
     * @param label       <i>Project root</i>, the branch of a worktree (its folder name when detached), the folder name
     *                    of a recent external folder, or {@link #OPEN_EXTERNAL}
     * @param secondary   absolute directory, shown in grey (with {@link #NOT_FOUND} for a missing folder); empty for
     *                    {@link Kind#OPEN_EXTERNAL}
     * @param projectPath the project path to start with: `.` for the project root, the absolute path otherwise; empty
     *                    for {@link Kind#OPEN_EXTERNAL}, which asks for it
     * @param missing     a recent external folder that is not a directory any more
     */
    record Location(@NotNull Kind kind, @NotNull String label, @NotNull String secondary, @NotNull String projectPath, boolean missing) {
    }
}
