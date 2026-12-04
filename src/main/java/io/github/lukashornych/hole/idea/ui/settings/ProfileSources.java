package io.github.lukashornych.hole.idea.ui.settings;

import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.hole.HoleSettingsResolveClient;
import io.github.lukashornych.hole.idea.model.ResolvedSettings;
import io.github.lukashornych.hole.idea.process.CliRunner;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/**
 * The merged settings of a sandbox's agent spec for the Network and Libraries windows: an entry that is in force but
 * in neither file's top level comes from the sandbox's profile (or one it `extends`). Resolved fresh on every load,
 * because the windows show the files as they are now; `hole settings resolve` reads the files on disk, while the
 * windows read the IDE documents, so unsaved changes are reported with it. Nothing without a profile, with a Hole
 * that has no `settings resolve`, or when Hole refuses the settings (the windows then behave as before). Blocking;
 * call off the EDT.
 */
public final class ProfileSources {

    /** The hint while a settings file has unsaved changes. */
    public static final String SAVED_FILES_HINT = "Profile sources reflect the saved files";

    private ProfileSources() {
    }

    /**
     * Resolves the merged settings of a sandbox.
     *
     * @param executable       the sandbox's `hole`
     * @param environment      the environment the sandbox was started with
     * @param agentSpec        the sandbox's agent spec
     * @param projectDirectory the sandbox's project directory
     * @param documents        the sandbox's settings files (for the unsaved-changes check)
     * @return the profile and the settings, or {@code null} when there is no profile source to show
     */
    @Nullable
    public static View load(
        @NotNull Path executable, @NotNull Map<String, String> environment, @NotNull String agentSpec,
        @NotNull Path projectDirectory, @NotNull SettingsDocuments documents
    ) {
        final String[] parts = agentSpec.split(":", 2);
        final HoleCapability capability = HoleExecutable.getInstance().lastCapability();
        if (parts.length < 2 || parts[1].isBlank() || capability == null || !capability.supportsResolve()) {
            return null;
        }
        final Map<String, String> copy = Map.copyOf(environment);
        final ResolvedSettings settings = new HoleSettingsResolveClient(executable.toString(), new CliRunner(() -> copy))
            .resolve(agentSpec, projectDirectory).settings();
        return settings == null ? null : new View(parts[1].trim(), settings, documents.hasUnsavedChanges());
    }

    /**
     * What the windows show about the profile.
     *
     * @param profile          the sandbox's profile
     * @param settings         the merged settings from the files on disk
     * @param unsavedDocuments a settings file has unsaved changes in the IDE
     */
    public record View(@NotNull String profile, @NotNull ResolvedSettings settings, boolean unsavedDocuments) {

        public View {
            Objects.requireNonNull(profile, "profile");
            Objects.requireNonNull(settings, "settings");
        }

        /**
         * Returns the source text, e.g. {@code profile 'work'}.
         */
        @NotNull
        public String sourceText() {
            return "profile '" + this.profile + "'";
        }
    }
}
