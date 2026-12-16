package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.session.NoteReference;
import org.junit.jupiter.api.Test;

import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Lines of a unified diff mapped to the file on the disk.
 */
class DiffLinesTest {

    /**
     * Merged lines of a unified viewer: 0 one, 1 old (removed), 2 two (added), 3 three, 4 gone (removed), 5 four;
     * the local file is one, two, three, four.
     */
    private static final IntUnaryOperator LOCAL = line -> switch (line) {
        case 0 -> 0;
        case 2 -> 1;
        case 3 -> 2;
        case 5 -> 3;
        default -> -1;
    };

    @Test
    void unchangedAndAddedLinesKeepTheirLocalNumbers() {
        assertEquals(new NoteReference.Lines(2, 3), DiffLines.map(2, 3, LOCAL));
    }

    @Test
    void removedLinesInsideTheSelectionAreSkipped() {
        assertEquals(new NoteReference.Lines(1, 4), DiffLines.map(0, 5, LOCAL));
    }

    @Test
    void aSelectionThatStartsOrEndsInRemovedLinesRunsFromTheFirstToTheLastLocalLine() {
        assertEquals(new NoteReference.Lines(2, 3), DiffLines.map(1, 4, LOCAL));
        assertEquals(new NoteReference.Lines(1, 1), DiffLines.map(0, 1, LOCAL));
    }

    @Test
    void removedLinesOnlyAreNotInTheFile() {
        assertNull(DiffLines.map(1, 1, LOCAL));
        assertNull(DiffLines.map(4, 4, LOCAL));
    }

    @Test
    void oneLine() {
        assertEquals(new NoteReference.Lines(4, 4), DiffLines.map(5, 5, LOCAL));
    }

    @Test
    void anEndAtColumnZeroIsAppliedToTheMergedLinesFirst() {
        // whole merged lines 2 and 3 selected: the selection ends at column 0 of merged line 4 (removed)
        final NoteReference.Lines merged = NoteReference.lines(2, 0, 4, 0);
        assertEquals(new NoteReference.Lines(3, 4), merged);
        assertEquals(new NoteReference.Lines(2, 3), DiffLines.map(merged.first() - 1, merged.last() - 1, LOCAL));
    }
}
