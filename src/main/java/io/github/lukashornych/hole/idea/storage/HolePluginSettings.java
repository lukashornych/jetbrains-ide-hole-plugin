package io.github.lukashornych.hole.idea.storage;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.session.TrackingServices;
import lombok.Data;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Application-level plugin settings (<i>Settings › Tools › Hole</i>), stored in the IDE configuration
 * (`options/hole.xml`). Not roamed by Settings Sync, because the executable path is specific to the machine, and so
 * are the agents' folders that session tracking reads.
 */
@Service(Service.Level.APP)
@State(name = "HolePluginSettings", storages = @Storage(value = "hole.xml", roamingType = RoamingType.LOCAL))
public final class HolePluginSettings
    implements PersistentStateComponent<HolePluginSettings.SettingsState>, TrackingServices.Preferences {

    private SettingsState state = new SettingsState();

    /**
     * Returns the application-wide instance.
     */
    @NotNull
    public static HolePluginSettings getInstance() {
        return ApplicationManager.getApplication().getService(HolePluginSettings.class);
    }

    @NotNull
    @Override
    public SettingsState getState() {
        return this.state;
    }

    @Override
    public void loadState(@NotNull SettingsState state) {
        this.state = state;
    }

    /**
     * Returns the configured path of the `hole` executable, empty when it is detected automatically.
     */
    @NotNull
    public String getHoleExecutablePath() {
        final String path = this.state.getHoleExecutablePath();
        return path == null ? "" : path.trim();
    }

    /**
     * Sets the path of the `hole` executable; blank means automatic detection.
     */
    public void setHoleExecutablePath(String path) {
        this.state.setHoleExecutablePath(path == null ? "" : path.trim());
    }

    /**
     * Returns whether the sessions of an agent may be tracked, {@code null} when the user was not asked yet.
     */
    @Nullable
    @Override
    public Boolean sessionTracking(@NotNull AgentKind kind) {
        return switch (kind) {
            case CLAUDE -> this.state.getClaudeSessionTracking();
            case CODEX -> this.state.getCodexSessionTracking();
        };
    }

    /**
     * Stores whether the sessions of an agent may be tracked.
     */
    @Override
    public void setSessionTracking(@NotNull AgentKind kind, boolean track) {
        switch (kind) {
            case CLAUDE -> this.state.setClaudeSessionTracking(track);
            case CODEX -> this.state.setCodexSessionTracking(track);
        }
    }

    /**
     * Returns {@code true} when the user chose <i>Don't show again</i> on the notice that session tracking needs a
     * newer Hole.
     */
    public boolean isOlderHoleNoticeDismissed() {
        return this.state.isOlderHoleNoticeDismissed();
    }

    public void setOlderHoleNoticeDismissed(boolean dismissed) {
        this.state.setOlderHoleNoticeDismissed(dismissed);
    }

    /**
     * Validates a value typed into the settings page.
     *
     * @return an error message, or {@code null} when the value is blank (automatic detection), absolute, or starts
     * with `~/` (expanded against the home directory)
     */
    @Nullable
    public static String validateExecutablePath(@Nullable String path) {
        final String value = path == null ? "" : path.trim();
        if (value.isEmpty() || value.startsWith("~/")) {
            return null;
        }
        try {
            if (Path.of(value).isAbsolute()) {
                return null;
            }
        } catch (InvalidPathException e) {
            return "The Hole executable path is not a valid path.";
        }
        return "The Hole executable path must be absolute (or start with ~/). Leave it empty to detect Hole automatically.";
    }

    /**
     * Persisted state bean. Mutable with a no-arg constructor, as required by the XML serializer.
     */
    @Data
    public static class SettingsState {
        /** Path of the `hole` executable; empty for automatic detection. */
        private String holeExecutablePath = "";
        /** Track Claude Code sessions; {@code null} until the user was asked. */
        private Boolean claudeSessionTracking;
        /** Track Codex sessions; {@code null} until the user was asked. */
        private Boolean codexSessionTracking;
        /** The notice that session tracking needs a newer Hole is not shown again. */
        private boolean olderHoleNoticeDismissed;
    }
}
