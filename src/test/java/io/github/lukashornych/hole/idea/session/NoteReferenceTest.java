package io.github.lukashornych.hole.idea.session;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoteReferenceTest {

    @Test
    void linesOfASelection() {
        assertEquals(new NoteReference.Lines(5, 5), NoteReference.lines(4, 2, 4, 9), "one line");
        assertEquals(new NoteReference.Lines(3, 7), NoteReference.lines(2, 0, 6, 3), "several lines");
        assertEquals(new NoteReference.Lines(3, 5), NoteReference.lines(2, 0, 5, 0), "whole lines end at the start of the next");
        assertEquals(new NoteReference.Lines(3, 7), NoteReference.lines(6, 3, 2, 0), "reversed");
        assertNull(NoteReference.lines(3, 4, 3, 4), "empty");
        assertEquals(new NoteReference.Lines(4, 4), NoteReference.lines(3, 7, 4, 0), "a line break alone: the line it ends");
        assertEquals(new NoteReference.Lines(1, 1), NoteReference.lines(0, 0, 0, 5), "first line");
    }

    @Test
    void bothLinesOrNeither() {
        assertTrue(NoteReference.of("/a", new NoteReference.Lines(2, 3)).hasLines());
        assertFalse(NoteReference.of("/a").hasLines());
        assertThrows(IllegalArgumentException.class, () -> new NoteReference("/a", 3, null));
        assertThrows(IllegalArgumentException.class, () -> new NoteReference("/a", 3, 2));
        assertThrows(IllegalArgumentException.class, () -> new NoteReference("/a", 0, 2));
    }
}
