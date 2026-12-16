package io.github.lukashornych.hole.idea.ui;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.LowPriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil;
import io.github.lukashornych.hole.idea.session.NoteReference;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * <b>Hole: Send Selection to Sandbox…</b> in <i>Show Context Actions</i> ({@code ⌥↵} / {@code Alt+Enter}): sends the
 * selected lines to the agent of a running sandbox through the Send to Agent dialog. Offered for every non-empty
 * selection in a file with a path on the host, whether a sandbox runs or not; the dialog says when none does. Reads
 * no session state, so it is cheap wherever the platform asks.
 *
 * <p>Not a write action: the platform neither asks to make a read-only file writable nor builds a preview for it.
 * An intention may get the editor of an injected fragment; the reference always names the host file and its lines.</p>
 */
public final class SendSelectionIntention implements IntentionAction, DumbAware, LowPriorityAction {

    static final String TEXT = "Hole: Send Selection to Sandbox…";

    private final BiConsumer<Project, List<NoteReference>> opener;
    private final BooleanSupplier supportedOs;

    public SendSelectionIntention() {
        this(SendToAgent::open, HoleToolWindowFactory::supportedOs);
    }

    /**
     * @param opener      opens the Send to Agent dialog ({@link SendToAgent#open})
     * @param supportedOs whether Hole runs on this OS
     */
    SendSelectionIntention(@NotNull BiConsumer<Project, List<NoteReference>> opener, @NotNull BooleanSupplier supportedOs) {
        this.opener = opener;
        this.supportedOs = supportedOs;
    }

    @Override
    public @NotNull String getText() {
        return TEXT;
    }

    @Override
    public @NotNull String getFamilyName() {
        return TEXT;
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile file) {
        if (editor == null || !this.supportedOs.getAsBoolean()) {
            return false;
        }
        final Editor host = InjectedLanguageEditorUtil.getTopLevelEditor(editor);
        if (host.getCaretModel().getAllCarets().stream().noneMatch(caret -> caret.hasSelection())) {
            return false;
        }
        final VirtualFile document = FileDocumentManager.getInstance().getFile(host.getDocument());
        return document != null && document.isInLocalFileSystem();
    }

    @Override
    public void invoke(@NotNull Project project, Editor editor, PsiFile file) {
        if (editor == null) {
            return;
        }
        final Editor host = InjectedLanguageEditorUtil.getTopLevelEditor(editor);
        final NoteReference reference = SendSource.editorReference(host, true);
        if (reference == null || !reference.hasLines()) {
            return;
        }
        // outside the intention's command: the dialog is modal
        ApplicationManager.getApplication().invokeLater(() -> this.opener.accept(project, List.of(reference)), project.getDisposed());
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    @Override
    public @NotNull IntentionPreviewInfo generatePreview(@NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        return IntentionPreviewInfo.EMPTY;
    }
}
