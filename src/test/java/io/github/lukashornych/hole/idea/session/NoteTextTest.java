package io.github.lukashornych.hole.idea.session;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The same cases as the OpenIDEA plugin's note tests: both plugins type the same text for the same input.
 */
class NoteTextTest {

    private static final NoteReference LINES = new NoteReference("/home/user/demo/src/main.rs", 12, 18);

    @Test
    void referenceIsRelativeToTheProjectDirectory() {
        assertEquals("@src/main.rs:12-18", NoteText.reference(LINES, "/home/user/demo"));
        assertEquals("@src/main.rs:12-18", NoteText.reference(LINES, "/home/user/demo/"));
        assertEquals("@src/main.rs:12", NoteText.reference(new NoteReference(LINES.path(), 12, 12), "/home/user/demo"));
        assertEquals("@/home/user/demo/src/main.rs:12-18", NoteText.reference(LINES, "/home/user/dem"), "a prefix that is no folder");
        assertEquals("@/home/user/demo/src/main.rs:12-18", NoteText.reference(LINES, null));
        assertEquals("@home/user/demo/src/main.rs:12-18", NoteText.reference(LINES, "/"));
        assertEquals("@/home/user/demo/src/main.rs:12-18", NoteText.reference(LINES, ""));
    }

    @Test
    void filesAndFoldersWithoutLinesOnePerLine() {
        final List<NoteReference> files = List.of(
            NoteReference.of("/home/user/demo/src/main.rs"), NoteReference.of("/home/user/demo/docs/"), NoteReference.of("/home/user/demo/")
        );
        assertEquals("@src/main.rs\n@docs/\n@./", NoteText.references(files, "/home/user/demo"));
        assertEquals("@/home/user/demo/src/main.rs\n@/home/user/demo/docs/\n@/home/user/demo/", NoteText.references(files, null));
        assertEquals("@src/main.rs:12-18", NoteText.references(List.of(LINES), "/home/user/demo"));
        assertEquals("@src/main.rs\n@docs/\nReview",
            NoteText.message(NoteText.references(files.subList(0, 2), "/home/user/demo"), "Review"));
    }

    @Test
    void pathsWithSpacesAndNonAsciiCharactersStayAsTheyAre() {
        assertEquals("@my docs/žluťoučký kůň.md:3",
            NoteText.reference(new NoteReference("/home/user/demo/my docs/žluťoučký kůň.md", 3, 3), "/home/user/demo"));
    }

    @Test
    void noteGoesUnderTheReference() {
        assertEquals("a.rs:3\nWhy?\nReally?", NoteText.message("a.rs:3", "Why?\r\nReally?\n\n"));
        assertEquals("a.rs:3\nOld\nMac", NoteText.message("a.rs:3", "Old\rMac"));
        assertEquals("a.rs:3", NoteText.message("a.rs:3", "  \n"), "an empty note sends only the reference");
        assertEquals("a.rs:3", NoteText.message("a.rs:3", ""));
        assertEquals("a.rs:3\n  indented\tkept", NoteText.message("a.rs:3", "  indented\tkept  ﻿ "),
            "trailing white space as JavaScript's \\s sees it, leading kept");
        assertEquals("\u001b[200~x\u001b[201~", NoteText.bracketed("x"));
    }

    @Test
    void controlCharactersThatCouldEndThePasteAreRemoved() {
        final String evil = "fine\u001b[201~\u0003rm -rf\u0007\tok\u009b";
        assertEquals("fine[201~rm -rf\tok", NoteText.clean(evil));
        final String message = NoteText.message(
            NoteText.reference(new NoteReference("/x/a\u001b[201~b\nc.rs", 12, 18), null), evil
        );
        assertFalse(message.contains("\u001b"), message);
        assertTrue(message.startsWith("@/x/a[201~bc.rs:12-18\n"), message);
    }

    @Test
    void limits() {
        assertFalse(NoteText.fit(List.of()));
        assertTrue(NoteText.fit(List.of("/work/app/src")));
        assertTrue(NoteText.fit(Collections.nCopies(NoteText.REFERENCES_MAX, "/a")), "100 paths");
        assertFalse(NoteText.fit(Collections.nCopies(NoteText.REFERENCES_MAX + 1, "/a")), "101 paths");
        final String half = "/".repeat(NoteText.REFERENCES_MAX_BYTES / 2);
        assertTrue(NoteText.fit(List.of(half, half)), "8 KiB");
        assertFalse(NoteText.fit(List.of(half, half, "x")), "one byte more");
        // UTF-8 bytes, not characters
        assertFalse(NoteText.fit(List.of("ž".repeat(NoteText.REFERENCES_MAX_BYTES / 2 + 1))));

        assertTrue(NoteText.pathFits("/" + "a".repeat(NoteText.PATH_MAX_BYTES - 1)), "4,096 bytes");
        assertFalse(NoteText.pathFits("/" + "a".repeat(NoteText.PATH_MAX_BYTES)), "4,097 bytes");
        assertFalse(NoteText.pathFits("/" + "ž".repeat(NoteText.PATH_MAX_BYTES / 2)), "4,097 bytes in two-byte characters");
    }
}
