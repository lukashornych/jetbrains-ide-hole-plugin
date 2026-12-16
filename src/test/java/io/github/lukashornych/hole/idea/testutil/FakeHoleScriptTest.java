package io.github.lukashornych.hole.idea.testutil;

import com.intellij.execution.process.UnixProcessManager;
import io.github.lukashornych.hole.idea.hole.HoleCommandBuilder;
import io.github.lukashornych.hole.idea.hole.HoleListClient;
import io.github.lukashornych.hole.idea.model.InstanceInfo;
import io.github.lukashornych.hole.idea.model.InstanceStatus;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.process.CliException;
import io.github.lukashornych.hole.idea.process.CliResult;
import io.github.lukashornych.hole.idea.process.CliRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Checks the fake `hole start` lifecycle the later session tests rely on: status transitions, SIGINT teardown with
 * exit code 130, start failures, duplicate IDs and the hang mode. Runs without a pty (plain {@link ProcessBuilder});
 * the signal goes through {@link UnixProcessManager} exactly as the plugin will send it.
 */
class FakeHoleScriptTest {

    @TempDir
    Path temp;

    private FakeHole hole;
    private HoleListClient client;
    private final List<Process> processes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        this.hole = FakeHole.install(this.temp.resolve("fake"));
        this.client = new HoleListClient(this.hole.executable().toString(), new CliRunner(this.hole::environment));
        this.hole.environment().put("FAKE_HOLE_RUNNING_AFTER", "0.3");
    }

    @AfterEach
    void tearDown() {
        this.processes.forEach(Process::destroyForcibly);
    }

    @Test
    void startRunsThroughStatusesAndSigintTearsDown() throws Exception {
        final Process process = start("abc123");
        waitForStatus("abc123", InstanceStatus.RUNNING);

        final InstanceInfo info = this.client.list("abc123").get(0);
        assertEquals(process.pid(), info.pid(), "pid is the `hole start` process the plugin signals");
        assertEquals(this.temp.toRealPath().toString(), info.projectPath(), "`.` resolved against the working directory");

        assertEquals(0, UnixProcessManager.sendSignal((int) process.pid(), UnixProcessManager.SIGINT));
        assertTrue(process.waitFor(10, TimeUnit.SECONDS), "teardown finishes");
        assertEquals(130, process.exitValue());
        assertTrue(this.client.listAll().isEmpty());
        assertTrue(output(process).contains("Instance ID: abc123"));
    }

    @Test
    void exitFromWithinEndsWithZero() throws Exception {
        this.hole.environment().put("FAKE_HOLE_EXIT_AFTER", "0.6");
        final Process process = start("abc123");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue());
        assertTrue(this.client.listAll().isEmpty());
    }

    @Test
    void startPrintsTheRequestedVariableOfItsEnvironment() throws Exception {
        this.hole.environment().put("FAKE_HOLE_PRINT_ENV", "PROJECT_PATH");
        this.hole.environment().put("PROJECT_PATH", "/home/user/project");
        this.hole.environment().put("FAKE_HOLE_EXIT_AFTER", "0.3");
        final Process process = start("abc123");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertTrue(output(process).contains("Instance ID: abc123\nPROJECT_PATH=/home/user/project\n"), output(process));
    }

    @Test
    void startWritesTheClipboardThroughOsc52() throws Exception {
        final String text = "žluťoučký kůň " + "x".repeat(100);
        this.hole.environment().put("FAKE_HOLE_OSC52", text);
        this.hole.environment().put("FAKE_HOLE_EXIT_AFTER", "0.3");
        final Process process = start("abc123");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        final String base64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        assertTrue(output(process).contains("Instance ID: abc123\n\033]52;c;" + base64 + "\007"), output(process));
    }

    @Test
    void startAsksForBracketedPasteAndLogsItsInput() throws Exception {
        this.hole.environment().put("FAKE_HOLE_BRACKETED_PASTE", "1");
        final Process process = start("abc123");
        waitForStatus("abc123", InstanceStatus.RUNNING);

        process.getOutputStream().write("\033[200~@a.md:3\nWhy?\033[201~\n".getBytes(StandardCharsets.UTF_8));
        process.getOutputStream().flush();

        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!this.hole.input().contains("Why?") && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertEquals("\033[200~@a.md:3\nWhy?\033[201~\n", this.hole.input());
        assertTrue(output(process).contains("Instance ID: abc123\n\033[?2004h"), output(process));
        assertEquals(0, UnixProcessManager.sendSignal((int) process.pid(), UnixProcessManager.SIGINT));
        assertTrue(process.waitFor(10, TimeUnit.SECONDS), "the reader does not keep it alive");
    }

    @Test
    void startFailureExitsWithConfiguredCode() throws Exception {
        this.hole.environment().put("FAKE_HOLE_START_EXIT", "1");
        final Process process = start("abc123");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(1, process.exitValue());
        assertTrue(this.client.listAll().isEmpty());
    }

    @Test
    void duplicateInstanceIdIsRejected() throws Exception {
        this.hole.putInstance("abc123", "running");
        final Process process = start("abc123");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(1, process.exitValue());
        assertEquals("[ERROR] instance ID 'abc123' is already in use by /work/demo\n",
            new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    @Test
    void leftoversOfAnAbandonedSandboxAreRejected() throws Exception {
        this.hole.putLeftovers("abc123");
        final Process process = start("abc123");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(1, process.exitValue());
        assertEquals("[ERROR] instance ID 'abc123' has leftovers of an abandoned sandbox; run 'hole list' to clean them up\n",
            new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    @Test
    void versionIsConfigurable() throws Exception {
        final CliRunner runner = new CliRunner(this.hole::environment);
        final String executable = this.hole.executable().toString();
        assertEquals("hole 2.6.0\n", runner.run(List.of(executable, "version"), null, Duration.ofSeconds(10)).stdout());
        this.hole.mode("old");
        assertEquals("hole 2.5.0\n", runner.run(List.of(executable, "version"), null, Duration.ofSeconds(10)).stdout());
        this.hole.environment().put("FAKE_HOLE_VERSION", "hole development (abc1234)");
        assertEquals("hole development (abc1234)\n", runner.run(List.of(executable, "version"), null, Duration.ofSeconds(10)).stdout());
    }

    @Test
    void olderHoleRejectsTheNewOptions() throws Exception {
        this.hole.mode("old");
        final CliResult list = new CliRunner(this.hole::environment)
            .run(HoleCommandBuilder.listJson(this.hole.executable().toString(), null), null, Duration.ofSeconds(10));
        assertEquals(1, list.exitCode());
        assertEquals("[ERROR] unknown option '--json'; run 'hole help' for usage", list.firstStderrLine());

        final Process process = start("abc123");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(1, process.exitValue());
        assertTrue(new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).contains("unknown option '--instance-id'"));
    }

    @Test
    void startAcceptsEnvFromTwoNineAndRejectsItBefore() throws Exception {
        this.hole.environment().put("FAKE_HOLE_EXIT_AFTER", "0.3");
        final List<String> command = HoleCommandBuilder.start(this.hole.executable().toString(),
            SandboxConfig.defaults().withImagePaste(false), "abc123", null, null, List.of("CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1"));

        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.8.0");
        final Process older = run(command);
        assertTrue(older.waitFor(10, TimeUnit.SECONDS));
        assertEquals(1, older.exitValue());
        assertEquals("[ERROR] unknown option '--env'; run 'hole help' for usage\n",
            new String(older.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));

        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.9.0");
        final Process supported = run(command);
        assertTrue(supported.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, supported.exitValue(), new String(supported.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));

        final Process reserved = run(HoleCommandBuilder.start(this.hole.executable().toString(),
            SandboxConfig.defaults().withImagePaste(false), "abc124", null, null, List.of("DOCKER_HOST=x")));
        assertTrue(reserved.waitFor(10, TimeUnit.SECONDS));
        assertEquals(1, reserved.exitValue());
        assertEquals("[ERROR] --env cannot set DOCKER_HOST: Hole sets it itself\n",
            new String(reserved.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    private Process run(List<String> command) throws Exception {
        final ProcessBuilder builder = new ProcessBuilder(command).directory(this.temp.toFile());
        builder.environment().clear();
        builder.environment().putAll(this.hole.environment());
        final Process process = builder.start();
        this.processes.add(process);
        return process;
    }

    @Test
    void settingsResolveAnswersFromTwoEightAndLogsOnStderr() throws Exception {
        final CliRunner runner = new CliRunner(this.hole::environment);
        final List<String> command = HoleCommandBuilder.settingsResolve(this.hole.executable().toString(), "claude", this.temp.toString());

        final CliResult old = runner.run(command, null, Duration.ofSeconds(10));
        assertEquals(1, old.exitCode());
        assertEquals("invalid settings subcommand 'resolve'; expected create, open or get", old.errorMessage());

        this.hole.environment().put("FAKE_HOLE_VERSION", "hole 2.8.0");
        final CliResult empty = runner.run(command, null, Duration.ofSeconds(10));
        assertEquals(0, empty.exitCode());
        assertEquals("{}\n", empty.stdout());
        assertTrue(empty.stderr().startsWith("[INFO] "), empty.stderr());

        final Path json = Files.writeString(this.temp.resolve("resolved.json"), "{\"container\": {\"docker\": true}}\n");
        this.hole.environment().put("FAKE_HOLE_RESOLVE_JSON", json.toString());
        assertEquals("{\"container\": {\"docker\": true}}\n", runner.run(command, null, Duration.ofSeconds(10)).stdout());

        this.hole.environment().put("FAKE_HOLE_RESOLVE_EXIT", "1");
        final CliResult failed = runner.run(command, null, Duration.ofSeconds(10));
        assertEquals(1, failed.exitCode());
        assertEquals("", failed.stdout());
        assertEquals("fake resolve failure", failed.errorMessage());

        this.hole.environment().remove("FAKE_HOLE_RESOLVE_EXIT");
        final List<String> withSeparator = new ArrayList<>(command);
        withSeparator.add("--");
        assertEquals(1, runner.run(withSeparator, null, Duration.ofSeconds(10)).exitCode());
    }

    @Test
    void startAppendsTheSessionEventToTheReadWriteSessionLibrary() throws Exception {
        final Path folder = Files.createDirectories(this.temp.resolve("session"));
        this.hole.environment().put("FAKE_HOLE_SESSION_EVENT", "{\"session_id\":\"s-1\",\"source\":\"startup\"}");
        this.hole.environment().put("FAKE_HOLE_EXIT_AFTER", "0.3");
        final List<String> command = HoleCommandBuilder.start(this.hole.executable().toString(), SandboxConfig.defaults(), "abc123",
            null, new io.github.lukashornych.hole.idea.hole.SessionHook(folder.toString(), List.of("--settings", "x")));
        final ProcessBuilder builder = new ProcessBuilder(command).directory(this.temp.toFile());
        builder.environment().clear();
        builder.environment().putAll(this.hole.environment());
        final Process process = builder.start();
        this.processes.add(process);
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals("{\"session_id\":\"s-1\",\"source\":\"startup\"}\n", Files.readString(folder.resolve("events.jsonl")));
    }

    @Test
    void hangModeIgnoresSigintAndNeedsSigkill() throws Exception {
        this.hole.environment().put("FAKE_HOLE_HANG", "1");
        final Process process = start("abc123");
        waitForStatus("abc123", InstanceStatus.RUNNING);

        UnixProcessManager.sendSignal((int) process.pid(), UnixProcessManager.SIGINT);
        assertTrue(!process.waitFor(800, TimeUnit.MILLISECONDS), "SIGINT is ignored");

        UnixProcessManager.sendSignal((int) process.pid(), UnixProcessManager.SIGKILL);
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(137, process.exitValue());
    }

    private Process start(String id) throws IOException {
        final List<String> command = HoleCommandBuilder.start(this.hole.executable().toString(), SandboxConfig.defaults(), id);
        final ProcessBuilder builder = new ProcessBuilder(command).directory(this.temp.toFile());
        builder.environment().clear();
        builder.environment().putAll(this.hole.environment());
        builder.redirectOutput(Files.createTempFile(this.temp, "out", ".log").toFile());
        final Process process = builder.start();
        this.processes.add(process);
        return process;
    }

    private String output(Process process) throws IOException {
        // stdout is redirected to the newest out*.log file
        try (var files = Files.list(this.temp)) {
            final Path log = files.filter(p -> p.getFileName().toString().startsWith("out")).findFirst().orElseThrow();
            return Files.readString(log);
        }
    }

    private void waitForStatus(String id, InstanceStatus status) throws CliException, InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            final List<InstanceInfo> instances = this.client.list(id);
            if (!instances.isEmpty() && instances.get(0).status() == status) {
                return;
            }
            Thread.sleep(50);
        }
        fail("Instance " + id + " did not reach " + status);
    }
}
