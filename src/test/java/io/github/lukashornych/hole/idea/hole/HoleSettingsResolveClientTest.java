package io.github.lukashornych.hole.idea.hole;

import io.github.lukashornych.hole.idea.process.CliRunner;
import io.github.lukashornych.hole.idea.testutil.FakeHole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * `hole settings resolve` against the fake `hole`.
 */
class HoleSettingsResolveClientTest {

    @TempDir
    Path temp;

    private FakeHole hole;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        this.hole = FakeHole.install(this.temp.resolve("fake"));
        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.8.0");
        this.project = Files.createDirectories(this.temp.resolve("demo"));
    }

    @Test
    void printedDocumentIsParsedAndStderrIsIgnored() throws Exception {
        final Path json = Files.writeString(this.temp.resolve("resolved.json"),
            "{\"files\": {\"include\": {\"~/.claude\": \"~/.claude\"}}}");
        this.hole.environment().put("FAKE_HOLE_RESOLVE_JSON", json.toString());

        final HoleSettingsResolveClient.Resolution resolution = client(this.hole.environment()).resolve("claude:work", this.project);

        assertTrue(resolution.isResolved(), resolution.failure());
        assertEquals(Map.of("~/.claude", "~/.claude"), resolution.settings().includes());
        assertEquals("settings resolve claude:work " + this.project, this.hole.calls().get(0));
    }

    @Test
    void noSettingsFilesGiveAnEmptyDocument() {
        final HoleSettingsResolveClient.Resolution resolution = client(this.hole.environment()).resolve("claude", this.project);
        assertTrue(resolution.isResolved());
        assertEquals(List.of(), resolution.settings().networkAllow());
    }

    @Test
    void invalidJsonFailsWithoutQuotingTheContent() throws Exception {
        final Path json = Files.writeString(this.temp.resolve("resolved.json"), "{\"environment\": {\"TOKEN\": \"secret-value\"");
        this.hole.environment().put("FAKE_HOLE_RESOLVE_JSON", json.toString());

        final HoleSettingsResolveClient.Resolution resolution = client(this.hole.environment()).resolve("claude", this.project);

        assertFalse(resolution.isResolved());
        assertEquals(HoleSettingsResolveClient.UNREADABLE, resolution.failure());
        assertFalse(resolution.toString().contains("secret-value"));
    }

    @Test
    void failureCarriesHolesMessage() {
        this.hole.environment().put("FAKE_HOLE_RESOLVE_EXIT", "1");
        this.hole.environment().put("FAKE_HOLE_RESOLVE_MESSAGE", "unknown profile 'nope'; available profiles: work");

        final HoleSettingsResolveClient.Resolution resolution = client(this.hole.environment()).resolve("claude:nope", this.project);

        assertFalse(resolution.isResolved());
        assertNull(resolution.settings());
        assertEquals("unknown profile 'nope'; available profiles: work", resolution.failure());
    }

    @Test
    void olderHoleAnswersWithItsError() {
        this.hole.environment().remove("FAKE_HOLE_VERSION");
        final HoleSettingsResolveClient.Resolution resolution = client(this.hole.environment()).resolve("claude", this.project);
        assertFalse(resolution.isResolved());
        assertTrue(resolution.failure().contains("invalid settings subcommand 'resolve'"), resolution.failure());
    }

    @Test
    void runsWithTheEnvironmentOfTheStart() throws Exception {
        final Path global = Files.writeString(this.temp.resolve("generated-settings.json"), "{\"container\": {\"docker\": true}}");
        final Map<String, String> startEnvironment = new HashMap<>(this.hole.environment());
        startEnvironment.put("HOLE_SETTINGS_FILE", global.toString());

        assertFalse(client(this.hole.environment()).resolve("claude", this.project).settings().dockerByDefault());
        assertTrue(client(startEnvironment).resolve("claude", this.project).settings().dockerByDefault());
    }

    private HoleSettingsResolveClient client(Map<String, String> environment) {
        final Map<String, String> copy = Map.copyOf(environment);
        return new HoleSettingsResolveClient(this.hole.executable().toString(), new CliRunner(() -> copy));
    }
}
