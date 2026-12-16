package io.github.lukashornych.hole.idea.session;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The text a note types into an agent's tab: {@code @} mentions of the references, one per line, and the note under
 * them, as one bracketed paste. Also the limits of a note. The OpenIDEA plugin writes the same text for the same
 * input; the limits are shared with it, so both plugins refuse the same selections.
 */
public final class NoteText {

    /** The longest note, in UTF-16 code units ({@link String#length()}). */
    public static final int NOTE_MAX_UTF16 = 8 * 1024;
    /** The most references (files and folders) one note carries. */
    public static final int REFERENCES_MAX = 100;
    /** The most UTF-8 bytes the absolute paths of a note's references take together (folders with their {@code /}). */
    public static final int REFERENCES_MAX_BYTES = 8 * 1024;
    /** The longest path of one reference, in UTF-8 bytes. */
    public static final int PATH_MAX_BYTES = 4096;

    static final String PASTE_START = "\u001b[200~";
    static final String PASTE_END = "\u001b[201~";

    /** Control characters but LF and TAB: an ESC would end the bracketed paste early, and the rest would arrive as keys. */
    private static final Pattern CONTROL = Pattern.compile("[\\x{0000}-\\x{0008}\\x{000B}-\\x{001F}\\x{007F}-\\x{009F}]");
    private static final Pattern LINE_BREAK = Pattern.compile("\r\n?");
    /** Trailing white space as JavaScript's {@code \s} sees it (Unicode white space and U+FEFF), like the OpenIDEA plugin. */
    private static final Pattern TRAILING_SPACE = Pattern.compile("[\\s\\x{FEFF}]+$", Pattern.UNICODE_CHARACTER_CLASS);

    private NoteText() {
    }

    /**
     * Line breaks as LF, and no control characters other than LF and TAB.
     */
    @NotNull
    public static String clean(@NotNull String text) {
        return CONTROL.matcher(LINE_BREAK.matcher(text).replaceAll("\n")).replaceAll("");
    }

    /**
     * Returns the {@code @} mention of a reference: {@code @path:first-last}, {@code @path:line} for one line, or
     * {@code @path} without lines. The path is relative to {@code projectDirectory} when it lies inside it
     * ({@code ./} for the directory itself), else absolute.
     *
     * @param projectDirectory the chosen sandbox's project directory, {@code null} when unknown
     */
    @NotNull
    public static String reference(@NotNull NoteReference reference, @Nullable String projectDirectory) {
        String path = reference.path();
        final String directory = projectDirectory == null ? "" : trimSlashes(projectDirectory);
        if (!directory.isEmpty()) {
            final String prefix = directory.equals("/") ? "/" : directory + "/";
            if (path.startsWith(prefix)) {
                path = path.substring(prefix.length());
                if (path.isEmpty()) {
                    path = "./";
                }
            }
        }
        final String mention = "@" + clean(path).replace("\n", "");
        if (!reference.hasLines()) {
            return mention;
        }
        final int first = reference.firstLine();
        final int last = reference.lastLine();
        return mention + ":" + (first == last ? Integer.toString(first) : first + "-" + last);
    }

    /**
     * Returns the mentions of the references, one per line (a path may contain a space, but never a line break).
     */
    @NotNull
    public static String references(@NotNull List<NoteReference> references, @Nullable String projectDirectory) {
        return references.stream().map(reference -> reference(reference, projectDirectory)).collect(Collectors.joining("\n"));
    }

    /**
     * Returns the references with the cleaned note under them, without its trailing white space; only the references
     * when the note is empty.
     */
    @NotNull
    public static String message(@NotNull String references, @NotNull String note) {
        final String text = TRAILING_SPACE.matcher(clean(note)).replaceAll("");
        return text.isEmpty() ? references : references + "\n" + text;
    }

    /**
     * Returns the message as one bracketed paste: the agent takes it as typed text, line breaks included.
     */
    @NotNull
    public static String bracketed(@NotNull String message) {
        return PASTE_START + message + PASTE_END;
    }

    /**
     * Returns whether the paths fit one note: at least one, at most {@link #REFERENCES_MAX} and
     * {@link #REFERENCES_MAX_BYTES} together.
     */
    public static boolean fit(@NotNull Collection<String> paths) {
        long bytes = 0;
        for (String path : paths) {
            bytes += utf8Length(path);
        }
        return !paths.isEmpty() && paths.size() <= REFERENCES_MAX && bytes <= REFERENCES_MAX_BYTES;
    }

    /**
     * Returns whether a single path is short enough for a reference ({@link #PATH_MAX_BYTES}).
     */
    public static boolean pathFits(@NotNull String path) {
        return utf8Length(path) <= PATH_MAX_BYTES;
    }

    private static int utf8Length(@NotNull String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    @NotNull
    private static String trimSlashes(@NotNull String path) {
        String trimmed = path;
        while (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
