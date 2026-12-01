package io.github.lukashornych.hole.idea.model;

import lombok.With;
import org.jetbrains.annotations.NotNull;

/**
 * A named, stored sandbox configuration that can be started from the favourites popup. Its config always holds `.`;
 * where it starts is {@code projectPath}, or, when that is empty, chosen at every start (the project root, a git
 * worktree or an external folder).
 *
 * @param name        name shown in the favourites popup
 * @param scope       where the favourite is stored
 * @param config      the sandbox configuration to start
 * @param projectPath the project path as typed (relative to the IDE project root, absolute, or starting with `~`);
 *                    empty to choose the location at every start
 */
@With
public record Favourite(
    @NotNull String name,
    @NotNull FavouriteScope scope,
    @NotNull SandboxConfig config,
    @NotNull String projectPath
) {

    public Favourite {
        config = config.withProjectPath(SandboxConfig.DEFAULT_PROJECT_PATH);
        projectPath = projectPath.trim();
    }

    /**
     * A favourite that chooses its location at every start.
     */
    public Favourite(@NotNull String name, @NotNull FavouriteScope scope, @NotNull SandboxConfig config) {
        this(name, scope, config, "");
    }
}
