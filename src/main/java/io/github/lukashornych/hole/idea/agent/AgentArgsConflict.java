package io.github.lukashornych.hole.idea.agent;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Detects agent arguments that collide with the ones session tracking adds, in the user's own *Agent arguments* or in
 * `agents.<agent>.args` of the settings (Hole passes those first). A collision turns tracking off for that start.
 *
 * <ul>
 *     <li><b>Claude</b>: `--settings` (two `--settings` do not combine; the last wins), and everything that picks a
 *     session itself: `--resume`, `-r`, `--continue`, `-c`, `--session-id`, `--fork-session`.</li>
 *     <li><b>Codex</b>: the subcommands `resume`, `fork`, `exec` and `review`; a `-c` / `--config` override of
 *     `hooks.…`, which can shift the position of the plugin's hook and with it Codex's trust key; and any other
 *     positional argument (a prompt), after which `resume <id>` would not parse. The last rule is a heuristic: a token
 *     that directly follows an option written without `=` counts as that option's value, so a prompt after a
 *     value-less flag is not caught. Codex then rejects the arguments, the tab exits, and the next Restart starts a
 *     new session.</li>
 * </ul>
 * Both `--flag value` and `--flag=value` are matched, and a `--` in the arguments is a conflict for both agents
 * (what follows it is positional, so the plugin's options would be too). The two lists are checked as one, settings
 * arguments first, as the agent receives them. The result names only the flag, never a value, so it can be logged.
 */
public final class AgentArgsConflict {

    private static final Set<String> CLAUDE_FLAGS = Set.of(
        "--settings", "--resume", "-r", "--continue", "-c", "--session-id", "--fork-session"
    );
    private static final Set<String> CODEX_SUBCOMMANDS = Set.of("resume", "fork", "exec", "review");
    private static final Set<String> CODEX_CONFIG_FLAGS = Set.of("-c", "--config");

    private AgentArgsConflict() {
    }

    /**
     * Returns the first conflicting argument, described without its value.
     *
     * @param kind         the agent
     * @param userArgs     the user's agent arguments, split
     * @param settingsArgs `agents.<agent>.args` of the resolved settings
     */
    @NotNull
    public static Optional<String> check(@NotNull AgentKind kind, @NotNull List<String> userArgs, @NotNull List<String> settingsArgs) {
        // one list, as the agent sees it: settings arguments first
        final List<String> args = new java.util.ArrayList<>(settingsArgs);
        args.addAll(userArgs);
        if (args.contains("--")) {
            // everything after it is positional: the plugin's arguments would not be read as options
            return Optional.of("--");
        }
        return kind == AgentKind.CLAUDE ? claude(args) : codex(args);
    }

    @NotNull
    private static Optional<String> claude(@NotNull List<String> args) {
        for (String arg : args) {
            final String flag = flagName(arg);
            if (CLAUDE_FLAGS.contains(flag)) {
                return Optional.of(flag);
            }
        }
        return Optional.empty();
    }

    @NotNull
    private static Optional<String> codex(@NotNull List<String> args) {
        boolean optionValueNext = false;
        boolean configValueNext = false;
        for (String arg : args) {
            if (configValueNext) {
                configValueNext = false;
                optionValueNext = false;
                if (isHooksOverride(arg)) {
                    return Optional.of("-c hooks.…");
                }
                continue;
            }
            if (CODEX_SUBCOMMANDS.contains(arg)) {
                return Optional.of(arg);
            }
            if (arg.startsWith("-")) {
                final String flag = flagName(arg);
                if (CODEX_CONFIG_FLAGS.contains(flag)) {
                    if (arg.contains("=")) {
                        if (isHooksOverride(arg.substring(arg.indexOf('=') + 1))) {
                            return Optional.of(flag + " hooks.…");
                        }
                        optionValueNext = false;
                    } else {
                        configValueNext = true;
                    }
                    continue;
                }
                optionValueNext = !arg.contains("=") && !arg.equals("--");
                continue;
            }
            if (!optionValueNext) {
                return Optional.of("a positional argument");
            }
            optionValueNext = false;
        }
        return Optional.empty();
    }

    /**
     * Returns {@code true} for a config override of the `hooks` table: `hooks.…`, `hooks=…` or `hooks …`.
     */
    private static boolean isHooksOverride(@NotNull String value) {
        final String trimmed = value.strip();
        return trimmed.startsWith("hooks")
            && (trimmed.length() == 5 || trimmed.charAt(5) == '.' || trimmed.charAt(5) == '=' || Character.isWhitespace(trimmed.charAt(5)));
    }

    @NotNull
    private static String flagName(@NotNull String arg) {
        final int equals = arg.indexOf('=');
        return equals > 0 && arg.startsWith("-") ? arg.substring(0, equals) : arg;
    }
}
