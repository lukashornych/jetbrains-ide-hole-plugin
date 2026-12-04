package io.github.lukashornych.hole.idea.session;

import com.intellij.openapi.util.text.StringUtil;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.List;

/**
 * Texts of a sandbox tab, kept free of Swing so they can be tested.
 */
public final class SessionPresentation {

    /** Separator between the agent and the title. */
    public static final String SEPARATOR = " · ";
    /** Longest agent title shown in a tab; longer ones are shortened with an ellipsis. */
    static final int MAX_TITLE_LENGTH = 60;

    private SessionPresentation() {
    }

    /**
     * Returns the tab title {@code agent[:profile] · title}: the title the agent set through OSC 0/2, or the project
     * folder name until it sets one (plain text).
     *
     * @param config        the started configuration
     * @param agentTitle    terminal title set by the agent, blank when none
     * @param projectFolder name of the project folder
     */
    @NotNull
    public static String tabTitle(@NotNull SandboxConfig config, @NotNull String agentTitle, @NotNull String projectFolder) {
        final String title = cleanTitle(agentTitle);
        return config.agentSpec() + SEPARATOR + (title.isEmpty() ? projectFolder : title);
    }

    /**
     * Returns the name of the project folder shown in titles: the last path element, or the whole path for a root.
     */
    @NotNull
    public static String projectFolder(@NotNull Path directory) {
        return directory.getFileName() == null ? directory.toString() : directory.getFileName().toString();
    }

    /**
     * Returns the tooltip of a tab: instance ID and absolute project path, as HTML.
     */
    @NotNull
    public static String tooltip(@NotNull String instanceId, @NotNull String projectPath) {
        return "<html>Instance: " + StringUtil.escapeXmlEntities(instanceId)
            + "<br>Project: " + StringUtil.escapeXmlEntities(projectPath) + "</html>";
    }

    /**
     * Returns the question of the restart confirmation, e.g. {@code Restart 'claude' in 'my-project' with unrestricted
     * network disabled and Docker-in-Docker enabled? The agent session ends and a new sandbox starts in this tab.}
     *
     * @param config         the running configuration
     * @param projectFolder  name of the project folder
     * @param changes        the options the restart changes, in the order of the header pills; empty for a restart
     *                       with the same configuration
     * @param runtimeEntries network entries added with 'hole modify' (`runtimeEntryCount` of `hole list`); a restart
     *                       loses them, so the question says so when there are any
     */
    @NotNull
    public static String restartQuestion(
        @NotNull SandboxConfig config, @NotNull String projectFolder, @NotNull List<RestartChange> changes, long runtimeEntries
    ) {
        return restartQuestion(config, projectFolder, changes, runtimeEntries, false);
    }

    /**
     * Returns the question of the restart confirmation; with session tracking it says that the agent continues its
     * current session when it can, e.g. {@code Restart 'claude' in 'my-project'? The sandbox restarts and the agent
     * continues its current session when it can.}
     *
     * @param continuesSession the tab tracks the agent's session (see {@link SandboxSession.Launch#tracksSession()})
     */
    @NotNull
    public static String restartQuestion(
        @NotNull SandboxConfig config, @NotNull String projectFolder, @NotNull List<RestartChange> changes, long runtimeEntries,
        boolean continuesSession
    ) {
        final String changed = changes.isEmpty() ? "" : " with " + join(changes.stream().map(change -> change.text).toList());
        final String lost = runtimeEntries <= 0 ? ""
            : " " + runtimeEntries + (runtimeEntries == 1 ? " network entry" : " network entries")
                + " added with 'hole modify' will be lost.";
        return "Restart '" + config.agentSpec() + "' in '" + projectFolder + "'" + changed + "? "
            + (continuesSession
                ? "The sandbox restarts and the agent continues its current session when it can."
                : "The agent session ends and a new sandbox starts in this tab.")
            + lost;
    }

    /**
     * Joins {@code a}, {@code a and b}, {@code a, b and c}.
     */
    @NotNull
    private static String join(@NotNull List<String> items) {
        if (items.size() == 1) {
            return items.get(0);
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.get(items.size() - 1);
    }

    /**
     * An option a restart changes, staged through a header pill.
     */
    public enum RestartChange {
        DOCKER_ON("Docker-in-Docker enabled"),
        DOCKER_OFF("Docker-in-Docker disabled"),
        UNRESTRICTED_ON("unrestricted network enabled"),
        UNRESTRICTED_OFF("unrestricted network disabled");

        private final String text;

        RestartChange(@NotNull String text) {
            this.text = text;
        }
    }

    /**
     * Removes control characters, collapses whitespace and shortens a terminal title.
     */
    @NotNull
    static String cleanTitle(@NotNull String title) {
        final String clean = title.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
        return clean.length() > MAX_TITLE_LENGTH ? clean.substring(0, MAX_TITLE_LENGTH - 1) + "…" : clean;
    }
}
