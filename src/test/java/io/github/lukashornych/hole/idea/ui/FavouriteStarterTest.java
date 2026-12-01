package io.github.lukashornych.hole.idea.ui;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A favourite with a stored project path starts there at once when it exists; otherwise the location is asked.
 */
class FavouriteStarterTest {

    private static final Path ROOT = Path.of("/work/acme-cms");
    private static final Map<String, String> ENV = Map.of("HOME", "/home/user");
    private static final Set<Path> DIRECTORIES = Set.of(ROOT, Path.of("/work/acme-cms-worktrees/fix"), Path.of("/home/user/libs/my_lib"));

    @Test
    void existingStoredPathStartsDirectly() {
        assertEquals(".", FavouriteStarter.storedStartPath(".", ROOT, ENV, DIRECTORIES::contains), "`.` stays `.` in the command");
        assertEquals("../acme-cms-worktrees/fix",
            FavouriteStarter.storedStartPath(" ../acme-cms-worktrees/fix ", ROOT, ENV, DIRECTORIES::contains), "relative to the project root");
        assertEquals("/work/acme-cms-worktrees/fix",
            FavouriteStarter.storedStartPath("/work/acme-cms-worktrees/fix", ROOT, ENV, DIRECTORIES::contains));
    }

    @Test
    void tildeIsExpandedForHole() {
        assertEquals("/home/user/libs/my_lib", FavouriteStarter.storedStartPath("~/libs/my_lib", ROOT, ENV, DIRECTORIES::contains));
    }

    @Test
    void missingStoredPathAsksForTheLocation() {
        assertNull(FavouriteStarter.storedStartPath("/work/gone", ROOT, ENV, DIRECTORIES::contains));
        assertNull(FavouriteStarter.storedStartPath("~/gone", ROOT, ENV, DIRECTORIES::contains));
        assertNull(FavouriteStarter.storedStartPath("bad\u0000path", ROOT, ENV, path -> true), "not a valid path");
    }
}
