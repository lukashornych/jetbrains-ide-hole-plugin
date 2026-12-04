package io.github.lukashornych.hole.idea.hole;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * The session hook of one `hole start`: the host folder mounted read-write at {@link HoleCommandBuilder#SESSION_MOUNT}
 * and the agent arguments that install the hook (and resume a session), appended after the user's agent arguments.
 *
 * @param hostFolder     host path of the attempt's hook folder, {@code null} when it could not be created (then the
 *                       arguments only resume a session)
 * @param agentArguments the arguments for the agent, e.g. `--settings …` and `--resume <id>`
 */
public record SessionHook(@Nullable String hostFolder, @NotNull List<String> agentArguments) {

    public SessionHook {
        agentArguments = List.copyOf(agentArguments);
    }
}
