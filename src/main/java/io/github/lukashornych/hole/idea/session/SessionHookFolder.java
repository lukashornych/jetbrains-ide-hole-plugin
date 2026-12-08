package io.github.lukashornych.hole.idea.session;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.intellij.openapi.diagnostic.Logger;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.hole.HoleListClient;
import io.github.lukashornych.hole.idea.hole.InstanceIdGenerator;
import io.github.lukashornych.hole.idea.model.InstanceInfo;
import io.github.lukashornych.hole.idea.process.CliException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The per-attempt folders of session tracking: `~/.hole/idea-session/<instance ID>/`, mounted read-write into the
 * sandbox at {@link io.github.lukashornych.hole.idea.hole.HoleCommandBuilder#SESSION_MOUNT}. The agent's `SessionStart`
 * hook appends one JSON line per session switch to `events.jsonl` there; for Claude the folder also holds the
 * settings layer that defines the hook. Every spawn (start, duplicate-ID retry, restart) gets a folder of its own
 * under its new instance ID, which the plugin deletes when the process has exited and after it read the current
 * session. Like the paste folders, it lives under `$HOME`, which every container VM shares, and stale folders are
 * swept.
 *
 * <p>Modes are set explicitly, because Hole bind-mounts `:rw` as it is and mirrors the UID only on Linux: the root is
 * 0700, an instance folder 0777 (the root protects it), the settings file 0644 and `events.jsonl` is created 0666,
 * so a container user with another UID or umask can append and the host can read.</p>
 *
 * <p>The folder is writable by the agent. It could rewrite the settings file, but the next attempt gets a new folder,
 * and a hook it adds runs only inside the sandbox it already controls. It could also write a fake event: only a
 * session ID of the agent's shape is accepted, and a restart resumes it only when its transcript is a conversation of
 * this project.</p>
 */
public final class SessionHookFolder {

    /** How old an unused folder must be before the sweep removes it; protects a start in progress. */
    static final Duration STALE_AFTER = Duration.ofMinutes(10);
    /** The part of `events.jsonl` read for the current session; the last event is at its end. */
    static final int EVENTS_TAIL = 64 * 1024;

    private static final Logger LOG = Logger.getInstance(SessionHookFolder.class);
    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    @Nullable
    private final Path root;
    @NotNull
    private final Clock clock;

    /**
     * @param root  folder that holds the instance folders
     * @param clock time source for the sweep
     */
    public SessionHookFolder(@NotNull Path root, @NotNull Clock clock) {
        this.root = root;
        this.clock = clock;
    }

    private SessionHookFolder() {
        this.root = null;
        this.clock = Clock.systemUTC();
    }

    /**
     * Returns the folders used in the IDE: `~/.hole/idea-session` of the JVM's home directory.
     */
    @NotNull
    public static SessionHookFolder platform() {
        return new SessionHookFolder(Path.of(System.getProperty("user.home"), ".hole", "idea-session"), Clock.systemUTC());
    }

    /**
     * Returns an instance that never creates a folder, so every sandbox starts without session tracking.
     */
    @NotNull
    public static SessionHookFolder disabled() {
        return new SessionHookFolder();
    }

    /**
     * Creates the folder of an attempt with an empty `events.jsonl` and, for Claude, the settings layer with the hook.
     * Never throws: a sandbox without the folder starts without session tracking.
     *
     * @return the folder, or {@code null} when disabled, unusable or not creatable (logged)
     */
    @Nullable
    public Path create(@NotNull String instanceId, @NotNull AgentKind kind) {
        if (this.root == null) {
            return null;
        }
        final Path folder = this.root.resolve(instanceId);
        if (!PasteDirectory.isUsable(folder)) {
            LOG.info("Session tracking is off for sandbox " + instanceId + ": the folder path contains ':' or '$'");
            return null;
        }
        try {
            Files.createDirectories(this.root.getParent());
            if (POSIX) {
                Files.createDirectories(this.root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
                Files.setPosixFilePermissions(this.root, PosixFilePermissions.fromString("rwx------"));
            } else {
                Files.createDirectories(this.root);
            }
            // a leftover of the same instance ID (a killed IDE) may hold links a sandbox planted: start empty
            deleteTree(folder);
            Files.createDirectory(folder);
            final Path events = folder.resolve(AgentKind.EVENTS_FILE);
            Files.writeString(events, "", StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            if (kind == AgentKind.CLAUDE) {
                final Path settings = folder.resolve(AgentKind.CLAUDE_SETTINGS_FILE);
                Files.writeString(settings, AgentKind.claudeSettings(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                setMode(settings, "rw-r--r--");
            }
            setMode(events, "rw-rw-rw-");
            setMode(folder, "rwxrwxrwx");
            return folder;
        } catch (IOException | RuntimeException e) {
            LOG.warn("Session tracking is off for sandbox " + instanceId + ": could not create " + folder + ": " + e.getMessage());
            delete(folder);
            return null;
        }
    }

    /**
     * Returns the session the agent reported last: the `session_id` of the last non-empty line of `events.jsonl`, when
     * it has the agent's ID shape.
     *
     * @param folder a folder returned by {@link #create}, or {@code null}
     * @return the session ID, {@code null} when there is none (no event yet, or the folder is gone)
     */
    @Nullable
    public static String currentSession(@Nullable Path folder, @NotNull AgentKind kind) {
        if (folder == null) {
            return null;
        }
        final Path events = folder.resolve(AgentKind.EVENTS_FILE);
        if (!Files.isRegularFile(events, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        final List<String> lines;
        // no link, and the type checked again once opened: the sandbox can replace the file meanwhile
        try (SeekableByteChannel in = Files.newByteChannel(events, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
            if (!Files.readAttributes(events, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
                return null;
            }
            final long length = in.size();
            final long start = Math.max(0, length - EVENTS_TAIL);
            final ByteBuffer buffer = ByteBuffer.allocate((int) (length - start));
            in.position(start);
            while (buffer.hasRemaining() && in.read(buffer) > 0) {
                // read the tail
            }
            lines = new String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException | RuntimeException e) {
            LOG.info("Could not read the session events in " + folder + ": " + e.getClass().getSimpleName());
            return null;
        }
        for (int i = lines.size() - 1; i >= 0; i--) {
            final String line = lines.get(i).trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                final JsonObject event = JsonParser.parseString(line).getAsJsonObject();
                final String id = event.get("session_id").getAsString();
                return kind.isSessionId(id) ? id : null;
            } catch (JsonParseException | IllegalStateException | NullPointerException | UnsupportedOperationException e) {
                // a line the hook did not write as a whole, or something else the sandbox wrote
                return null;
            }
        }
        return null;
    }

    /**
     * Deletes the folder of an attempt, best-effort (failures are logged; the sweep retries later).
     *
     * @param folder a folder returned by {@link #create}, or {@code null} (nothing happens)
     */
    public void delete(@Nullable Path folder) {
        if (folder == null || this.root == null || !folder.startsWith(this.root) || folder.equals(this.root)) {
            return;
        }
        try {
            try {
                deleteTree(folder);
            } catch (DirectoryNotEmptyException e) {
                deleteTree(folder);
            }
        } catch (IOException | RuntimeException e) {
            LOG.info("Could not delete session folder " + folder + ": " + e.getMessage());
        }
    }

    /**
     * Removes the folders that outlived their sandbox: those whose name is no running instance in `hole list` and that
     * are older than {@link #STALE_AFTER}. Nothing is removed (and Hole is not called) when there is no folder, and
     * nothing when `hole list` fails. Blocking.
     *
     * @return the number of folders removed
     */
    public int sweep(@NotNull HoleListClient hole) {
        if (candidates().isEmpty()) {
            return 0;
        }
        final List<InstanceInfo> live;
        try {
            live = hole.listAll();
        } catch (CliException e) {
            LOG.info("Session folders not swept, 'hole list' failed: " + e.getMessage());
            return 0;
        }
        return sweep(live.stream().map(InstanceInfo::instanceId).toList());
    }

    /**
     * Removes the folders whose name is not in {@code liveInstanceIds} and that are older than {@link #STALE_AFTER}.
     *
     * @return the number of folders removed
     */
    int sweep(@NotNull Collection<String> liveInstanceIds) {
        final Set<String> live = new HashSet<>(liveInstanceIds);
        final Instant limit = this.clock.instant().minus(STALE_AFTER);
        int removed = 0;
        for (Path folder : candidates()) {
            try {
                if (live.contains(folder.getFileName().toString())
                    || Files.getLastModifiedTime(folder).toInstant().isAfter(limit)) {
                    continue;
                }
                deleteTree(folder);
                removed++;
            } catch (IOException | RuntimeException e) {
                LOG.info("Could not delete stale session folder " + folder + ": " + e.getMessage());
            }
        }
        return removed;
    }

    @NotNull
    private List<Path> candidates() {
        if (this.root == null || !Files.isDirectory(this.root)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(this.root)) {
            return children
                .filter(child -> InstanceIdGenerator.isValid(child.getFileName().toString()))
                .filter(child -> Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS))
                .toList();
        } catch (IOException e) {
            LOG.info("Could not list session folders in " + this.root + ": " + e.getMessage());
            return List.of();
        }
    }

    private static void setMode(@NotNull Path path, @NotNull String mode) throws IOException {
        if (POSIX) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
        }
    }

    private static void deleteTree(@NotNull Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        final List<Path> paths;
        try (Stream<Path> walk = Files.walk(folder)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) {
            Files.deleteIfExists(path);
        }
    }
}
