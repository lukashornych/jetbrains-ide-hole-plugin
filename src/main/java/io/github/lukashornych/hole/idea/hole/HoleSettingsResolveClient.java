package io.github.lukashornych.hole.idea.hole;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.intellij.openapi.diagnostic.Logger;
import io.github.lukashornych.hole.idea.model.ResolvedSettings;
import io.github.lukashornych.hole.idea.process.CliException;
import io.github.lukashornych.hole.idea.process.CliResult;
import io.github.lukashornych.hole.idea.process.CliRunner;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;

/**
 * Asks Hole for the merged settings a sandbox would run with (`hole settings resolve <agent[:profile]> <path>`, Hole
 * {@link HoleVersion#RESOLVE} and newer; callers check {@link HoleCapability#supportsResolve()} first).
 *
 * <p>Run it with the environment of the start that follows, because `HOLE_SETTINGS_FILE`,
 * `HOLE_PROJECT_SETTINGS_FILE` and `$HOME` must be the ones `hole start` sees. Exit 0 prints the JSON document on
 * stdout; Hole logs to stderr even then, so stderr is ignored. Exit 1 (or any other code) carries the message
 * `hole start` would print. Both streams can hold literal secrets: neither is ever logged, and a parse failure is
 * reported without the parser's message, which can quote the content. Only the agent spec, the path and the exit
 * code are logged. Blocking; call off the EDT.</p>
 */
public final class HoleSettingsResolveClient {

    /** `resolve` only reads the settings files; the budget guards against a hang. */
    static final Duration TIMEOUT = Duration.ofSeconds(10);
    /** The failure for output that is not a JSON object. */
    static final String UNREADABLE = "Hole printed settings the plugin could not read";

    private static final Logger LOG = Logger.getInstance(HoleSettingsResolveClient.class);

    private final String executable;
    private final CliRunner runner;

    /**
     * @param executable path of the `hole` binary
     * @param runner     runs Hole with the environment of the start
     */
    public HoleSettingsResolveClient(@NotNull String executable, @NotNull CliRunner runner) {
        this.executable = Objects.requireNonNull(executable, "executable");
        this.runner = Objects.requireNonNull(runner, "runner");
    }

    /**
     * Resolves the settings of an agent spec in a project directory.
     *
     * @param agentSpec        `agent` or `agent:profile`
     * @param projectDirectory the project directory, absolute
     */
    @NotNull
    public Resolution resolve(@NotNull String agentSpec, @NotNull Path projectDirectory) {
        final CliResult result;
        try {
            result = this.runner.run(
                HoleCommandBuilder.settingsResolve(this.executable, agentSpec, projectDirectory.toString()), null, TIMEOUT
            );
        } catch (CliException e) {
            // CliException messages hold the command and the exit code, never the output of the process
            LOG.info("`hole settings resolve` did not run: " + e.getMessage());
            return Resolution.failed("Hole could not be run: " + Objects.requireNonNullElse(e.getMessage(), "unknown error"));
        }
        if (!result.isSuccess()) {
            LOG.info("`hole settings resolve " + agentSpec + " " + projectDirectory + "` failed with exit code " + result.exitCode());
            final String message = result.errorMessage();
            return Resolution.failed(message.isBlank() ? "Hole exited with code " + result.exitCode() + "." : message);
        }
        try {
            final JsonElement root = JsonParser.parseString(result.stdout());
            if (root == null || !root.isJsonObject()) {
                LOG.info("`hole settings resolve " + agentSpec + " " + projectDirectory + "` printed no JSON object");
                return Resolution.failed(UNREADABLE);
            }
            return Resolution.resolved(new ResolvedSettings(root.getAsJsonObject()));
        } catch (JsonParseException | IllegalStateException e) {
            // the parser's message can quote the content
            LOG.info("`hole settings resolve " + agentSpec + " " + projectDirectory + "` printed JSON that could not be parsed");
            return Resolution.failed(UNREADABLE);
        }
    }

    /**
     * Answer of `settings resolve`.
     *
     * @param settings the merged settings, {@code null} on failure
     * @param failure  Hole's message (or why Hole could not be asked) when {@code settings} is {@code null}, otherwise
     *                 empty; may quote a secret value, so it is shown to the user and never logged
     */
    public record Resolution(@Nullable ResolvedSettings settings, @NotNull String failure) {

        @NotNull
        public static Resolution resolved(@NotNull ResolvedSettings settings) {
            return new Resolution(settings, "");
        }

        @NotNull
        public static Resolution failed(@NotNull String failure) {
            return new Resolution(null, failure);
        }

        /**
         * Returns {@code true} when Hole printed the settings.
         */
        public boolean isResolved() {
            return this.settings != null;
        }

        @Override
        public String toString() {
            return isResolved() ? "Resolution[resolved]" : "Resolution[failed]";
        }
    }
}
