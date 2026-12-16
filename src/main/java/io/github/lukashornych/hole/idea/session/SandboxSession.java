package io.github.lukashornych.hole.idea.session;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.diagnostic.Logger;
import com.pty4j.PtyProcess;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.agent.AgentSessions;
import io.github.lukashornych.hole.idea.hole.HoleCommandBuilder;
import io.github.lukashornych.hole.idea.hole.SessionHook;
import io.github.lukashornych.hole.idea.hole.MetadataPoller;
import io.github.lukashornych.hole.idea.model.InstanceInfo;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One sandbox: the `hole start` process in its pty, its lifecycle state, the metadata Hole reports for it and the
 * title the agent sets. Free of Swing, so the state machine is tested against the fake `hole` script; the tab
 * ({@code SandboxTabPanel}) connects a terminal widget through {@link #createConnector()}.
 *
 * <p>State machine (see {@link SessionState}): Hole's metadata moves the session from STARTING to RUNNING and to
 * STOPPING; {@link #requestClose()} sends SIGINT to the process group of `hole start` (see {@link ProcessSignaller}) and
 * moves it to STOPPING. Whether the tab closes when the process
 * exits depends only on {@link Snapshot#closeRequested()} and the exit code, never on Hole's `stopping` status, which
 * can be missed between two polls:</p>
 * <ul>
 *     <li>stop requested by the plugin (tab close, Force Stop, IDE exit) → {@link SessionState#CLOSED}, whatever the
 *     exit code (130 after SIGINT, 137 after SIGKILL),</li>
 *     <li>exit code 0 (the sandbox ended from within, e.g. `/exit`) → {@link SessionState#CLOSED},</li>
 *     <li>otherwise → {@link SessionState#EXITED}: the tab stays with "Exited with code N".</li>
 * </ul>
 *
 * <p>When Hole rejects the chosen instance ID (in use, or leftovers of an abandoned sandbox), the session starts once
 * more with a new ID in the same tab.</p>
 *
 * <p>{@link #restart(Launch)} replaces a RUNNING sandbox in the same tab: SIGINT like a close, but when the process has
 * exited a new `hole start` (with a new instance ID and the given launch) is spawned instead of closing the tab. A
 * close request while the restart is pending wins; Force Stop during a restart only kills the old process.
 * {@link #relaunch(Launch)} does the same for an EXITED sandbox, without a process to stop.</p>
 *
 * <p>With session tracking ({@link Launch#tracking()}) every attempt gets its own session hook folder
 * ({@link SessionHookFolder}). When the attempt has exited, the session it was running is read from that folder (the
 * last hook event, otherwise the session it was started to resume) before the folder is deleted; a restart
 * ({@link ResumePolicy.Mode#CONTINUE}) resumes that session when its transcript holds a conversation of the project.
 * An attempt that resumed a session and then exited non-zero by itself (EXITED, not stopped by the plugin, not
 * replaced by the duplicate-ID retry) before its hook reported anything makes the next restart start a new session,
 * so a resume that fails cannot loop; once the hook reported, the session ran, and a later crash keeps it.</p>
 *
 * <p>Thread-safe. Listeners are called on the thread that caused the change (process reaper, poller, terminal
 * emulator or caller thread) and must switch to the EDT themselves.</p>
 */
public final class SandboxSession {

    /** How long Stopping lasts before Force Stop is offered. */
    public static final Duration FORCE_STOP_AFTER = Duration.ofSeconds(30);
    /** How long to wait for the rest of the output of a failed process before looking for the instance ID errors. */
    static final Duration OUTPUT_DRAIN_TIMEOUT = Duration.ofSeconds(3);

    private static final Logger LOG = Logger.getInstance(SandboxSession.class);
    private static final int EARLY_OUTPUT_LIMIT = 16 * 1024;

    private final SessionServices services;
    private final Listener listener;

    /** What the current process runs; replaced by a restart. Guarded by {@code this}. */
    private Launch launch;
    /** Current process; {@code null} before {@link #start()}. Guarded by {@code this}. */
    private Attempt attempt;
    /** Guarded by {@code this}. */
    private String instanceId;
    /** Guarded by {@code this}. */
    private SessionState state = SessionState.STARTING;
    /** Latest metadata of the current instance. Guarded by {@code this}. */
    private InstanceInfo info;
    /** Guarded by {@code this}. */
    private Integer exitCode;
    /** Guarded by {@code this}. */
    private Instant stoppingSince;
    /** Guarded by {@code this}. */
    private String agentTitle = "";
    /** The plugin stopped the sandbox; the tab closes whatever the exit code. Guarded by {@code this}. */
    private boolean closeRequested;
    /** The duplicate-ID retry was used. Guarded by {@code this}. */
    private boolean retried;
    /** {@link #restart(Launch)} stopped the process; start {@link #pendingLaunch} when it exits. Guarded by {@code this}. */
    private boolean restartPending;
    /** What to start after a pending restart, {@code null} when none. Guarded by {@code this}. */
    private Launch pendingLaunch;
    /** No listener calls any more. Guarded by {@code this}. */
    private boolean disposed;

    /**
     * @param launch     what to start
     * @param instanceId the instance ID for the first attempt
     * @param services   process, signal and metadata services
     * @param listener   notified about every change
     */
    public SandboxSession(
        @NotNull Launch launch,
        @NotNull String instanceId,
        @NotNull SessionServices services,
        @NotNull Listener listener
    ) {
        this.launch = Objects.requireNonNull(launch, "launch");
        this.instanceId = Objects.requireNonNull(instanceId, "instanceId");
        this.services = Objects.requireNonNull(services, "services");
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Returns what the current process of this session runs (the launch of the last restart, if any).
     */
    @NotNull
    public synchronized Launch launch() {
        return this.launch;
    }

    /**
     * Spawns the `hole start` process and subscribes to its metadata. Blocking; call off the EDT.
     *
     * @throws IOException when the process cannot be spawned; the session is unusable then
     */
    public void start() throws IOException {
        final String id;
        final Launch first;
        synchronized (this) {
            if (this.attempt != null) {
                throw new IllegalStateException("Session " + this.instanceId + " is already started.");
            }
            id = this.instanceId;
            first = this.launch;
        }
        final SessionTracking tracking = first.tracking();
        final Attempt firstAttempt = spawn(first, id,
            tracking != null && tracking.policy().mode() == ResumePolicy.Mode.RESUME ? tracking.policy().sessionId() : null);
        synchronized (this) {
            this.attempt = firstAttempt;
        }
        watch(firstAttempt);
    }

    /**
     * Returns a consistent copy of the session's state for display.
     */
    @NotNull
    public synchronized Snapshot snapshot() {
        return new Snapshot(
            this.state, this.instanceId, this.info, this.exitCode, this.stoppingSince, this.agentTitle,
            this.closeRequested, this.restartPending
        );
    }

    /**
     * Returns whether the session runs an agent that can take a note: state RUNNING and not a debug shell. RUNNING is
     * what `hole list` reports, not "ready for input".
     */
    public synchronized boolean isRunningAgent() {
        return this.state == SessionState.RUNNING && !this.launch.debug();
    }

    /**
     * Returns the current `hole` process, {@code null} before {@link #start()}.
     */
    @Nullable
    public synchronized PtyProcess process() {
        return this.attempt == null ? null : this.attempt.process;
    }

    /**
     * Returns the paste directory of the current process while the session is alive, {@code null} when the process
     * was started without one (image paste off, or the directory could not be created) or the session has ended.
     */
    @Nullable
    public synchronized Path pasteDirectory() {
        return this.attempt == null || this.attempt.exited || !this.state.isAlive() ? null : this.attempt.pasteDirectory;
    }

    /**
     * Returns the agent session the current process runs while it is alive: the last session its hook reported,
     * otherwise the one it was started to resume. {@code null} without session tracking, before the first event of a
     * new session, or when the session has ended. Reads the hook folder; call off the EDT.
     */
    @Nullable
    public String currentAgentSessionId() {
        final Attempt current;
        synchronized (this) {
            current = this.attempt == null || this.attempt.exited || !this.state.isAlive() ? null : this.attempt;
        }
        if (current == null || current.kind == null) {
            return null;
        }
        final String reported = SessionHookFolder.currentSession(current.hookFolder, current.kind);
        return reported != null ? reported : current.resumeId;
    }

    /**
     * Creates the connector for a terminal widget that shows the current process. Call again after
     * {@link Listener#processRestarted(SandboxSession)}.
     */
    @NotNull
    public synchronized HoleTtyConnector createConnector() {
        if (this.attempt == null) {
            throw new IllegalStateException("Session " + this.instanceId + " is not started.");
        }
        this.attempt.connected = true;
        return new HoleTtyConnector(this.attempt.process, this.attempt);
    }

    /**
     * Records the terminal title the agent set (OSC 0/2).
     */
    public void setAgentTitle(@Nullable String title) {
        final String value = title == null ? "" : title;
        synchronized (this) {
            if (value.equals(this.agentTitle)) {
                return;
            }
            this.agentTitle = value;
        }
        fireChanged();
    }

    /**
     * The user closes the tab (or presses Close on an exited one). A running sandbox gets SIGINT (to its process group)
     * and switches to STOPPING; its tab closes when the process exits. An exited one is CLOSED at once.
     */
    public void requestClose() {
        final Attempt current;
        synchronized (this) {
            if (this.state == SessionState.CLOSED) {
                return;
            }
            if (this.state == SessionState.EXITED) {
                this.state = SessionState.CLOSED;
                current = null;
            } else {
                this.closeRequested = true;
                // a close wins over a pending restart: the tab closes when the process exits
                this.restartPending = false;
                this.pendingLaunch = null;
                enterStoppingLocked();
                current = this.attempt;
            }
        }
        if (current != null) {
            signal(current, ProcessSignaller.SIGINT, "SIGINT");
            this.services.metadata().refreshNow();
        }
        fireChanged();
    }

    /**
     * Restarts a RUNNING sandbox in the same tab: SIGINT to the process group of `hole start` (like a close), and once
     * the process has exited a new `hole start` with a new instance ID and {@code next} (config, executable and
     * environment may differ from the current launch). The terminal must reconnect on
     * {@link Listener#processRestarted(SandboxSession)}; when the new process cannot be spawned, the session becomes
     * EXITED and {@link Listener#restartFailed(SandboxSession, String)} is called.
     *
     * <p>Only a RUNNING session can be restarted: not while it starts (Hole has not reported it yet), stops (a close or
     * a restart is pending) or has exited.</p>
     *
     * @param next what to start after the current process has exited
     * @return {@code false} when the session is not RUNNING; nothing changed then
     */
    public boolean restart(@NotNull Launch next) {
        Objects.requireNonNull(next, "next");
        final Attempt current;
        synchronized (this) {
            if (this.state != SessionState.RUNNING || this.closeRequested || this.disposed || this.attempt == null) {
                return false;
            }
            this.restartPending = true;
            this.pendingLaunch = next;
            enterStoppingLocked();
            current = this.attempt;
        }
        LOG.info("Restarting sandbox " + current.instanceId + " (" + next.describe() + ")");
        signal(current, ProcessSignaller.SIGINT, "SIGINT");
        this.services.metadata().refreshNow();
        fireChanged();
        return true;
    }

    /**
     * Starts an EXITED sandbox again in the same tab: a new `hole start` with a new instance ID and {@code next}, like
     * the second half of {@link #restart(Launch)}. Blocking (spawns the process); call off the EDT.
     *
     * <p>While the new process is spawned the session is STOPPING with a pending restart (shown as "Restarting"), so a
     * second relaunch or restart is refused and a close request wins: it closes the tab, and a process spawned
     * meanwhile gets SIGINT. When the new process cannot be spawned, the session is EXITED again with the old exit code
     * and {@link Listener#restartFailed(SandboxSession, String)} is called.</p>
     *
     * @param next what to start
     * @return {@code false} when the session is not EXITED (or a close was requested); nothing changed then
     */
    public boolean relaunch(@NotNull Launch next) {
        Objects.requireNonNull(next, "next");
        final Attempt exited;
        final int code;
        synchronized (this) {
            if (this.state != SessionState.EXITED || this.closeRequested || this.disposed || this.attempt == null
                || this.exitCode == null) {
                return false;
            }
            exited = this.attempt;
            code = this.exitCode;
            this.restartPending = true;
            this.pendingLaunch = next;
            // the old process may have been stopping before it failed: the "Restarting" timer starts now
            this.stoppingSince = null;
            enterStoppingLocked();
        }
        LOG.info("Relaunching exited sandbox " + exited.instanceId + " (" + next.describe() + ")");
        fireChanged();
        restartExited(exited, code, next);
        return true;
    }

    /**
     * Force Stop: SIGKILL to the process group of `hole start`. The tab closes when it exits; Hole's watchdog, which
     * runs in its own session and is therefore not killed, keeps tearing the sandbox down in the background. During a
     * pending restart only the old process is killed: the tab stays and the restart goes on once it has exited.
     */
    public void forceStop() {
        final Attempt current;
        synchronized (this) {
            if (!this.state.isAlive()) {
                return;
            }
            if (!this.restartPending) {
                this.closeRequested = true;
            }
            enterStoppingLocked();
            current = this.attempt;
        }
        if (current != null) {
            signal(current, ProcessSignaller.SIGKILL, "SIGKILL");
        }
        fireChanged();
    }

    /**
     * Returns {@code true} when Force Stop should be offered: the sandbox has been stopping for at least
     * {@link #FORCE_STOP_AFTER} and a process may still run (see {@link Snapshot#relaunching()}).
     */
    public boolean canForceStop(@NotNull Instant now) {
        final Snapshot snapshot = snapshot();
        return snapshot.state() == SessionState.STOPPING
            && !snapshot.relaunching()
            && snapshot.stoppingSince() != null
            && !now.isBefore(snapshot.stoppingSince().plus(FORCE_STOP_AFTER));
    }

    /**
     * Project or IDE shutdown: marks the stop as requested, sends SIGINT to the process group and does not wait. No listener is called
     * afterwards.
     */
    public void shutdown() {
        final Attempt current;
        synchronized (this) {
            this.disposed = true;
            this.restartPending = false;
            this.pendingLaunch = null;
            current = this.attempt;
            if (this.state.isAlive()) {
                this.closeRequested = true;
                enterStoppingLocked();
            }
        }
        if (current != null) {
            current.unsubscribe();
            if (current.process.isAlive()) {
                signal(current, ProcessSignaller.SIGINT, "SIGINT");
            }
        }
    }

    /**
     * The tab is gone: ends the metadata subscription. A process that still runs (it should not) gets SIGINT.
     */
    public void dispose() {
        shutdown();
    }

    private void enterStoppingLocked() {
        if (this.state != SessionState.STOPPING) {
            this.state = SessionState.STOPPING;
        }
        if (this.stoppingSince == null) {
            this.stoppingSince = this.services.clock().instant();
        }
    }

    /**
     * @param resumeId the agent session to resume, {@code null} for a new one; ignored without session tracking
     */
    @NotNull
    private Attempt spawn(@NotNull Launch with, @NotNull String id, @Nullable String resumeId) throws IOException {
        final String executable = with.executable().toString();
        // before the spawn: Hole skips a missing library with only a warning
        final Path pasteDirectory = with.config().imagePaste() ? this.services.pastes().create(id) : null;
        final String paste = pasteDirectory == null ? null : pasteDirectory.toString();
        final SessionTracking tracking = with.debug() ? null : with.tracking();
        final AgentKind kind = tracking == null ? null : tracking.kind();
        final String resume = kind != null && resumeId != null && kind.isSessionId(resumeId) ? resumeId : null;
        final Path hookFolder = kind == null ? null : this.services.sessionHooks().create(id, kind);
        final PtyProcess process;
        try {
            final List<String> command = with.debug()
                ? HoleCommandBuilder.debug(executable, with.config(), id, paste, with.agentEnvironment())
                : HoleCommandBuilder.start(executable, with.config(), id, paste, sessionHook(kind, hookFolder, resume),
                    with.agentEnvironment());
            process = this.services.runner().spawn(command, with.workingDirectory(), with.environment());
        } catch (IOException | RuntimeException e) {
            this.services.pastes().delete(pasteDirectory);
            this.services.sessionHooks().delete(hookFolder);
            throw e;
        }
        if (resume != null) {
            LOG.info("Sandbox " + id + " resumes " + kind.displayName() + " session " + resume);
        }
        return new Attempt(id, process, pasteDirectory, kind, hookFolder, resume);
    }

    /**
     * Returns the agent arguments and the mount of session tracking: the hook only with its folder, the resume
     * arguments in any case.
     */
    @Nullable
    private static SessionHook sessionHook(@Nullable AgentKind kind, @Nullable Path hookFolder, @Nullable String resumeId) {
        if (kind == null) {
            return null;
        }
        final List<String> arguments = new ArrayList<>();
        if (hookFolder != null) {
            arguments.addAll(kind.hookArguments());
        }
        if (resumeId != null) {
            arguments.addAll(kind.resumeArguments(resumeId));
        }
        return hookFolder == null && arguments.isEmpty() ? null
            : new SessionHook(hookFolder == null ? null : hookFolder.toString(), arguments);
    }

    private void watch(@NotNull Attempt current) {
        try {
            current.subscription = this.services.metadata().subscribe(current.instanceId, new MetadataPoller.Listener() {
                @Override
                public void instanceUpdated(@Nullable InstanceInfo update) {
                    metadataReceived(current, update);
                }
            });
        } catch (IllegalStateException e) {
            // the poller is disposed (IDE shutdown): no metadata any more, but the exit must still be handled
            LOG.info("No metadata for sandbox " + current.instanceId + ": " + e.getMessage());
        }
        // not Process.onExit(): pty4j does not override it, and the JDK default parks a ForkJoinPool common-pool
        // thread in waitFor() for the whole life of the sandbox
        this.services.background().execute(() -> {
            if (awaitExit(current.process)) {
                processExited(current);
            }
        });
    }

    /**
     * Blocks the calling background thread until the process has exited.
     *
     * @return {@code false} when the thread was interrupted first (executor shutdown); the exit is not handled then
     */
    private static boolean awaitExit(@NotNull PtyProcess process) {
        try {
            process.waitFor();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void metadataReceived(@NotNull Attempt from, @Nullable InstanceInfo update) {
        if (update == null) {
            // not registered yet, or already gone while the process exits
            return;
        }
        synchronized (this) {
            if (from != this.attempt || !this.state.isAlive()) {
                return;
            }
            this.info = update;
            switch (update.status()) {
                case RUNNING -> {
                    if (this.state == SessionState.STARTING) {
                        this.state = SessionState.RUNNING;
                    }
                }
                case STOPPING -> enterStoppingLocked();
                default -> {
                    // STARTING keeps the state; UNKNOWN (a newer Hole) changes nothing
                }
            }
        }
        fireChanged();
    }

    private void processExited(@NotNull Attempt exited) {
        // the PID is reaped and may be reused: no signal may go to it any more
        exited.exited = true;
        // `hole start` has finished its teardown: nothing mounts the pasted images any more
        this.services.pastes().delete(exited.pasteDirectory);
        // nothing writes the hook's events any more: read the session the attempt ran last, then drop the folder
        if (exited.kind != null) {
            final String reported = SessionHookFolder.currentSession(exited.hookFolder, exited.kind);
            exited.lastSession = reported != null ? reported : exited.resumeId;
            exited.hookReported = reported != null;
        }
        this.services.sessionHooks().delete(exited.hookFolder);
        final int code = exitValue(exited.process);
        final boolean mayRetry;
        final Launch restartWith;
        synchronized (this) {
            if (exited != this.attempt) {
                return;
            }
            // restartPending stays set until the new process is installed (or the restart ends), so the spawn window
            // still renders as "Restarting" and a Force Stop in it does not cancel the restart
            restartWith = this.restartPending && !this.closeRequested && !this.disposed ? this.pendingLaunch : null;
            mayRetry = !this.closeRequested && code != 0 && !this.retried && !this.disposed;
        }
        exited.unsubscribe();

        // before the duplicate-ID check: the exit after SIGINT is expected and the output wait would only delay
        if (restartWith != null) {
            LOG.info("Sandbox " + exited.instanceId + " stopped for a restart (exit code " + code + ")");
            restartExited(exited, code, restartWith);
            return;
        }

        if (mayRetry && exited.connected && exited.reportsDuplicateId()) {
            final String newId = this.services.instanceIds().get();
            synchronized (this) {
                this.retried = true;
            }
            LOG.info("Hole rejected instance ID " + exited.instanceId + " (in use or leftovers); starting sandbox again as " + newId);
            if (retry(newId, exited)) {
                return;
            }
        }

        synchronized (this) {
            this.exitCode = code;
            this.state = this.closeRequested || code == 0 ? SessionState.CLOSED : SessionState.EXITED;
            // a resume that ended by itself with an error before its hook reported anything: the next restart must not
            // repeat it; once the hook reported, the session ran and a later crash does not drop it
            exited.resumeFailed = this.state == SessionState.EXITED && exited.resumeId != null && !exited.hookReported;
        }
        if (code != 0) {
            LOG.info("Sandbox " + exited.instanceId + " (" + launch().describe() + ") exited with code " + code
                + (this.snapshot().closeRequested() ? " after a stop request" : ""));
        }
        fireChanged();
    }

    /**
     * The process stopped by {@link #restart(Launch)} has exited, or an EXITED session is relaunched
     * ({@link #relaunch(Launch)}): starts the new one with a new instance ID. When it
     * cannot be spawned, the session becomes EXITED with the old exit code and the listener is told.
     */
    private void restartExited(@NotNull Attempt exited, int code, @NotNull Launch next) {
        if (isClosing()) {
            // a close request or shutdown came in between: no new process, the tab closes
            finishExited(code, false);
            fireChanged();
            return;
        }
        final String newId = this.services.instanceIds().get();
        LOG.info("Starting sandbox " + exited.instanceId + " again as " + newId);
        final String resumeId = resumeIdAfter(exited, next);
        final Attempt nextAttempt;
        try {
            nextAttempt = spawn(next, newId, resumeId);
        } catch (IOException | RuntimeException e) {
            // like a failed start: the user is told, the tab stays with the old output
            LOG.warn("Could not restart sandbox (" + next.describe() + ", instance " + newId + "): " + e.getMessage());
            if (finishExited(code, true)) {
                this.listener.restartFailed(this, Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName()));
            }
            fireChanged();
            return;
        }
        install(nextAttempt, next, true);
    }

    /**
     * Returns the session a restart or relaunch resumes (see {@link ResumeDecision}). Reads the agent's files; runs on
     * the background thread that awaited the exit.
     */
    @Nullable
    private static String resumeIdAfter(@NotNull Attempt exited, @NotNull Launch next) {
        final SessionTracking tracking = next.debug() ? null : next.tracking();
        if (tracking == null) {
            return null;
        }
        final String session = exited.kind == tracking.kind() ? exited.lastSession : null;
        return ResumeDecision.resumeId(tracking.policy(), session, exited.resumeFailed,
            id -> AgentSessions.hasConversation(tracking.home(), next.projectDirectory(), id));
    }

    /**
     * Ends the session after the process stopped for a restart has exited without a successor.
     *
     * @param failed the new process could not be spawned (otherwise a close request or shutdown cancelled the restart)
     * @return {@code true} when the session is EXITED (the user must be told), {@code false} when it is CLOSED
     */
    private synchronized boolean finishExited(int code, boolean failed) {
        this.restartPending = false;
        this.pendingLaunch = null;
        this.exitCode = code;
        this.state = failed && !this.closeRequested && !this.disposed ? SessionState.EXITED : SessionState.CLOSED;
        return this.state == SessionState.EXITED;
    }

    /**
     * Replaces the exited process by a new one with another instance ID (duplicate-ID retry).
     *
     * @return {@code false} when the session is closing or the new process could not be spawned
     */
    private boolean retry(@NotNull String newId, @NotNull Attempt exited) {
        if (isClosing()) {
            return false;
        }
        final Launch current = launch();
        final Attempt nextAttempt;
        try {
            // the same session again: Hole refused the instance ID before the agent ran
            nextAttempt = spawn(current, newId, exited.resumeId);
        } catch (IOException e) {
            LOG.warn("Could not start sandbox again (" + current.describe() + ", instance " + newId + "): " + e.getMessage());
            return false;
        }
        install(nextAttempt, current, false);
        return true;
    }

    /**
     * Makes a freshly spawned process the current one and tells the terminals to reconnect.
     *
     * @param nextAttempt the new process
     * @param next        what it runs
     * @param restart     a user restart: also forgets the retry, exit code, stopping time and agent title of the old one
     */
    private void install(@NotNull Attempt nextAttempt, @NotNull Launch next, boolean restart) {
        final boolean closing;
        synchronized (this) {
            this.attempt = nextAttempt;
            this.instanceId = nextAttempt.instanceId;
            this.launch = next;
            this.info = null;
            this.state = SessionState.STARTING;
            this.restartPending = false;
            this.pendingLaunch = null;
            if (restart) {
                // the new process gets its own duplicate-ID retry and a fresh header
                this.retried = false;
                this.exitCode = null;
                this.stoppingSince = null;
                this.agentTitle = "";
            }
            closing = this.disposed || this.closeRequested;
        }
        if (closing) {
            // shutdown() or a close request came while the new process was spawned and signalled the old one; SIGINT
            // first, because the poller may already be disposed (IDE shutdown)
            signal(nextAttempt, ProcessSignaller.SIGINT, "SIGINT");
            watch(nextAttempt);
            return;
        }
        watch(nextAttempt);
        this.listener.processRestarted(this);
        fireChanged();
    }

    private synchronized boolean isClosing() {
        return this.closeRequested || this.disposed;
    }

    private void signal(@NotNull Attempt target, int signal, @NotNull String name) {
        if (target.exited || !target.process.isAlive()) {
            return;
        }
        final long pid = target.process.pid();
        if (!this.services.signaller().send(pid, signal)) {
            LOG.warn("Could not send " + name + " to Hole process " + pid + " of instance " + target.instanceId);
        }
    }

    private void fireChanged() {
        synchronized (this) {
            if (this.disposed) {
                return;
            }
        }
        this.listener.sessionChanged(this);
    }

    /**
     * Returns {@code true} when Hole's output rejects the instance ID: it is in use by a running sandbox
     * (`instance ID '<id>' is already in use by <path>`), or an abandoned sandbox with the same instance name left
     * leftovers (`instance ID '<id>' has leftovers of an abandoned sandbox; …`). Both are solved by another ID. Hole
     * prints them as `[ERROR] …` lines, coloured in a terminal; the colour codes wrap the whole line, so a plain
     * substring search is enough.
     */
    static boolean reportsInstanceIdConflict(@NotNull CharSequence output, @NotNull String instanceId) {
        final String text = output.toString();
        final String prefix = "instance ID '" + instanceId + "' ";
        return text.contains(prefix + "is already in use") || text.contains(prefix + "has leftovers of an abandoned sandbox");
    }

    private static int exitValue(@NotNull PtyProcess process) {
        // called after awaitExit(): the process has exited
        return process.exitValue();
    }

    /**
     * What a session starts.
     *
     * @param config           form values
     * @param debug            start a debug shell (`-d`) instead of the agent
     * @param executable       absolute path of `hole`
     * @param workingDirectory the IDE project root
     * @param projectDirectory {@code config.projectPath()} resolved against the project root (for titles)
     * @param environment      environment of the user's shell
     * @param tracking         session tracking of the launch, {@code null} when it is off
     * @param agentEnvironment `KEY=VALUE` entries the start passes with `hole start --env`, decided once per launch so
     *                         every attempt of it (duplicate-ID retries) passes the same
     */
    public record Launch(
        @NotNull SandboxConfig config,
        boolean debug,
        @NotNull Path executable,
        @NotNull Path workingDirectory,
        @NotNull Path projectDirectory,
        @NotNull Map<String, String> environment,
        @Nullable SessionTracking tracking,
        @NotNull List<String> agentEnvironment
    ) {

        public Launch {
            environment = Map.copyOf(environment);
            agentEnvironment = List.copyOf(agentEnvironment);
        }

        /**
         * A launch without variables for `--env`.
         */
        public Launch(
            @NotNull SandboxConfig config, boolean debug, @NotNull Path executable, @NotNull Path workingDirectory,
            @NotNull Path projectDirectory, @NotNull Map<String, String> environment, @Nullable SessionTracking tracking
        ) {
            this(config, debug, executable, workingDirectory, projectDirectory, environment, tracking, List.of());
        }

        /**
         * A launch without session tracking.
         */
        public Launch(
            @NotNull SandboxConfig config, boolean debug, @NotNull Path executable, @NotNull Path workingDirectory,
            @NotNull Path projectDirectory, @NotNull Map<String, String> environment
        ) {
            this(config, debug, executable, workingDirectory, projectDirectory, environment, null, List.of());
        }

        /**
         * Returns {@code true} when the agent's session is tracked: a restart continues it when it can.
         */
        public boolean tracksSession() {
            return this.tracking != null && !this.debug;
        }

        /**
         * Returns a description for logs: agent, profile, project path and mode. Never the command line, whose agent
         * arguments may carry secrets, nor the environment.
         */
        @NotNull
        public String describe() {
            return "agent " + this.config.agent()
                + (this.config.profile().isBlank() ? "" : ", profile " + this.config.profile())
                + ", project " + this.projectDirectory
                + (this.debug ? ", debug shell" : "")
                + (tracksSession() ? ", session tracking" : "");
        }

        @Override
        public String toString() {
            // the environment and agent arguments stay out of logs and exception messages
            return "Launch[" + describe() + "]";
        }
    }

    /**
     * Consistent view of a session.
     *
     * @param state          lifecycle state
     * @param instanceId     current instance ID
     * @param info           latest metadata, {@code null} until Hole lists the instance
     * @param exitCode       exit code once the process ended
     * @param stoppingSince  when STOPPING began
     * @param agentTitle     terminal title set by the agent, empty when none
     * @param closeRequested the plugin stopped the sandbox
     * @param restartPending the process is stopping for a restart in the same tab
     */
    public record Snapshot(
        @NotNull SessionState state,
        @NotNull String instanceId,
        @Nullable InstanceInfo info,
        @Nullable Integer exitCode,
        @Nullable Instant stoppingSince,
        @NotNull String agentTitle,
        boolean closeRequested,
        boolean restartPending
    ) {

        /**
         * Returns {@code true} while an EXITED sandbox is started again ({@link #relaunch(Launch)}): STOPPING with the
         * old exit code still set, which no other stop has. There is no process to kill then, so Force Stop is not
         * offered.
         */
        public boolean relaunching() {
            return this.state == SessionState.STOPPING && this.exitCode != null;
        }
    }

    /**
     * Notified about changes; called on background threads.
     */
    public interface Listener {

        /**
         * State, metadata or title changed.
         */
        void sessionChanged(@NotNull SandboxSession session);

        /**
         * The process was replaced (retry with a new instance ID, or a restart); terminals must reconnect.
         */
        void processRestarted(@NotNull SandboxSession session);

        /**
         * A restart stopped the old process, but the new one could not be spawned; the session is EXITED now.
         *
         * @param reason message of the failure, without the command line
         */
        default void restartFailed(@NotNull SandboxSession session, @NotNull String reason) {
        }
    }

    /**
     * One `hole start` process and the output seen from it.
     */
    private final class Attempt implements HoleTtyConnector.OutputTap, Osc52Parser.Listener {

        private final String instanceId;
        private final PtyProcess process;
        /** Mounted for the image paste, {@code null} when the process was started without it. */
        private final Path pasteDirectory;
        /** The agent whose session is tracked, {@code null} without session tracking. */
        private final AgentKind kind;
        /** Mounted for the session hook, {@code null} when the process was started without it. */
        private final Path hookFolder;
        /** The session the process was started to resume, {@code null} for a new one. */
        private final String resumeId;
        /** The session it ran last, read once it has exited. */
        private volatile String lastSession;
        /** It resumed a session and exited non-zero by itself. */
        private volatile boolean resumeFailed;
        /** Its hook reported a session (read once it has exited). */
        private volatile boolean hookReported;
        private final StringBuilder earlyOutput = new StringBuilder();
        private final CompletableFuture<Void> outputClosed = new CompletableFuture<>();
        /** Clipboard writes (OSC 52) of this process; a new process starts with a fresh one. */
        private final Osc52Parser clipboard = new Osc52Parser(this);
        private volatile Disposable subscription;
        /** The process has exited (the exit wait returned). */
        private volatile boolean exited;
        /**
         * A terminal reads the output. Without one the duplicate-ID error cannot be seen, and nothing else may read
         * the pty, because the output would then be missing from the tab.
         */
        private volatile boolean connected;

        private Attempt(
            @NotNull String instanceId, @NotNull PtyProcess process, @Nullable Path pasteDirectory, @Nullable AgentKind kind,
            @Nullable Path hookFolder, @Nullable String resumeId
        ) {
            this.instanceId = instanceId;
            this.process = process;
            this.pasteDirectory = pasteDirectory;
            this.kind = kind;
            this.hookFolder = hookFolder;
            this.resumeId = resumeId;
        }

        @Override
        public void output(char @NotNull [] buffer, int offset, int length) {
            synchronized (this.earlyOutput) {
                final int room = EARLY_OUTPUT_LIMIT - this.earlyOutput.length();
                if (room > 0) {
                    this.earlyOutput.append(buffer, offset, Math.min(room, length));
                }
            }
            synchronized (this.clipboard) {
                this.clipboard.feed(buffer, offset, length);
            }
        }

        @Override
        public void copied(@NotNull String text) {
            LOG.debug("Sandbox " + this.instanceId + " copied " + text.codePointCount(0, text.length())
                + " characters to the clipboard");
            try {
                SandboxSession.this.services.clipboard().copy(SandboxSession.this, text);
            } catch (RuntimeException e) {
                // called from the terminal's read: a failure must not end the output of the tab
                LOG.warn("Could not copy the clipboard text of sandbox " + this.instanceId, e);
            }
        }

        @Override
        public void tooLarge() {
            LOG.debug("Sandbox " + this.instanceId + " wrote a clipboard text over the limit; dropped");
            try {
                SandboxSession.this.services.clipboard().tooLarge(SandboxSession.this);
            } catch (RuntimeException e) {
                LOG.warn("Could not report the dropped clipboard text of sandbox " + this.instanceId, e);
            }
        }

        @Override
        public void closed() {
            this.outputClosed.complete(null);
        }

        private void unsubscribe() {
            final Disposable current = this.subscription;
            if (current != null) {
                current.dispose();
            }
        }

        /**
         * Waits for the rest of the output and looks for Hole's rejection of the instance ID.
         */
        private boolean reportsDuplicateId() {
            try {
                this.outputClosed.get(OUTPUT_DRAIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException | ExecutionException e) {
                // no terminal read the output in time; decide on what was read
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (this.earlyOutput) {
                return reportsInstanceIdConflict(this.earlyOutput, this.instanceId);
            }
        }
    }
}
