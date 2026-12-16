package io.github.lukashornych.hole.idea.ui;

import com.intellij.diff.tools.util.DiffDataKeys;
import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.editor.Caret;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import io.github.lukashornych.hole.idea.session.NoteReference;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What <i>Send to Hole…</i> sends from where it was invoked. One resolver for {@code update} and
 * {@code actionPerformed}, so a menu never shows an entry that then sends nothing, or the other way round:
 * <ol>
 *     <li>the menu of an editor tab: the tab's file, without lines (even when its editor has a selection);</li>
 *     <li>an editor: the file of its <b>document</b> — never {@link CommonDataKeys#VIRTUAL_FILE}, which inside other
 *     editors may name another file — with the lines of the first selection, or without lines when nothing is
 *     selected; an editor of a diff viewer whose document is not a file on the disk is resolved by
 *     {@link DiffLines};</li>
 *     <li>otherwise the selected files and folders (Project view, Changes view, a focused tree); folders end with
 *     {@code /}.</li>
 * </ol>
 * Only files in the local file system can be sent: a file inside an archive or one that exists only in memory has no
 * path on the host. Pure reads of the data context; the selection and the kind of each file are read only for the
 * full answer (on the EDT); for {@code update} the answer stops at the first file that can be sent.
 */
final class SendSource {

    private SendSource() {
    }

    /**
     * Resolves what would be sent.
     *
     * @param place the action place
     * @param full  {@code true} for {@code actionPerformed}: read the selected lines; {@code false} for
     *              {@code update}, which only needs to know whether there is something to send
     */
    @NotNull
    static Result resolve(@NotNull String place, @NotNull DataContext context, boolean full) {
        if (ActionPlaces.EDITOR_TAB_POPUP.equals(place)) {
            final VirtualFile file = context.getData(CommonDataKeys.VIRTUAL_FILE);
            return file != null && file.isInLocalFileSystem() ? new References(List.of(reference(file))) : Nothing.INSTANCE;
        }
        final Editor editor = editor(context);
        if (editor != null) {
            final NoteReference reference = editorReference(editor, full);
            return reference == null
                ? DiffLines.resolve(editor, context.getData(DiffDataKeys.DIFF_VIEWER), full)
                : new References(List.of(reference));
        }
        final VirtualFile[] files = context.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY);
        final List<NoteReference> references = new ArrayList<>();
        if (files != null) {
            for (VirtualFile file : files) {
                if (file != null && file.isInLocalFileSystem()) {
                    if (!full) {
                        // update only asks whether there is something to send
                        return new References(List.of(NoteReference.of(file.getPath())));
                    }
                    references.add(reference(file));
                }
            }
        }
        return references.isEmpty() ? Nothing.INSTANCE : new References(references);
    }

    /**
     * Returns the host editor of the context (the editor of the file around an injected fragment), else its editor.
     */
    @Nullable
    static Editor editor(@NotNull DataContext context) {
        final Editor host = context.getData(CommonDataKeys.HOST_EDITOR);
        return host != null ? host : context.getData(CommonDataKeys.EDITOR);
    }

    /**
     * Returns the file of the editor's document with the lines of the first selection in document order, or without
     * lines when nothing is selected (or {@code withLines} is {@code false}); {@code null} when the document's file is
     * not local.
     */
    @Nullable
    static NoteReference editorReference(@NotNull Editor editor, boolean withLines) {
        final VirtualFile file = FileDocumentManager.getInstance().getFile(editor.getDocument());
        if (file == null || !file.isInLocalFileSystem()) {
            return null;
        }
        final NoteReference.Lines lines = withLines ? firstSelection(editor) : null;
        return lines == null ? reference(file) : NoteReference.of(file.getPath(), lines);
    }

    /**
     * Returns the lines of the first selection in document order (with several carets: the first caret with a
     * selection), {@code null} when nothing is selected.
     */
    @Nullable
    static NoteReference.Lines firstSelection(@NotNull Editor editor) {
        final Document document = editor.getDocument();
        return editor.getCaretModel().getAllCarets().stream()
            .filter(Caret::hasSelection)
            .min(Comparator.comparingInt(Caret::getSelectionStart))
            .map(caret -> {
                final int start = caret.getSelectionStart();
                final int end = caret.getSelectionEnd();
                final int startLine = document.getLineNumber(start);
                final int endLine = document.getLineNumber(end);
                return NoteReference.lines(
                    startLine, start - document.getLineStartOffset(startLine), endLine, end - document.getLineStartOffset(endLine)
                );
            })
            .orElse(null);
    }

    @NotNull
    private static NoteReference reference(@NotNull VirtualFile file) {
        final String path = file.getPath();
        return NoteReference.of(file.isDirectory() && !path.endsWith("/") ? path + "/" : path);
    }

    /**
     * What the resolver found.
     */
    sealed interface Result permits References, Disabled, Message, Nothing {
    }

    /**
     * Something to send.
     */
    record References(@NotNull List<NoteReference> references) implements Result {
        References {
            references = List.copyOf(references);
        }
    }

    /**
     * Shown, but not available here; the reason is the entry's description, and a balloon outside a menu.
     */
    record Disabled(@NotNull String reason) implements Result {
    }

    /**
     * Nothing is sent; the text is told in a balloon.
     */
    record Message(@NotNull String text) implements Result {
    }

    /**
     * Nothing to send here: hidden in a menu.
     */
    enum Nothing implements Result {
        INSTANCE
    }
}
