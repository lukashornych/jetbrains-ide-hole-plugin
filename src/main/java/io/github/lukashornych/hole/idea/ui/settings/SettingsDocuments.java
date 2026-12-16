package io.github.lukashornych.hole.idea.ui.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ThrowableComputable;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import io.github.lukashornych.hole.idea.hole.HoleSettingsClient;
import io.github.lukashornych.hole.idea.hole.SettingsFileResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Reads and changes the global and project settings files of one sandbox for the windows that edit a curated setting
 * (Network, Libraries). Hole names the files (`hole settings get`; for an edit that adds something, a missing file is
 * created with `hole settings create` without asking — the user chose to save there). Files are read and changed
 * through their IDE documents, so unsaved edits in an open editor count and are kept, and a change can be undone.
 * Blocking; call off the EDT.
 */
public final class SettingsDocuments {

    private final Project project;
    private final SettingsFileResolver resolver;
    private final Path projectDirectory;

    /**
     * @param project          the IDE project (undo, write command)
     * @param resolver         `hole settings get|create`
     * @param projectDirectory the sandbox's absolute project directory (for the project settings file)
     */
    public SettingsDocuments(@NotNull Project project, @NotNull SettingsFileResolver resolver, @NotNull Path projectDirectory) {
        this.project = project;
        this.resolver = resolver;
        this.projectDirectory = projectDirectory;
    }

    /**
     * Returns the sandbox's project directory, against which Hole resolves relative paths of the project file.
     */
    @NotNull
    public Path projectDirectory() {
        return this.projectDirectory;
    }

    /**
     * Returns the text of the settings file, or nothing when Hole names no existing file. Never creates one.
     */
    @NotNull
    public Optional<String> read(@NotNull HoleSettingsClient.Scope scope) {
        final SettingsFileResolver.Result result = this.resolver.resolve(scope, this.projectDirectory, path -> false);
        final VirtualFile file = result.openable() && result.path() != null
            ? LocalFileSystem.getInstance().refreshAndFindFileByNioFile(result.path())
            : null;
        if (file == null) {
            return Optional.empty();
        }
        return Optional.of(ApplicationManager.getApplication().runReadAction((ThrowableComputable<String, RuntimeException>) () -> {
            final Document document = FileDocumentManager.getInstance().getDocument(file);
            return document == null ? "" : document.getText();
        }));
    }

    /**
     * Returns {@code true} when a settings file has unsaved changes in its IDE document: Hole reads the files on disk,
     * so what it resolves differs from what this window reads.
     */
    public boolean hasUnsavedChanges() {
        for (HoleSettingsClient.Scope scope : HoleSettingsClient.Scope.values()) {
            final SettingsFileResolver.Result result = this.resolver.resolve(scope, this.projectDirectory, path -> false);
            final VirtualFile file = result.openable() && result.path() != null
                ? LocalFileSystem.getInstance().findFileByNioFile(result.path())
                : null;
            if (file != null && FileDocumentManager.getInstance().isFileModified(file)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Changes a settings file.
     *
     * @param create   create a missing file first; otherwise a missing file changes nothing
     * @param modality modality of the window that asked (the edit runs on the EDT in it; a modal input's state, or
     *                 the edit waits until the input is closed)
     * @param change   the new text for the current one, or nothing when there is nothing to change; an
     *                 {@link IllegalArgumentException} leaves the file alone and its message is the reason
     * @return the reason it failed, or nothing on success
     */
    @NotNull
    public Optional<String> edit(
        @NotNull HoleSettingsClient.Scope scope, boolean create, @NotNull ModalityState modality,
        @NotNull Function<String, Optional<String>> change
    ) {
        final SettingsFileResolver.Result result = this.resolver.resolve(scope, this.projectDirectory, path -> create);
        if (!create && result.outcome() == SettingsFileResolver.Outcome.CANCELLED) {
            return Optional.empty();
        }
        final Path path = result.path();
        if (!result.openable() || path == null) {
            return Optional.of(result.message().isEmpty() ? "Hole did not name the " + scope.label() + " settings file" : result.message());
        }
        final VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
        if (file == null) {
            return Optional.of(path + " was not found");
        }
        final AtomicReference<String> failure = new AtomicReference<>();
        final AtomicReference<String> saved = new AtomicReference<>();
        ApplicationManager.getApplication().invokeAndWait(() -> failure.set(write(file, change, saved::set)), modality);
        if (failure.get() != null) {
            return Optional.of(failure.get());
        }
        return saved.get() == null ? Optional.empty() : notOnDisk(path, file, saved.get());
    }

    /**
     * Returns the reason when the file on disk is not the saved text. From IntelliJ IDEA 2026.2 the IDE writes a saved
     * file later, and a write that fails then (e.g. a read-only file) is only logged, so the save looks successful.
     */
    @NotNull
    private static Optional<String> notOnDisk(@NotNull Path path, @NotNull VirtualFile file, @NotNull String saved) {
        final String onDisk;
        try {
            onDisk = new String(Files.readAllBytes(path), file.getCharset());
        } catch (IOException e) {
            return Optional.of(path + " was not saved: " + e.getMessage());
        }
        return lines(onDisk).equals(lines(saved)) ? Optional.empty() : Optional.of(path + " could not be saved to disk");
    }

    /**
     * The text with {@code \n} line separators and without a byte order mark, as the IDE document holds it.
     */
    @NotNull
    private static String lines(@NotNull String text) {
        final String withoutBom = text.startsWith("\uFEFF") ? text.substring(1) : text;
        return withoutBom.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * Changes the file's document and saves it; what the IDE still has to write to disk is written before this returns.
     * EDT only.
     *
     * @return the reason it failed, or {@code null}
     */
    @Nullable
    String write(@NotNull VirtualFile file, @NotNull Function<String, Optional<String>> change) {
        return write(file, change, text -> { });
    }

    /**
     * @param saved gets the text that was saved, if the file was changed
     */
    @Nullable
    private String write(@NotNull VirtualFile file, @NotNull Function<String, Optional<String>> change, @NotNull Consumer<String> saved) {
        final Document document = FileDocumentManager.getInstance().getDocument(file);
        if (document == null) {
            return file.getPresentableUrl() + " cannot be edited";
        }
        final Optional<String> text;
        try {
            text = change.apply(document.getText());
        } catch (IllegalArgumentException e) {
            return file.getPresentableUrl() + " was not changed: " + e.getMessage();
        }
        text.ifPresent(changed -> {
            WriteCommandAction.runWriteCommandAction(this.project, "Change Hole Settings", null, () -> document.setText(changed));
            FileDocumentManager.getInstance().saveDocument(document);
            // the IDE may write a saved file to disk later (IntelliJ IDEA 2026.2+); a synchronous refresh writes
            // everything still queued first
            file.refresh(false, false);
            saved.accept(changed);
        });
        return null;
    }
}
