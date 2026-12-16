package io.github.lukashornych.hole.idea.session;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * What a note to the agent refers to: a file with its selected lines, or a file or folder without lines.
 *
 * @param path      absolute host path with {@code /} separators; a folder ends with {@code /}
 * @param firstLine 1-based first selected line, {@code null} without lines
 * @param lastLine  1-based last selected line, {@code null} without lines
 */
public record NoteReference(@NotNull String path, @Nullable Integer firstLine, @Nullable Integer lastLine) {

    public NoteReference {
        Objects.requireNonNull(path, "path");
        if ((firstLine == null) != (lastLine == null)) {
            throw new IllegalArgumentException("Both lines or neither.");
        }
        if (firstLine != null && (firstLine < 1 || lastLine < firstLine)) {
            throw new IllegalArgumentException("Invalid lines " + firstLine + "-" + lastLine + ".");
        }
    }

    /**
     * A file or folder without lines.
     */
    @NotNull
    public static NoteReference of(@NotNull String path) {
        return new NoteReference(path, null, null);
    }

    /**
     * A file with selected lines.
     */
    @NotNull
    public static NoteReference of(@NotNull String path, @NotNull Lines lines) {
        return new NoteReference(path, lines.first(), lines.last());
    }

    /**
     * Returns whether the reference carries lines.
     */
    public boolean hasLines() {
        return this.firstLine != null;
    }

    /**
     * Returns the 1-based first and last line of a selection given as 0-based line and column positions, or
     * {@code null} when the selection is empty. A reversed selection counts the same; an end at column 0 of a later
     * line leaves that line out (whole lines selected end at the start of the next line).
     */
    @Nullable
    public static Lines lines(int startLine, int startColumn, int endLine, int endColumn) {
        final boolean reversed = endLine < startLine || (endLine == startLine && endColumn < startColumn);
        final int fromLine = reversed ? endLine : startLine;
        final int fromColumn = reversed ? endColumn : startColumn;
        final int toLine = reversed ? startLine : endLine;
        final int toColumn = reversed ? startColumn : endColumn;
        if (fromLine == toLine && fromColumn == toColumn) {
            return null;
        }
        final int last = toColumn == 0 && toLine > fromLine ? toLine - 1 : toLine;
        return new Lines(fromLine + 1, last + 1);
    }

    /**
     * 1-based first and last line of a selection.
     */
    public record Lines(int first, int last) {
    }
}
