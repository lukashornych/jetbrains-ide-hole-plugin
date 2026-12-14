package io.github.lukashornych.hole.idea.hole;

import io.github.lukashornych.hole.idea.model.Library;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HoleCommandBuilderTest {

    private static final String HOLE = "/usr/local/bin/hole";
    private static final String ID = "r8tq2c";

    @Test
    void defaultsStartAgentInCurrentDirectoryWithInstanceId() {
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "--instance-id", ID),
            HoleCommandBuilder.start(HOLE, SandboxConfig.defaults(), ID)
        );
    }

    @Test
    void debugAddsDebugFlagAfterProjectPath() {
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "-d", "--instance-id", ID),
            HoleCommandBuilder.debug(HOLE, SandboxConfig.defaults(), ID)
        );
    }

    @Test
    void profileIsJoinedToAgentWithColon() {
        final SandboxConfig config = SandboxConfig.defaults().withProfile("research");
        assertEquals(
            List.of(HOLE, "start", "claude:research", ".", "--instance-id", ID),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
    }

    @Test
    void blankProfileIsLeftOut() {
        final SandboxConfig config = SandboxConfig.defaults().withProfile("  ");
        assertEquals("claude", HoleCommandBuilder.start(HOLE, config, ID).get(2));
    }

    @Test
    void allFlagsFollowMockupOrder() {
        final SandboxConfig config = SandboxConfig.defaults()
            .withWithDocker(true)
            .withUnrestrictedNetwork(true)
            .withTrustProject(true)
            .withDumpNetworkAccess(true)
            .withRebuild(true)
            .withUpdateAgents(true);
        assertEquals(
            List.of(
                HOLE, "start", "claude", ".",
                "-n", "-r", "--update-agents", "-u", "--with-docker", "--trust-project",
                "--instance-id", ID
            ),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
    }

    @Test
    void debugPutsDebugFlagBeforeOtherFlags() {
        final SandboxConfig config = SandboxConfig.defaults().withWithDocker(true).withRebuild(true);
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "-d", "-r", "--with-docker", "--instance-id", ID),
            HoleCommandBuilder.debug(HOLE, config, ID)
        );
    }

    @Test
    void librariesAreRepeatedInOrderWithReadWriteSuffix() {
        final SandboxConfig config = SandboxConfig.defaults().withLibraries(List.of(
            new Library("~/.m2/repository", false),
            new Library("/opt/shared libs", true)
        ));
        assertEquals(
            List.of(
                HOLE, "start", "claude", ".",
                "--library", "~/.m2/repository",
                "--library", "/opt/shared libs:rw",
                "--instance-id", ID
            ),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
    }

    @Test
    void blankLibraryRowsAreSkippedAndPathsTrimmed() {
        final SandboxConfig config = SandboxConfig.defaults().withLibraries(List.of(
            new Library("  ", true),
            new Library(" /lib ", false)
        ));
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "--library", "/lib", "--instance-id", ID),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
    }

    @Test
    void agentArgsFollowSeparatorAndAreSplitLikeShellWords() {
        final SandboxConfig config = SandboxConfig.defaults().withAgentArgs("--model opus -p \"explain this function\" 'a b'");
        assertEquals(
            List.of(
                HOLE, "start", "claude", ".", "--instance-id", ID,
                "--", "--model", "opus", "-p", "explain this function", "a b"
            ),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
    }

    @Test
    void emptyQuotedAgentArgIsKept() {
        final SandboxConfig config = SandboxConfig.defaults().withAgentArgs("-p \"\" --x");
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "--instance-id", ID, "--", "-p", "", "--x"),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
    }

    @Test
    void blankAgentArgsAddNoSeparator() {
        final SandboxConfig config = SandboxConfig.defaults().withAgentArgs("   ");
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "--instance-id", ID),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
    }

    @Test
    void debugLeavesOutAgentArgs() {
        final SandboxConfig config = SandboxConfig.defaults().withAgentArgs("--model opus");
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "-d", "--instance-id", ID),
            HoleCommandBuilder.debug(HOLE, config, ID)
        );
    }

    @Test
    void codexGetsNoAltScreenSoClickedFileLinksReachTheIde() {
        final SandboxConfig config = SandboxConfig.defaults().withAgent("codex");
        assertEquals(
            List.of(HOLE, "start", "codex", ".", "--instance-id", ID, "--", "--no-alt-screen"),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
        assertEquals(
            List.of(HOLE, "start", "codex", ".", "-d", "--instance-id", ID),
            HoleCommandBuilder.debug(HOLE, config, ID)
        );
    }

    @Test
    void builtinAgentArgsPrecedeUserArgsAndAreNotRepeated() {
        final SandboxConfig config = SandboxConfig.defaults().withAgent(" codex ").withProfile("review");
        // `codex exec x --no-alt-screen` is rejected, `codex --no-alt-screen exec x` is not
        assertEquals(
            List.of(HOLE, "start", "codex:review", ".", "--instance-id", ID, "--", "--no-alt-screen", "exec", "x"),
            HoleCommandBuilder.start(HOLE, config.withAgentArgs("exec x"), ID)
        );
        assertEquals(
            List.of(HOLE, "start", "codex:review", ".", "--instance-id", ID, "--", "-m", "o3", "--no-alt-screen"),
            HoleCommandBuilder.start(HOLE, config.withAgentArgs("-m o3 --no-alt-screen"), ID)
        );
    }

    @Test
    void agentEnvironmentGoesBeforeTheInstanceIdAfterTheMountsAndAlsoToTheDebugShell() {
        final SandboxConfig config = SandboxConfig.defaults().withImagePaste(false).withLibraries(List.of(new Library("/lib", false)));
        final SessionHook hook = new SessionHook("/s", List.of("--settings", "/tmp/hole-idea-session/claude-settings.json"));
        final List<String> environment = List.of("A=1", "B=x y");
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "--library", "/lib", "--library", "/p:/tmp/hole-idea-paste",
                "--library", "/s:/tmp/hole-idea-session:rw", "--env", "A=1", "--env", "B=x y", "--instance-id", ID,
                "--", "--settings", "/tmp/hole-idea-session/claude-settings.json"),
            HoleCommandBuilder.start(HOLE, config, ID, "/p", hook, environment)
        );
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "-d", "--library", "/lib", "--env", "A=1", "--env", "B=x y", "--instance-id", ID),
            HoleCommandBuilder.debug(HOLE, config, ID, null, environment)
        );
    }

    @Test
    void claudeGetsTheMouseClicksVariableUnlessTheSettingsDefineIt() {
        assertEquals(List.of("CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1"), HoleCommandBuilder.builtinEnvironment("claude", Set.of()));
        assertEquals(List.of("CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1"), HoleCommandBuilder.builtinEnvironment(" claude ", Set.of("OTHER")));
        assertEquals(List.of(), HoleCommandBuilder.builtinEnvironment("claude", Set.of("CLAUDE_CODE_DISABLE_MOUSE_CLICKS")));
        assertEquals(List.of(), HoleCommandBuilder.builtinEnvironment("codex", Set.of()));
        assertEquals(List.of(), HoleCommandBuilder.builtinEnvironment("my-agent", Set.of()));
    }

    @Test
    void projectPathIsPassedVerbatimIncludingSpaces() {
        final SandboxConfig config = SandboxConfig.defaults().withProjectPath("/Users/me/my project");
        assertEquals("/Users/me/my project", HoleCommandBuilder.start(HOLE, config, ID).get(3));
        assertEquals("../other", HoleCommandBuilder.start(HOLE, config.withProjectPath("../other"), ID).get(3));
    }

    @Test
    void blankProjectPathFallsBackToCurrentDirectory() {
        final SandboxConfig config = SandboxConfig.defaults().withProjectPath(" ");
        assertEquals(".", HoleCommandBuilder.start(HOLE, config, ID).get(3));
    }

    @Test
    void executableWithSpacesIsOneArgument() {
        final List<String> command = HoleCommandBuilder.start("/Users/me/my tools/hole", SandboxConfig.defaults(), ID);
        assertEquals("/Users/me/my tools/hole", command.get(0));
        assertEquals("start", command.get(1));
    }

    @Test
    void fullConfiguration() {
        final SandboxConfig config = new SandboxConfig(
            "codex", "review", "/work/acme-shop",
            true, true, true, true, true, true, true,
            List.of(new Library("~/lib", true)),
            "--full-auto"
        );
        assertEquals(
            List.of(
                HOLE, "start", "codex:review", "/work/acme-shop",
                "-n", "-r", "--update-agents", "-u", "--with-docker", "--trust-project",
                "--library", "~/lib:rw",
                "--instance-id", ID,
                "--", "--no-alt-screen", "--full-auto"
            ),
            HoleCommandBuilder.start(HOLE, config, ID)
        );
        assertEquals(
            List.of(
                HOLE, "start", "codex:review", "/work/acme-shop", "-d",
                "-n", "-r", "--update-agents", "-u", "--with-docker", "--trust-project",
                "--library", "~/lib:rw",
                "--instance-id", ID
            ),
            HoleCommandBuilder.debug(HOLE, config, ID)
        );
    }

    @Test
    void pasteDirectoryIsMountedReadOnlyAfterTheLibrariesAndBeforeTheInstanceId() {
        final SandboxConfig config = SandboxConfig.defaults()
            .withLibraries(List.of(new Library("~/lib", true)))
            .withAgentArgs("--model opus");
        final String paste = "/home/dev/.hole/idea-paste/" + ID;
        assertEquals(
            List.of(
                HOLE, "start", "claude", ".",
                "--library", "~/lib:rw",
                "--library", paste + ":/tmp/hole-idea-paste",
                "--instance-id", ID,
                "--", "--model", "opus"
            ),
            HoleCommandBuilder.start(HOLE, config, ID, paste)
        );
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "-d", "--library", "~/lib:rw", "--library", paste + ":/tmp/hole-idea-paste", "--instance-id", ID),
            HoleCommandBuilder.debug(HOLE, config, ID, paste)
        );
    }

    @Test
    void noPasteDirectoryNoPasteLibrary() {
        assertEquals(List.of(HOLE, "start", "claude", ".", "--instance-id", ID), HoleCommandBuilder.start(HOLE, SandboxConfig.defaults(), ID, null));
        assertEquals(HoleCommandBuilder.start(HOLE, SandboxConfig.defaults(), ID), HoleCommandBuilder.start(HOLE, SandboxConfig.defaults(), ID, null));
    }

    @Test
    void rejectsMalformedInstanceId() {
        assertThrows(IllegalArgumentException.class, () -> HoleCommandBuilder.start(HOLE, SandboxConfig.defaults(), "ABC123"));
        assertThrows(IllegalArgumentException.class, () -> HoleCommandBuilder.start(HOLE, SandboxConfig.defaults(), "abc12"));
        assertThrows(IllegalArgumentException.class, () -> HoleCommandBuilder.debug(HOLE, SandboxConfig.defaults(), "abc-12"));
    }

    @Test
    void rejectsBlankAgent() {
        assertThrows(IllegalArgumentException.class, () -> HoleCommandBuilder.start(HOLE, SandboxConfig.defaults().withAgent(" "), ID));
    }

    @Test
    void listJsonWithAndWithoutFilterSkipsGc() {
        assertEquals(List.of(HOLE, "list", "--json", "--no-gc"), HoleCommandBuilder.listJson(HOLE, null));
        assertEquals(List.of(HOLE, "list", "--json", "--no-gc", ID), HoleCommandBuilder.listJson(HOLE, ID));
    }

    @Test
    void versionAndSettingsGet() {
        assertEquals(List.of(HOLE, "version"), HoleCommandBuilder.version(HOLE));
        assertEquals(List.of(HOLE, "settings", "get", "global"), HoleCommandBuilder.settingsGetGlobal(HOLE));
        assertEquals(List.of(HOLE, "settings", "get", "project", "/work/my project"),
            HoleCommandBuilder.settingsGetProject(HOLE, "/work/my project"));
    }

    @Test
    void returnedListIsImmutable() {
        final List<String> command = HoleCommandBuilder.start(HOLE, SandboxConfig.defaults(), ID);
        assertThrows(UnsupportedOperationException.class, () -> command.add("x"));
    }

    @Test
    void modifyCommandsNameTheSandboxByPathAndInstanceId() {
        assertEquals(List.of(HOLE, "modify", "/work/my project", "network.allow", "list", "--instance-id", "k3x9a2", "--json"),
            HoleCommandBuilder.modifyList(HOLE, "/work/my project", "k3x9a2", "network.allow"));
        assertEquals(List.of(HOLE, "modify", "/work/acme", "network.allow", "list-blocked", "--instance-id", "k3x9a2", "--json"),
            HoleCommandBuilder.modifyListBlocked(HOLE, "/work/acme", "k3x9a2", "network.allow"));
        assertEquals(List.of(HOLE, "modify", "/work/acme", "network.hostGatewayDomains", "add", "*.example.com:443,80",
                "db.example.com", "--instance-id", "k3x9a2"),
            HoleCommandBuilder.modifyAdd(HOLE, "/work/acme", "k3x9a2", "network.hostGatewayDomains",
                List.of("*.example.com:443,80", "db.example.com")));
        assertEquals(List.of(HOLE, "modify", "/work/acme", "network.allow", "remove", "a.example.com", "--instance-id", "k3x9a2"),
            HoleCommandBuilder.modifyRemove(HOLE, "/work/acme", "k3x9a2", "network.allow", List.of("a.example.com")));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> HoleCommandBuilder.modifyAdd(HOLE, "/work/acme", "k3x9a2", "network.allow", List.of()));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> HoleCommandBuilder.modifyList(HOLE, "/work/acme", "BAD", "network.allow"));
    }

    @Test
    void settingsResolveTakesTheSpecAndThePathOnly() {
        assertEquals(
            List.of(HOLE, "settings", "resolve", "claude:research", "/work/demo"),
            HoleCommandBuilder.settingsResolve(HOLE, "claude:research", "/work/demo")
        );
    }

    @Test
    void sessionHookIsMountedReadWriteAfterThePasteFolderAndItsArgumentsFollowTheUsers() {
        final SandboxConfig config = SandboxConfig.defaults().withAgentArgs("--model opus");
        final SessionHook hook = new SessionHook("/home/user/.hole/idea-session/" + ID,
            List.of("--settings", "/tmp/hole-idea-session/claude-settings.json", "--resume", "3f2a"));
        assertEquals(
            List.of(HOLE, "start", "claude", ".", "--library", "/home/user/.hole/idea-paste/" + ID + ":/tmp/hole-idea-paste",
                "--library", "/home/user/.hole/idea-session/" + ID + ":/tmp/hole-idea-session:rw",
                "--instance-id", ID, "--", "--model", "opus",
                "--settings", "/tmp/hole-idea-session/claude-settings.json", "--resume", "3f2a"),
            HoleCommandBuilder.start(HOLE, config, ID, "/home/user/.hole/idea-paste/" + ID, hook)
        );
    }

    @Test
    void sessionHookAddsTheSeparatorWhenThereAreNoUserArguments() {
        final SessionHook hook = new SessionHook("/s", List.of("-c", "hooks.SessionStart=[]"));
        assertEquals(
            List.of(HOLE, "start", "codex", ".", "--library", "/s:/tmp/hole-idea-session:rw", "--instance-id", ID,
                "--", "--no-alt-screen", "-c", "hooks.SessionStart=[]"),
            HoleCommandBuilder.start(HOLE, SandboxConfig.defaults().withAgent("codex").withImagePaste(false), ID, null, hook)
        );
    }

    @Test
    void sessionHookCommandStaysByteIdentical() {
        // Codex trusts the hook by its hash: any change makes every user review it again
        assertEquals(
            "cat >> /tmp/hole-idea-session/events.jsonl; echo >> /tmp/hole-idea-session/events.jsonl",
            HoleCommandBuilder.SESSION_HOOK_COMMAND
        );
    }
}
