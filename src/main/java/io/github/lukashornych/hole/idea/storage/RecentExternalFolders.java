package io.github.lukashornych.hole.idea.storage;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import lombok.Data;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The folders outside the project a favourite was last started in from the <i>External</i> section of the location
 * popup, most recent first, at most {@link #MAX}. Global for the IDE and stored with {@link HolePluginSettings} in
 * `options/hole.xml`, not roamed: the paths are specific to the machine.
 *
 * <p>The popup reads the list on a pooled thread while the EDT changes it, so every change replaces the state bean's
 * list instead of mutating it (the platform serialises {@link #getState()} on its own thread).</p>
 */
@Service(Service.Level.APP)
@State(name = "HoleRecentExternalFolders", storages = @Storage(value = "hole.xml", roamingType = RoamingType.LOCAL))
public final class RecentExternalFolders implements PersistentStateComponent<RecentExternalFolders.FoldersState> {

    /** The most folders remembered. */
    public static final int MAX = 10;

    private FoldersState state = new FoldersState();

    /**
     * Returns the application-wide instance.
     */
    @NotNull
    public static RecentExternalFolders getInstance() {
        return ApplicationManager.getApplication().getService(RecentExternalFolders.class);
    }

    @NotNull
    @Override
    public synchronized FoldersState getState() {
        return this.state;
    }

    @Override
    public synchronized void loadState(@NotNull FoldersState state) {
        this.state = state;
    }

    /**
     * Returns the folders, most recent first; entries of a hand-edited file that are not valid paths are left out.
     */
    @NotNull
    public synchronized List<String> list() {
        return clean(this.state.getFolders());
    }

    /**
     * Puts {@code path} at the top; an older entry of the same folder is dropped, the oldest falls off beyond {@link #MAX}.
     */
    public synchronized void add(@NotNull String path) {
        replace(added(list(), path));
    }

    /**
     * Forgets {@code path}.
     */
    public synchronized void remove(@NotNull String path) {
        replace(removed(list(), path));
    }

    private void replace(@NotNull List<String> folders) {
        final FoldersState next = new FoldersState();
        next.setFolders(new ArrayList<>(folders));
        this.state = next;
    }

    /**
     * Returns {@code folders} with {@code path} on top, without duplicates (compared normalised), at most {@link #MAX}.
     */
    @NotNull
    static List<String> added(@NotNull List<String> folders, @NotNull String path) {
        final String added = normalize(path);
        if (added == null) {
            return List.copyOf(folders);
        }
        final List<String> result = new ArrayList<>();
        result.add(added);
        for (String folder : folders) {
            if (result.size() < MAX && !added.equals(normalize(folder))) {
                result.add(folder);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Returns {@code folders} without {@code path} (compared normalised).
     */
    @NotNull
    static List<String> removed(@NotNull List<String> folders, @NotNull String path) {
        final String removed = normalize(path);
        return folders.stream().filter(folder -> !Objects.equals(removed, normalize(folder))).toList();
    }

    /**
     * Returns the valid, normalised entries of a stored list.
     */
    @NotNull
    static List<String> clean(@Nullable List<String> folders) {
        if (folders == null) {
            return List.of();
        }
        return folders.stream().map(RecentExternalFolders::normalize).filter(Objects::nonNull).distinct().limit(MAX).toList();
    }

    /**
     * Returns the absolute, normalised form of {@code path}, {@code null} when it is blank or not a valid path.
     */
    @Nullable
    static String normalize(@Nullable String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        try {
            return Path.of(path.trim()).toAbsolutePath().normalize().toString();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * Persisted state bean. Mutable with a no-arg constructor, as required by the XML serializer.
     */
    @Data
    public static class FoldersState {
        /** Absolute folder paths, most recent first. */
        private List<String> folders = new ArrayList<>();
    }
}
