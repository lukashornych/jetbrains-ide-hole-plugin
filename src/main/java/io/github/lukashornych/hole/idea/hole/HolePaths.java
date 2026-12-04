package io.github.lukashornych.hole.idea.hole;

import org.jetbrains.annotations.NotNull;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hole's rules for path values in settings files, so the plugin reads `hole settings resolve` output the way
 * `hole start` reads the same values. A port of Hole's `internal/hostenv`: {@link #expandEnvVars} mirrors
 * `ExpandEnvVars`, {@link #stripTrailingSlashes} `StripTrailingSlashes`, {@link #resolveHostPath} and
 * {@link #resolveContainerPath} `Host.ResolveHostPath` / `Host.ResolveContainerPath`, {@link #expandContainerValue}
 * `expandContainerValue` of `internal/sandbox/composegen.go`, and {@link #home} the home of `DetectHost`. The plugin's
 * only copy of these rules; keep it in step with Hole.
 *
 * <p>Variables come from the environment of the start (the user's shell environment), which is the environment Hole
 * runs with. The container home equals the host home in Hole.</p>
 */
public final class HolePaths {

    private static final Pattern ENV_VAR = Pattern.compile("\\$\\{([a-zA-Z_][a-zA-Z0-9_]*)}|\\$([a-zA-Z_][a-zA-Z0-9_]*)");

    private HolePaths() {
    }

    /**
     * Returns the home directory Hole uses: `$HOME` of the given environment, otherwise the JVM's home.
     */
    @NotNull
    public static Path home(@NotNull Map<String, String> environment) {
        final String home = environment.get("HOME");
        return Path.of(home != null && !home.isBlank() ? home : System.getProperty("user.home"));
    }

    /**
     * Expands `$VAR` and `${VAR}`; an undefined variable stays as written, and an expanded value is not scanned again.
     */
    @NotNull
    public static String expandEnvVars(@NotNull String input, @NotNull Map<String, String> environment) {
        final Matcher matcher = ENV_VAR.matcher(input);
        final StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            final String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            final String value = environment.get(name);
            matcher.appendReplacement(result, Matcher.quoteReplacement(value != null ? value : matcher.group()));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /**
     * Removes trailing slashes; `/` stays `/`.
     */
    @NotNull
    public static String stripTrailingSlashes(@NotNull String path) {
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end--;
        }
        return end == 0 && path.startsWith("/") ? "/" : path.substring(0, end);
    }

    /**
     * Resolves a host path of a settings file: trailing slashes stripped, variables expanded, `~` and `~/` against the
     * home, empty as the project directory, a relative path against the project directory.
     *
     * @return the normalised absolute path, or empty when the value is not a valid path
     */
    @NotNull
    public static Optional<Path> resolveHostPath(
        @NotNull String raw, @NotNull Path projectDirectory, @NotNull Path home, @NotNull Map<String, String> environment
    ) {
        return resolve(raw, projectDirectory, home, environment);
    }

    /**
     * Resolves a container path of a settings file by the same rules as {@link #resolveHostPath}; the container home is
     * the host home and the project is mounted at its host path.
     *
     * @return the normalised absolute path, or empty when the value is not a valid path
     */
    @NotNull
    public static Optional<Path> resolveContainerPath(
        @NotNull String raw, @NotNull Path projectDirectory, @NotNull Path home, @NotNull Map<String, String> environment
    ) {
        return resolve(raw, projectDirectory, home, environment);
    }

    /**
     * Expands a value Hole hands to the container (`environment`, configured agent arguments): `$HOME` and `${HOME}`
     * become the home, other variables come from the environment.
     */
    @NotNull
    public static String expandContainerValue(
        @NotNull String value, @NotNull Path home, @NotNull Map<String, String> environment
    ) {
        final String replaced = value.replace("${HOME}", home.toString()).replace("$HOME", home.toString());
        return expandEnvVars(replaced, environment);
    }

    @NotNull
    private static Optional<Path> resolve(
        @NotNull String raw, @NotNull Path projectDirectory, @NotNull Path home, @NotNull Map<String, String> environment
    ) {
        final String path = expandEnvVars(stripTrailingSlashes(raw), environment);
        try {
            final Path resolved;
            if (path.equals("~")) {
                resolved = home;
            } else if (path.startsWith("~/")) {
                resolved = home.resolve(path.substring(2));
            } else if (path.isEmpty()) {
                resolved = projectDirectory;
            } else if (!path.startsWith("/")) {
                resolved = projectDirectory.resolve(path);
            } else {
                resolved = Path.of(path);
            }
            return Optional.of(resolved.normalize());
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }
}
