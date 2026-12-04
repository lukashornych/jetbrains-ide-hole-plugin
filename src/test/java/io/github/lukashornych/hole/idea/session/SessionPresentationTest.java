package io.github.lukashornych.hole.idea.session;

import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.session.SessionPresentation.RestartChange;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionPresentationTest {

    @Test
    void titleUsesAgentTitleOrProjectFolder() {
        final SandboxConfig config = SandboxConfig.defaults().withProfile("research");
        assertEquals("claude:research · ✳ Fix EntityIndexTest", SessionPresentation.tabTitle(config, "✳ Fix EntityIndexTest", "acme-cms"));
        assertEquals("claude:research · acme-cms", SessionPresentation.tabTitle(config, "", "acme-cms"));
        assertEquals("claude · acme-cms", SessionPresentation.tabTitle(SandboxConfig.defaults(), " \u0007 ", "acme-cms"));
    }

    @Test
    void longAndControlCharacterTitlesAreCleaned() {
        assertEquals("a b", SessionPresentation.cleanTitle("a\u001b\tb\n"));
        final String shortened = SessionPresentation.cleanTitle("x".repeat(200));
        assertEquals(SessionPresentation.MAX_TITLE_LENGTH, shortened.length());
        assertTrue(shortened.endsWith("…"));
    }

    @Test
    void tooltipEscapesHtml() {
        assertEquals("<html>Instance: r8tq2c<br>Project: /work/&lt;x&gt;</html>", SessionPresentation.tooltip("r8tq2c", "/work/<x>"));
    }

    @Test
    void restartQuestionWithoutChanges() {
        final SandboxConfig config = SandboxConfig.defaults().withProfile("research");
        assertEquals("Restart 'claude:research' in 'acme-cms'? The agent session ends and a new sandbox starts in this tab.",
            SessionPresentation.restartQuestion(config, "acme-cms", List.of(), 0));
    }

    @Test
    void restartQuestionNamesOneChange() {
        final SandboxConfig config = SandboxConfig.defaults().withProfile("research");
        assertEquals("Restart 'claude:research' in 'acme-cms' with Docker-in-Docker enabled? The agent session ends and a new "
            + "sandbox starts in this tab.", SessionPresentation.restartQuestion(config, "acme-cms", List.of(RestartChange.DOCKER_ON), 0));
        assertEquals("Restart 'claude' in 'acme-cms' with unrestricted network disabled? The agent session ends and a new "
            + "sandbox starts in this tab.",
            SessionPresentation.restartQuestion(SandboxConfig.defaults(), "acme-cms", List.of(RestartChange.UNRESTRICTED_OFF), 0));
    }

    @Test
    void restartQuestionNamesTwoChanges() {
        assertEquals("Restart 'claude' in 'acme-cms' with unrestricted network enabled and Docker-in-Docker disabled? The agent "
                + "session ends and a new sandbox starts in this tab.",
            SessionPresentation.restartQuestion(SandboxConfig.defaults(), "acme-cms",
                List.of(RestartChange.UNRESTRICTED_ON, RestartChange.DOCKER_OFF), 0));
    }

    @Test
    void restartQuestionWithSessionTrackingSaysTheAgentContinues() {
        assertEquals("Restart 'claude' in 'my-project'? The sandbox restarts and the agent continues its current session "
            + "when it can.", SessionPresentation.restartQuestion(SandboxConfig.defaults(), "my-project", List.of(), 0, true));
        assertTrue(SessionPresentation.restartQuestion(SandboxConfig.defaults(), "my-project", List.of(RestartChange.DOCKER_ON), 2, true)
            .equals("Restart 'claude' in 'my-project' with Docker-in-Docker enabled? The sandbox restarts and the agent continues "
                + "its current session when it can. 2 network entries added with 'hole modify' will be lost."));
    }

    @Test
    void restartQuestionWarnsAboutRuntimeNetworkEntries() {
        final SandboxConfig config = SandboxConfig.defaults();
        assertTrue(SessionPresentation.restartQuestion(config, "acme-cms", List.of(), 3)
            .endsWith("in this tab. 3 network entries added with 'hole modify' will be lost."));
        assertTrue(SessionPresentation.restartQuestion(config, "acme-cms", List.of(RestartChange.DOCKER_ON), 1)
            .endsWith(" 1 network entry added with 'hole modify' will be lost."), "also with a change");
        assertTrue(SessionPresentation.restartQuestion(config, "acme-cms", List.of(RestartChange.UNRESTRICTED_OFF, RestartChange.DOCKER_ON), 2)
            .endsWith(" 2 network entries added with 'hole modify' will be lost."), "also with two changes");
    }

    @Test
    void projectFolderIsTheLastPathElement() {
        assertEquals("acme-cms", SessionPresentation.projectFolder(java.nio.file.Path.of("/work/acme-cms")));
        assertEquals("/", SessionPresentation.projectFolder(java.nio.file.Path.of("/")));
    }
}
