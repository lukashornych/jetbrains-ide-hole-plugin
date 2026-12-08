package io.github.lukashornych.hole.idea.agent;

import io.github.lukashornych.hole.idea.hole.HolePaths;
import io.github.lukashornych.hole.idea.model.ResolvedSettings;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Where on the host the agent of a sandbox keeps its sessions: the host folder that the sandbox's mounts put at the
 * agent's sessions folder, so the plugin offers exactly the sessions the sandbox can resume.
 *
 * <p>Mirrors Hole's mount rules (`internal/sandbox/mounts.go`): the agent's folder in the container is `~/.claude` /
 * `~/.codex` unless `environment` sets `CLAUDE_CONFIG_DIR` / `CODEX_HOME` to a non-empty value (expanded like Hole's
 * `expandContainerValue`; only an absolute result counts, as in Hole's `sandboxClaudeConfigFile`). Every `files.include` and `libraries` entry and the project mount whose container path is
 * that folder, a parent of it or a folder below it that still covers the sessions is a candidate; the longest
 * container path wins, because that mount is the one in effect (Hole rejects only two mounts on one target). A host
 * path that does not exist mounts nothing, as Hole skips it (a library also needs a directory). No candidate → the
 * sessions do not survive the sandbox and nothing is tracked.</p>
 *
 * @param kind         the agent
 * @param sessions     host folder that is the agent's sessions folder in the sandbox (`projects` or `sessions`)
 * @param sessionIndex host path of Codex's `session_index.jsonl`, {@code null} for Claude or when no mount covers it
 */
public record AgentHome(@NotNull AgentKind kind, @NotNull Path sessions, @Nullable Path sessionIndex) {

    /** Codex's file of the names the user gave threads. */
    static final String CODEX_SESSION_INDEX = "session_index.jsonl";

    public AgentHome {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(sessions, "sessions");
    }

    /**
     * Finds the host folder of the agent's sessions.
     *
     * @param settings         what `hole settings resolve` printed for the sandbox
     * @param kind             the agent
     * @param projectDirectory the project directory as Hole resolves it (absolute, symlinks resolved)
     * @param environment      the environment of the start
     */
    @NotNull
    public static Optional<AgentHome> find(
        @NotNull ResolvedSettings settings, @NotNull AgentKind kind, @NotNull Path projectDirectory,
        @NotNull Map<String, String> environment
    ) {
        final Path home = HolePaths.home(environment);
        final Optional<Path> agentFolder = agentFolder(settings, kind, projectDirectory, home, environment);
        if (agentFolder.isEmpty()) {
            return Optional.empty();
        }
        final List<Mount> mounts = mounts(settings, projectDirectory, home, environment);
        final Optional<Path> sessions = hostPath(mounts, agentFolder.get().resolve(kind.sessionsFolder()));
        if (sessions.isEmpty()) {
            return Optional.empty();
        }
        final Path index = kind == AgentKind.CODEX
            ? hostPath(mounts, agentFolder.get().resolve(CODEX_SESSION_INDEX)).orElse(null)
            : null;
        return Optional.of(new AgentHome(kind, sessions.get(), index));
    }

    /**
     * Returns the agent's folder in the container.
     */
    @NotNull
    static Optional<Path> agentFolder(
        @NotNull ResolvedSettings settings, @NotNull AgentKind kind, @NotNull Path projectDirectory, @NotNull Path home,
        @NotNull Map<String, String> environment
    ) {
        final String override = settings.environment().get(kind.overrideVariable());
        if (override == null || override.isEmpty()) {
            // empty counts as unset, like Hole's `sandboxClaudeConfigFile`
            return Optional.of(home.resolve(kind.folderName()));
        }
        final String expanded = HolePaths.expandContainerValue(override, home, environment);
        if (!expanded.startsWith("/") || expanded.contains("$")) {
            // an undefined variable or a relative path: Hole does not interpret it either, so neither does the plugin
            return Optional.empty();
        }
        return HolePaths.resolveContainerPath(expanded, projectDirectory, home, environment);
    }

    /**
     * Returns the host path that the mount in effect puts at a container path.
     */
    @NotNull
    private static Optional<Path> hostPath(@NotNull List<Mount> mounts, @NotNull Path target) {
        Mount best = null;
        for (Mount mount : mounts) {
            if (target.startsWith(mount.container())
                && (best == null || mount.container().getNameCount() > best.container().getNameCount())) {
                best = mount;
            }
        }
        return best == null ? Optional.empty() : Optional.of(best.host().resolve(best.container().relativize(target)));
    }

    @NotNull
    private static List<Mount> mounts(
        @NotNull ResolvedSettings settings, @NotNull Path projectDirectory, @NotNull Path home,
        @NotNull Map<String, String> environment
    ) {
        final List<Mount> mounts = new ArrayList<>();
        mounts.add(new Mount(projectDirectory, projectDirectory));
        // includes before libraries: Hole mounts the first entry of a target and skips a later one
        settings.includes().forEach((rawHost, rawContainer) -> add(mounts, rawHost, rawContainer, false, projectDirectory, home, environment));
        settings.libraries().forEach((rawHost, rawContainer) -> add(mounts, rawHost, rawContainer, true, projectDirectory, home, environment));
        return mounts;
    }

    private static void add(
        @NotNull List<Mount> mounts, @NotNull String rawHost, @NotNull String rawContainer, boolean library,
        @NotNull Path projectDirectory, @NotNull Path home, @NotNull Map<String, String> environment
    ) {
        final Optional<Path> host = HolePaths.resolveHostPath(rawHost, projectDirectory, home, environment);
        final Optional<Path> container = HolePaths.resolveContainerPath(rawContainer, projectDirectory, home, environment);
        if (host.isEmpty() || container.isEmpty()) {
            return;
        }
        final boolean mounted = library ? Files.isDirectory(host.get()) : Files.exists(host.get());
        if (!mounted || mounts.stream().anyMatch(mount -> mount.container().equals(container.get()))) {
            return;
        }
        mounts.add(new Mount(container.get(), host.get()));
    }

    private record Mount(@NotNull Path container, @NotNull Path host) {
    }
}
