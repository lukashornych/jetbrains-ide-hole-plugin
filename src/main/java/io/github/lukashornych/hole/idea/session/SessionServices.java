package io.github.lukashornych.hole.idea.session;

import com.intellij.openapi.project.Project;
import com.intellij.util.concurrency.AppExecutorUtil;
import io.github.lukashornych.hole.idea.hole.InstanceIdGenerator;
import io.github.lukashornych.hole.idea.hole.MetadataPoller;
import org.jetbrains.annotations.NotNull;

import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * What a {@link SandboxSession} needs from the outside. Tests pass the real runner and signaller with a poller that
 * runs against the fake `hole` script.
 *
 * @param runner       spawns `hole start` in a pty
 * @param signaller    signals the `hole` process
 * @param metadata     metadata of running instances
 * @param instanceIds  generates instance IDs (for the retry after a duplicate ID)
 * @param clock        time source for the stopping timer
 * @param background   runs blocking work such as waiting for the end of the output
 * @param pastes       creates and deletes the paste directories of the image paste
 * @param clipboard    receives the clipboard writes (OSC 52) of the sandboxes
 * @param sessionHooks creates and deletes the session hook folders of session tracking
 */
public record SessionServices(
    @NotNull HoleTerminalRunner runner,
    @NotNull ProcessSignaller signaller,
    @NotNull MetadataSource metadata,
    @NotNull Supplier<String> instanceIds,
    @NotNull Clock clock,
    @NotNull Executor background,
    @NotNull PasteDirectory pastes,
    @NotNull ClipboardSink clipboard,
    @NotNull SessionHookFolder sessionHooks
) {

    public SessionServices {
        Objects.requireNonNull(runner, "runner");
        Objects.requireNonNull(signaller, "signaller");
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(instanceIds, "instanceIds");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(background, "background");
        Objects.requireNonNull(pastes, "pastes");
        Objects.requireNonNull(clipboard, "clipboard");
        Objects.requireNonNull(sessionHooks, "sessionHooks");
    }

    /**
     * Services without session hook folders: every sandbox starts without session tracking.
     */
    public SessionServices(
        @NotNull HoleTerminalRunner runner,
        @NotNull ProcessSignaller signaller,
        @NotNull MetadataSource metadata,
        @NotNull Supplier<String> instanceIds,
        @NotNull Clock clock,
        @NotNull Executor background,
        @NotNull PasteDirectory pastes,
        @NotNull ClipboardSink clipboard
    ) {
        this(runner, signaller, metadata, instanceIds, clock, background, pastes, clipboard, SessionHookFolder.disabled());
    }

    /**
     * Returns the services used in the IDE for the sessions of {@code project}.
     */
    @NotNull
    public static SessionServices platform(@NotNull Project project) {
        final InstanceIdGenerator generator = new InstanceIdGenerator();
        return new SessionServices(
            new HoleTerminalRunner(),
            ProcessSignaller.PROCESS_GROUP,
            MetadataSource.of(MetadataPoller.getInstance()),
            generator::generate,
            Clock.systemUTC(),
            AppExecutorUtil.getAppExecutorService(),
            PasteDirectory.platform(),
            ClipboardSink.platform(project),
            SessionHookFolder.platform()
        );
    }
}
