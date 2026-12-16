package io.github.lukashornych.hole.idea.ui;

import com.intellij.diff.FrameDiffTool;
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer;
import com.intellij.diff.util.Side;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import io.github.lukashornych.hole.idea.session.NoteReference;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * <i>Send to Hole…</i> in an editor of a diff viewer whose document is not a file on the disk. Only a file on the disk
 * is ever sent — the {@code VirtualFile} of a <b>document</b> in the local file system —, never a revision: a
 * revision's document lives on a light file, and {@code DocumentContent.getHighlightFile()} of a revision returns
 * today's file, which would pair today's path with the lines of an old revision.
 *
 * <p>A side-by-side side that shows the file on the disk never gets here: its editor's document is the file's own.
 * The unified viewer shows one merged document; its lines are mapped to the local content with
 * {@link UnifiedDiffViewer#transferLineFromOnesideStrict(Side, int)} (the {@code (int)} overload exists only from
 * 2026.3), which answers a negative number for a line of the other content. While the viewer still computes its
 * differences the lines are not mapped and the file is sent without lines. With two local files compared, the master
 * side's file is sent; lines of the other file only count as lines of the other content.</p>
 */
final class DiffLines {

    /** Disabled entry's description, and the balloon outside a menu. */
    static final String REVISION = "This side of the diff shows a revision, not a file on the disk.";
    /** A unified selection of lines of the other content only. */
    static final String NOT_IN_FILE = "The selected lines are not in the file on the disk.";

    private DiffLines() {
    }

    /**
     * Resolves an editor whose document's file is not local.
     *
     * @param viewer the diff viewer of the context, {@code null} outside a diff
     * @param full   {@code true}: read the selection and map its lines; {@code false} ({@code update}): only whether
     *               there is a file to send
     * @return the local file of a unified viewer (with the mapped lines), a message when only lines of the other
     * content are selected, disabled in any other diff editor, nothing outside a diff
     */
    @NotNull
    static SendSource.Result resolve(@NotNull Editor editor, @Nullable FrameDiffTool.DiffViewer viewer, boolean full) {
        if (viewer == null) {
            return SendSource.Nothing.INSTANCE;
        }
        if (viewer instanceof UnifiedDiffViewer unified && unified.getEditor() == editor) {
            final Side side = localSide(unified);
            if (side != null) {
                final VirtualFile file = localFile(unified.getContent(side).getDocument());
                if (file != null) {
                    return unifiedReference(unified, side, file, editor, full);
                }
            }
        }
        return new SendSource.Disabled(REVISION);
    }

    /**
     * Returns the first and the last line of the local content among the merged lines
     * {@code firstMerged..lastMerged} (0-based), 1-based, or {@code null} when none of them is in the local content.
     * The local lines of a contiguous merged range are contiguous, so the first and the last are enough.
     *
     * @param toLocalLine the local 0-based line of a merged line, negative for a line of the other content
     */
    @Nullable
    static NoteReference.Lines map(int firstMerged, int lastMerged, @NotNull IntUnaryOperator toLocalLine) {
        int first = -1;
        int last = -1;
        for (int line = firstMerged; line <= lastMerged; line++) {
            final int local = toLocalLine.applyAsInt(line);
            if (local < 0) {
                continue;
            }
            if (first < 0) {
                first = local;
            }
            last = local;
        }
        return first < 0 ? null : new NoteReference.Lines(first + 1, last + 1);
    }

    @NotNull
    private static SendSource.Result unifiedReference(
        @NotNull UnifiedDiffViewer viewer, @NotNull Side side, @NotNull VirtualFile file, @NotNull Editor editor, boolean full
    ) {
        final String path = file.getPath();
        if (!full || viewer.isStateIsOutOfDate()) {
            // while the differences are being computed the merged lines cannot be mapped: the file without lines
            return new SendSource.References(List.of(NoteReference.of(path)));
        }
        // the end-at-column-0 rule applies to the merged lines, before they are mapped
        final NoteReference.Lines merged = SendSource.firstSelection(editor);
        if (merged == null) {
            return new SendSource.References(List.of(NoteReference.of(path)));
        }
        final NoteReference.Lines local = map(
            merged.first() - 1, merged.last() - 1, line -> viewer.transferLineFromOnesideStrict(side, line)
        );
        return local == null
            ? new SendSource.Message(NOT_IN_FILE)
            : new SendSource.References(List.of(NoteReference.of(path, local)));
    }

    /**
     * Returns the side whose content is a file on the disk; with two files compared the master side.
     */
    @Nullable
    private static Side localSide(@NotNull UnifiedDiffViewer viewer) {
        final boolean left = localFile(viewer.getContent(Side.LEFT).getDocument()) != null;
        final boolean right = localFile(viewer.getContent(Side.RIGHT).getDocument()) != null;
        if (left && right) {
            return viewer.getMasterSide();
        }
        return left ? Side.LEFT : right ? Side.RIGHT : null;
    }

    @Nullable
    private static VirtualFile localFile(@NotNull Document document) {
        final VirtualFile file = FileDocumentManager.getInstance().getFile(document);
        return file != null && file.isInLocalFileSystem() ? file : null;
    }
}
