package io.github.lukashornych.hole.idea.agent;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Claude Code's sessions of a project, read from its transcripts the way Claude's own picker reads them. Claude keeps
 * no index: every session is `<sessions>/<encoded cwd>/<session id>.jsonl`, where the encoding turns every character
 * outside `[a-zA-Z0-9]` into `-` and cuts a name over 200 characters (appending a hash the plugin does not
 * replicate; such folders are matched by their first 200 characters and the `cwd` inside). The format is
 * undocumented, so every read is bounded and lenient:
 * <ul>
 *     <li>the head (64 KiB) gives the first `user` record that is not meta, with its `cwd`, `gitBranch` and the prompt;
 *     `/clear` and other local commands are stored as meta `user` records,</li>
 *     <li>the tail (64 KiB) gives the title: the last `ai-title` (`aiTitle`) or `agent-name` (`agentName`), which Claude
 *     rewrites at the end of each turn.</li>
 * </ul>
 * Only sessions whose `cwd` is the project directory and that have a prompt are kept: a session without a prompt may
 * have no transcript inside the sandbox and cannot be resumed. Blocking; call off the EDT.
 */
public final class ClaudeSessions {

    /** Bytes read from each end of a transcript, as Claude's picker does. */
    static final int CHUNK = 64 * 1024;
    /** The most transcripts read for one list, newest first. */
    static final int MAX_SESSIONS = 50;
    /** Folder names are cut at this length by Claude. */
    static final int MAX_FOLDER_NAME = 200;

    private static final Logger LOG = Logger.getInstance(ClaudeSessions.class);
    private static final List<String> META_PREFIXES = List.of("<command-name>", "<local-command-", "<command-message>");

    private ClaudeSessions() {
    }

    /**
     * Lists the sessions of a project, newest first.
     *
     * @param home             where the sandbox's Claude keeps its sessions
     * @param projectDirectory the project directory (its real path is matched)
     */
    @NotNull
    public static List<AgentSessionSummary> list(@NotNull AgentHome home, @NotNull Path projectDirectory) {
        final Optional<String> cwd = realPath(projectDirectory);
        if (cwd.isEmpty()) {
            return List.of();
        }
        final List<Path> transcripts = new ArrayList<>();
        for (Path folder : projectFolders(home.sessions(), cwd.get())) {
            try (Stream<Path> files = Files.list(folder)) {
                files.filter(file -> file.getFileName().toString().endsWith(".jsonl") && Files.isRegularFile(file))
                    .forEach(transcripts::add);
            } catch (IOException e) {
                LOG.info("Could not list Claude transcripts in " + folder + ": " + e.getMessage());
            }
        }
        final List<AgentSessionSummary> sessions = new ArrayList<>();
        transcripts.stream()
            .sorted(Comparator.comparing(ClaudeSessions::modified).reversed())
            .limit(MAX_SESSIONS)
            .forEach(file -> read(file, cwd.get(), true).ifPresent(sessions::add));
        return List.copyOf(sessions);
    }

    /**
     * Returns {@code true} when the session's transcript is in this project's folder and holds a prompt that is not
     * meta, i.e. `--resume <id>` would find a conversation.
     */
    public static boolean hasConversation(@NotNull AgentHome home, @NotNull Path projectDirectory, @NotNull String sessionId) {
        if (!AgentKind.CLAUDE.isSessionId(sessionId)) {
            return false;
        }
        final Optional<String> cwd = realPath(projectDirectory);
        if (cwd.isEmpty()) {
            return false;
        }
        for (Path folder : projectFolders(home.sessions(), cwd.get())) {
            final Path transcript = folder.resolve(sessionId + ".jsonl");
            if (Files.isRegularFile(transcript) && read(transcript, cwd.get(), false).isPresent()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns Claude's folder name of a working directory.
     */
    @NotNull
    static String encode(@NotNull String cwd) {
        return cwd.replaceAll("[^a-zA-Z0-9]", "-");
    }

    @NotNull
    private static List<Path> projectFolders(@NotNull Path sessions, @NotNull String cwd) {
        final String name = encode(cwd);
        if (name.length() <= MAX_FOLDER_NAME) {
            final Path folder = sessions.resolve(name);
            return Files.isDirectory(folder) ? List.of(folder) : List.of();
        }
        final String prefix = name.substring(0, MAX_FOLDER_NAME);
        try (Stream<Path> folders = Files.list(sessions)) {
            return folders.filter(folder -> folder.getFileName().toString().startsWith(prefix) && Files.isDirectory(folder)).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * Reads one transcript.
     *
     * @param withTitle also read the tail for the title
     * @return the session, empty when its `cwd` is another directory, it has no prompt or it cannot be read
     */
    @NotNull
    private static Optional<AgentSessionSummary> read(@NotNull Path transcript, @NotNull String cwd, boolean withTitle) {
        try {
            String prompt = null;
            String recordCwd = null;
            String branch = null;
            for (String line : JsonLines.head(transcript, CHUNK, Integer.MAX_VALUE)) {
                final JsonObject record = JsonLines.object(line);
                if (record == null || !"user".equals(JsonLines.string(record, "type")) || isMeta(record)) {
                    continue;
                }
                final String text = promptText(record);
                if (text == null || isMetaText(text)) {
                    continue;
                }
                prompt = text;
                recordCwd = JsonLines.string(record, "cwd");
                branch = JsonLines.string(record, "gitBranch");
                break;
            }
            if (prompt == null || !cwd.equals(recordCwd)) {
                return Optional.empty();
            }
            final String name = transcript.getFileName().toString();
            final String id = name.substring(0, name.length() - ".jsonl".length());
            if (!AgentKind.CLAUDE.isSessionId(id)) {
                return Optional.empty();
            }
            final String title = withTitle ? title(transcript) : null;
            return Optional.of(new AgentSessionSummary(id, title, prompt.strip(), blankToNull(branch), modified(transcript).toInstant()));
        } catch (IOException | RuntimeException e) {
            LOG.debug("Could not read a Claude transcript in " + transcript.getParent() + ": " + e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @Nullable
    private static String title(@NotNull Path transcript) throws IOException {
        String title = null;
        for (String line : JsonLines.tail(transcript, CHUNK)) {
            final JsonObject record = JsonLines.object(line);
            if (record == null) {
                continue;
            }
            final String type = JsonLines.string(record, "type");
            final String value = "ai-title".equals(type) ? JsonLines.string(record, "aiTitle")
                : "agent-name".equals(type) ? JsonLines.string(record, "agentName")
                : null;
            if (value != null && !value.isBlank()) {
                title = value.strip();
            }
        }
        return title;
    }

    private static boolean isMeta(@NotNull JsonObject record) {
        final JsonElement meta = record.get("isMeta");
        return meta instanceof JsonPrimitive primitive && primitive.isBoolean() && primitive.getAsBoolean();
    }

    private static boolean isMetaText(@NotNull String text) {
        final String trimmed = text.stripLeading();
        return trimmed.isEmpty() || META_PREFIXES.stream().anyMatch(trimmed::startsWith);
    }

    /**
     * Returns the text of a user record: its `message.content` string, or the first `text` part of the content array.
     * Tool results are parts of another type and give no prompt.
     */
    @Nullable
    private static String promptText(@NotNull JsonObject record) {
        final JsonObject message = JsonLines.child(record, "message");
        final JsonElement content = message == null ? null : message.get("content");
        if (content instanceof JsonPrimitive primitive && primitive.isString()) {
            return primitive.getAsString();
        }
        if (content instanceof JsonArray parts) {
            for (JsonElement part : parts) {
                if (part.isJsonObject() && "text".equals(JsonLines.string(part.getAsJsonObject(), "type"))) {
                    return JsonLines.string(part.getAsJsonObject(), "text");
                }
            }
        }
        return null;
    }

    @NotNull
    static Optional<String> realPath(@NotNull Path directory) {
        try {
            return Optional.of(directory.toRealPath().toString());
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    @NotNull
    static FileTime modified(@NotNull Path file) {
        try {
            return Files.getLastModifiedTime(file);
        } catch (IOException e) {
            return FileTime.fromMillis(0);
        }
    }

    @Nullable
    private static String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
