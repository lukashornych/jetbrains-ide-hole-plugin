package io.github.lukashornych.hole.idea.agent;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Codex's sessions of a project, read from its rollout files (`<sessions>/YYYY/MM/DD/rollout-<time>-<id>.jsonl`), not
 * from its SQLite index, which needs an internal or a new library and cannot be read safely across the VM of Docker
 * Desktop. One tree holds every project, so the scan reads only line 1 (`session_meta` with `id`, `cwd` and `git`) of
 * each file, newest day first, and stops at the first of {@link #MAX_SESSIONS} matching sessions, {@link #MAX_DAYS}
 * days back or {@link #MAX_FILES} files read (the plugin's own limits; Codex's fallback scan reads up to 10 000). Only a
 * matching file is read further, up to {@link #MAX_PROMPT_LINES} lines, for the first prompt: a `user_message` event,
 * or a user `message` that is not context Codex injected. The title is the newest `thread_name` of
 * `session_index.jsonl`, the names the user gave. Compressed rollouts (`.jsonl.zst`) are skipped. Blocking; call off
 * the EDT.
 */
public final class CodexSessions {

    static final int MAX_SESSIONS = 50;
    static final int MAX_DAYS = 30;
    static final int MAX_FILES = 2_000;
    static final int MAX_PROMPT_LINES = 200;
    /** Bytes in which the lines read for the first prompt must start. */
    static final int PROMPT_BUDGET = 2 * 1024 * 1024;

    private static final Logger LOG = Logger.getInstance(CodexSessions.class);
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** Context Codex adds as user messages before the first prompt. */
    private static final List<String> INJECTED_PREFIXES = List.of(
        "<environment_context>", "<user_instructions>", "<user_shell_command>", "<permissions instructions>",
        "<developer_instructions>", "<INSTRUCTIONS>", "<turn_aborted>", "# AGENTS.md instructions"
    );

    private CodexSessions() {
    }

    /**
     * Lists the sessions of a project, newest first.
     *
     * @param home             where the sandbox's Codex keeps its sessions
     * @param projectDirectory the project directory (its real path is matched)
     */
    @NotNull
    public static List<AgentSessionSummary> list(@NotNull AgentHome home, @NotNull Path projectDirectory) {
        return list(home, projectDirectory, Clock.systemDefaultZone());
    }

    @NotNull
    static List<AgentSessionSummary> list(@NotNull AgentHome home, @NotNull Path projectDirectory, @NotNull Clock clock) {
        final Optional<String> cwd = ClaudeSessions.realPath(projectDirectory);
        if (cwd.isEmpty() || !Files.isDirectory(home.sessions())) {
            return List.of();
        }
        final LocalDate oldest = LocalDate.now(clock.withZone(ZoneId.systemDefault())).minusDays(MAX_DAYS);
        final Map<String, String> names = names(home);
        final List<AgentSessionSummary> sessions = new ArrayList<>();
        int filesRead = 0;
        int compressed = 0;
        scan:
        for (Path day : days(home.sessions(), oldest)) {
            for (Path file : children(day, false)) {
                final String name = file.getFileName().toString();
                if (name.endsWith(".jsonl.zst")) {
                    compressed++;
                    continue;
                }
                if (!name.startsWith("rollout-") || !name.endsWith(".jsonl") || !Files.isRegularFile(file)) {
                    continue;
                }
                if (filesRead++ >= MAX_FILES) {
                    break scan;
                }
                read(file, cwd.get(), names).ifPresent(sessions::add);
                if (sessions.size() >= MAX_SESSIONS) {
                    break scan;
                }
            }
        }
        if (compressed > 0) {
            LOG.info("Skipped " + compressed + " compressed Codex rollouts");
        }
        return List.copyOf(sessions);
    }

    /**
     * Returns {@code true} when a rollout of the session exists for this project and holds a prompt, i.e.
     * `codex resume <id>` would find a conversation.
     */
    public static boolean hasConversation(@NotNull AgentHome home, @NotNull Path projectDirectory, @NotNull String sessionId) {
        if (!AgentKind.CODEX.isSessionId(sessionId)) {
            return false;
        }
        final Optional<String> cwd = ClaudeSessions.realPath(projectDirectory);
        if (cwd.isEmpty() || !Files.isDirectory(home.sessions())) {
            return false;
        }
        final String suffix = "-" + sessionId + ".jsonl";
        try (Stream<Path> files = Files.find(home.sessions(), 4,
            (path, attributes) -> attributes.isRegularFile() && path.getFileName().toString().endsWith(suffix))) {
            return files.anyMatch(file -> read(file, cwd.get(), Map.of())
                .filter(session -> session.id().equalsIgnoreCase(sessionId))
                .isPresent());
        } catch (IOException | RuntimeException e) {
            LOG.info("Could not look for a Codex rollout: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Returns the day folders from the newest down to {@code oldest}.
     */
    @NotNull
    private static List<Path> days(@NotNull Path sessions, @NotNull LocalDate oldest) {
        final List<Path> days = new ArrayList<>();
        for (Path year : children(sessions, true)) {
            for (Path month : children(year, true)) {
                for (Path day : children(month, true)) {
                    final Optional<LocalDate> date = date(year, month, day);
                    if (date.isPresent() && !date.get().isBefore(oldest)) {
                        days.add(day);
                    }
                }
            }
        }
        return days;
    }

    @NotNull
    private static Optional<LocalDate> date(@NotNull Path year, @NotNull Path month, @NotNull Path day) {
        try {
            return Optional.of(LocalDate.of(
                Integer.parseInt(year.getFileName().toString()),
                Integer.parseInt(month.getFileName().toString()),
                Integer.parseInt(day.getFileName().toString())
            ));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * Returns the children of a folder, sorted by name descending (newest first for dates and rollout names).
     *
     * @param numberedFolders only folders named by a number (year, month, day)
     */
    @NotNull
    private static List<Path> children(@NotNull Path folder, boolean numberedFolders) {
        try (Stream<Path> children = Files.list(folder)) {
            return children
                .filter(child -> !numberedFolders
                    || NUMBER.matcher(child.getFileName().toString()).matches() && Files.isDirectory(child))
                .sorted(Comparator.comparing((Path child) -> child.getFileName().toString()).reversed())
                .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * Reads one rollout: line 1 decides, the rest is read only for a matching project.
     */
    @NotNull
    private static Optional<AgentSessionSummary> read(@NotNull Path rollout, @NotNull String cwd, @NotNull Map<String, String> names) {
        try {
            final List<String> first = JsonLines.head(rollout, 1, 1);
            final JsonObject meta = first.isEmpty() ? null : JsonLines.object(first.get(0));
            if (meta == null || !"session_meta".equals(JsonLines.string(meta, "type"))) {
                return Optional.empty();
            }
            final JsonObject payload = JsonLines.child(meta, "payload");
            final String id = JsonLines.string(payload, "id");
            if (id == null || !AgentKind.CODEX.isSessionId(id) || !cwd.equals(JsonLines.string(payload, "cwd"))) {
                return Optional.empty();
            }
            final String prompt = firstPrompt(rollout);
            if (prompt == null) {
                return Optional.empty();
            }
            final String branch = JsonLines.string(JsonLines.child(payload, "git"), "branch");
            return Optional.of(new AgentSessionSummary(id, names.get(id), prompt.strip(),
                branch == null || branch.isBlank() ? null : branch, ClaudeSessions.modified(rollout).toInstant()));
        } catch (IOException | RuntimeException e) {
            LOG.debug("Could not read a Codex rollout in " + rollout.getParent() + ": " + e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @Nullable
    private static String firstPrompt(@NotNull Path rollout) throws IOException {
        final List<String> lines = JsonLines.head(rollout, PROMPT_BUDGET, MAX_PROMPT_LINES + 1);
        for (String line : lines.subList(Math.min(1, lines.size()), lines.size())) {
            final JsonObject record = JsonLines.object(line);
            final JsonObject payload = JsonLines.child(record, "payload");
            if (payload == null) {
                continue;
            }
            final String type = JsonLines.string(record, "type");
            final String payloadType = JsonLines.string(payload, "type");
            if ("event_msg".equals(type) && "user_message".equals(payloadType)) {
                final String message = JsonLines.string(payload, "message");
                if (message != null && !message.isBlank()) {
                    return message;
                }
            }
            if ("response_item".equals(type) && "message".equals(payloadType) && "user".equals(JsonLines.string(payload, "role"))) {
                final String text = messageText(payload);
                if (text != null && !text.isBlank() && INJECTED_PREFIXES.stream().noneMatch(text.stripLeading()::startsWith)) {
                    return text;
                }
            }
        }
        return null;
    }

    @Nullable
    private static String messageText(@NotNull JsonObject payload) {
        final JsonElement content = payload.get("content");
        if (!(content instanceof JsonArray parts)) {
            return null;
        }
        for (JsonElement part : parts) {
            if (part.isJsonObject()) {
                final String text = JsonLines.string(part.getAsJsonObject(), "text");
                if (text != null) {
                    return text;
                }
            }
        }
        return null;
    }

    /**
     * Reads the names the user gave threads; the newest line of an ID wins.
     */
    @NotNull
    private static Map<String, String> names(@NotNull AgentHome home) {
        final Path index = home.sessionIndex();
        final Map<String, String> names = new HashMap<>();
        if (index == null || !Files.isRegularFile(index)) {
            return names;
        }
        try {
            for (String line : JsonLines.tail(index, 1024 * 1024)) {
                final JsonObject entry = JsonLines.object(line);
                final String id = JsonLines.string(entry, "id");
                final String name = JsonLines.string(entry, "thread_name");
                if (id != null && name != null && !name.isBlank()) {
                    names.put(id, name.strip());
                }
            }
        } catch (IOException | RuntimeException e) {
            LOG.info("Could not read Codex's session index: " + e.getClass().getSimpleName());
        }
        return names;
    }
}
