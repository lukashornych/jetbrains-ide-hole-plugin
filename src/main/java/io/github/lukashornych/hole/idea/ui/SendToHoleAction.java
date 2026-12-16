package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import io.github.lukashornych.hole.idea.session.NoteReference;
import io.github.lukashornych.hole.idea.session.SandboxSessionManager;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * <b>Send to Hole…</b> ({@code Hole.SendToHole}) in the context menus of the editor, an editor tab, the Project
 * view, the editors of a diff viewer and the Changes view, and in Find Action: sends the selected files and folders,
 * or the selected lines of an editor, to the agent of a running sandbox through the Send to Agent dialog. What is sent
 * is decided by {@link SendSource}, for {@code update} and {@code actionPerformed} alike. In a context menu the entry
 * is hidden when there is nothing to send, and disabled with the reason as its description on a diff side that shows
 * a revision; elsewhere (Find Action, a shortcut) it stays enabled and tells what to select. Text, description and
 * icon come from {@code plugin.xml}; the Changes view entry from the optional {@code hole-vcs.xml}, so no class here
 * may use a VCS class.
 *
 * <p>The same action is the button of the IDE's floating selection toolbar ({@link SelectionToolbarGroups}), shown
 * only while an agent runs and text is selected in a local file. That toolbar is updated on every selection, so its
 * branch of {@code update} reads memory only — no resolver, no path, no disk, no {@code hole} command, and never
 * creates the session manager; the reference is built in {@code actionPerformed}.</p>
 */
public final class SendToHoleAction extends DumbAwareAction {

    static final String NOTHING_TO_SEND = "Select files or folders in the Project view, or text in an editor, to send them to a sandbox.";

    private final Resolver resolver;
    private final BiConsumer<Project, List<NoteReference>> opener;
    private final BooleanSupplier supportedOs;
    private final BiConsumer<Project, String> information;
    private final Function<Project, SandboxSessionManager> managers;

    public SendToHoleAction() {
        this(SendSource::resolve, SendToAgent::open, HoleToolWindowFactory::supportedOs,
            (project, text) -> new HoleNotifications(project).sendToHole(text, false),
            project -> project.getServiceIfCreated(SandboxSessionManager.class));
    }

    /**
     * @param resolver    what would be sent ({@link SendSource#resolve})
     * @param opener      opens the Send to Agent dialog ({@link SendToAgent#open})
     * @param supportedOs whether Hole runs on this OS
     * @param information tells the user why nothing was sent
     * @param managers    the project's session manager when it exists; must never create it
     */
    SendToHoleAction(
        @NotNull Resolver resolver, @NotNull BiConsumer<Project, List<NoteReference>> opener,
        @NotNull BooleanSupplier supportedOs, @NotNull BiConsumer<Project, String> information,
        @NotNull Function<Project, SandboxSessionManager> managers
    ) {
        this.resolver = resolver;
        this.opener = opener;
        this.supportedOs = supportedOs;
        this.information = information;
        this.managers = managers;
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        final Presentation presentation = e.getPresentation();
        presentation.setDescription(getTemplatePresentation().getDescription());
        final Project project = e.getProject();
        if (project == null || project.isDisposed() || !this.supportedOs.getAsBoolean()) {
            presentation.setEnabledAndVisible(false);
            return;
        }
        if (ActionPlaces.EDITOR_FLOATING_TOOLBAR.equals(e.getPlace())) {
            presentation.setText(SendSelectionIntention.TEXT);
            presentation.setEnabledAndVisible(toolbarButtonVisible(project, e.getDataContext()));
            return;
        }
        if (!e.isFromContextMenu()) {
            // Find Action or a shortcut: always available, actionPerformed explains when there is nothing to send
            presentation.setEnabledAndVisible(true);
            return;
        }
        final SendSource.Result result = this.resolver.resolve(e.getPlace(), e.getDataContext(), false);
        switch (result) {
            case SendSource.References references -> presentation.setEnabledAndVisible(true);
            case SendSource.Disabled disabled -> {
                presentation.setVisible(true);
                presentation.setEnabled(false);
                presentation.setDescription(disabled.reason());
            }
            case SendSource.Message message -> presentation.setEnabledAndVisible(true);
            case SendSource.Nothing nothing -> presentation.setEnabledAndVisible(false);
        }
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        final Project project = e.getProject();
        if (project == null || project.isDisposed() || !this.supportedOs.getAsBoolean()) {
            return;
        }
        if (ActionPlaces.EDITOR_FLOATING_TOOLBAR.equals(e.getPlace())) {
            // the selected lines or nothing: never the whole file, the selection may be gone since update
            final Editor editor = SendSource.editor(e.getDataContext());
            final NoteReference reference = editor == null ? null : SendSource.editorReference(editor, true);
            if (reference != null && reference.firstLine() != null) {
                this.opener.accept(project, List.of(reference));
            }
            return;
        }
        final SendSource.Result result = this.resolver.resolve(e.getPlace(), e.getDataContext(), true);
        switch (result) {
            case SendSource.References references -> this.opener.accept(project, references.references());
            case SendSource.Disabled disabled -> this.information.accept(project, disabled.reason());
            case SendSource.Message message -> this.information.accept(project, message.text());
            case SendSource.Nothing nothing -> this.information.accept(project, NOTHING_TO_SEND);
        }
    }

    /**
     * Whether the floating selection toolbar shows the button: an agent runs in the project and text is selected in a
     * local file. Cheapest and most selective first; memory reads only (architecture: threading).
     */
    private boolean toolbarButtonVisible(@NotNull Project project, @NotNull DataContext context) {
        final SandboxSessionManager manager = this.managers.apply(project);
        if (manager == null || !manager.hasRunningAgent()) {
            return false;
        }
        final Editor editor = SendSource.editor(context);
        if (editor == null || !editor.getSelectionModel().hasSelection()) {
            return false;
        }
        final VirtualFile file = FileDocumentManager.getInstance().getFile(editor.getDocument());
        return file != null && file.isInLocalFileSystem();
    }

    /**
     * {@link SendSource#resolve}, replaceable in tests.
     */
    @FunctionalInterface
    interface Resolver {
        @NotNull
        SendSource.Result resolve(@NotNull String place, @NotNull DataContext context, boolean full);
    }
}
