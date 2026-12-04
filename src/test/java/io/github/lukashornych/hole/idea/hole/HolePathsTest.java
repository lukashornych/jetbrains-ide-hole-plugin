package io.github.lukashornych.hole.idea.hole;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The cases of Hole's `internal/hostenv` tests, so the plugin reads paths of `hole settings resolve` like Hole.
 */
class HolePathsTest {

    private static final Map<String, String> ENV = Map.of(
        "HOLE_TEST_ONE", "one", "HOLE_TEST_TWO", "two", "HOLE_TEST_SELF", "${HOLE_TEST_SELF}",
        "HOLE_OUTER", "$HOLE_INNER", "HOLE_INNER", "boom", "HOLE_TEST_DIR", "/opt/data"
    );
    private static final Path HOME = Path.of("/home/tester");
    private static final Path PROJECT = Path.of("/projects/demo");

    @Test
    void expandsBracedAndBareVariablesAndLeavesUndefinedOnes() {
        assertEquals("one/x", HolePaths.expandEnvVars("${HOLE_TEST_ONE}/x", ENV));
        assertEquals("one/x", HolePaths.expandEnvVars("$HOLE_TEST_ONE/x", ENV));
        assertEquals("one/one", HolePaths.expandEnvVars("$HOLE_TEST_ONE/$HOLE_TEST_ONE", ENV));
        assertEquals("one-two", HolePaths.expandEnvVars("${HOLE_TEST_ONE}-${HOLE_TEST_TWO}", ENV));
        assertEquals("${HOLE_TEST_MISSING}/x", HolePaths.expandEnvVars("${HOLE_TEST_MISSING}/x", ENV));
        assertEquals("$HOLE_TEST_MISSING/x", HolePaths.expandEnvVars("$HOLE_TEST_MISSING/x", ENV));
        assertEquals("one/$HOLE_TEST_MISSING", HolePaths.expandEnvVars("$HOLE_TEST_ONE/$HOLE_TEST_MISSING", ENV));
        assertEquals("/plain/path", HolePaths.expandEnvVars("/plain/path", ENV));
        assertEquals("/a$/b", HolePaths.expandEnvVars("/a$/b", ENV));
    }

    @Test
    void expandedValuesAreNotScannedAgain() {
        assertEquals("${HOLE_TEST_SELF}", HolePaths.expandEnvVars("${HOLE_TEST_SELF}", ENV));
        assertEquals("$HOLE_INNER", HolePaths.expandEnvVars("${HOLE_OUTER}", ENV));
    }

    @Test
    void stripsTrailingSlashes() {
        assertEquals("/a/b", HolePaths.stripTrailingSlashes("/a/b/"));
        assertEquals("/a/b", HolePaths.stripTrailingSlashes("/a/b///"));
        assertEquals("/", HolePaths.stripTrailingSlashes("/"));
        assertEquals("a", HolePaths.stripTrailingSlashes("a/"));
        assertEquals("", HolePaths.stripTrailingSlashes(""));
    }

    @Test
    void resolvesHostPaths() {
        assertEquals("/etc/hosts", host("/etc/hosts"));
        assertEquals("/home/tester/.npmrc", host("~/.npmrc"));
        assertEquals("/home/tester", host("~"));
        assertEquals("/projects/demo/sub/dir", host("sub/dir"));
        assertEquals("/opt/data/file", host("${HOLE_TEST_DIR}/file"));
        assertEquals("/etc/dir", host("/etc/dir/"));
        assertEquals("/opt/data", host("$HOLE_TEST_DIR"));
        assertEquals("/projects/demo", host(""));
        assertEquals("/home/tester/.claude", host("~/.claude/"));
    }

    @Test
    void resolvesContainerPaths() {
        assertEquals("/home/tester/.config", HolePaths.resolveContainerPath("~/.config", PROJECT, HOME, ENV).orElseThrow().toString());
        assertEquals("/projects/demo/libs/dep", HolePaths.resolveContainerPath("libs/dep", PROJECT, HOME, ENV).orElseThrow().toString());
        assertEquals("/opt/libs", HolePaths.resolveContainerPath("/opt/libs", PROJECT, HOME, ENV).orElseThrow().toString());
    }

    @Test
    void containerValuesExpandHomeToTheSandboxHome() {
        assertEquals("/home/tester/.claude-work", HolePaths.expandContainerValue("$HOME/.claude-work", HOME, Map.of("HOME", "/elsewhere")));
        assertEquals("/home/tester/one", HolePaths.expandContainerValue("${HOME}/$HOLE_TEST_ONE", HOME, ENV));
    }

    @Test
    void homeComesFromTheEnvironmentFirst() {
        assertEquals(Path.of("/home/someone"), HolePaths.home(Map.of("HOME", "/home/someone")));
        assertEquals(Path.of(System.getProperty("user.home")), HolePaths.home(Map.of("HOME", " ")));
        assertEquals(Path.of(System.getProperty("user.home")), HolePaths.home(Map.of()));
    }

    private static String host(String raw) {
        return HolePaths.resolveHostPath(raw, PROJECT, HOME, ENV).orElseThrow().toString();
    }
}
