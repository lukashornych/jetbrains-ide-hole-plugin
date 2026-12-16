package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.NioFiles;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.hole.HoleListClient;
import io.github.lukashornych.hole.idea.hole.InstanceIdGenerator;
import io.github.lukashornych.hole.idea.hole.MetadataPoller;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.process.CliRunner;
import io.github.lukashornych.hole.idea.session.ClipboardSink;
import io.github.lukashornych.hole.idea.session.HoleTerminalRunner;
import io.github.lukashornych.hole.idea.session.MetadataSource;
import io.github.lukashornych.hole.idea.session.NoteOutcome;
import io.github.lukashornych.hole.idea.session.NoteReference;
import io.github.lukashornych.hole.idea.session.PasteDirectory;
import io.github.lukashornych.hole.idea.session.ProcessSignaller;
import io.github.lukashornych.hole.idea.session.SandboxSession;
import io.github.lukashornych.hole.idea.session.SandboxSessionManager;
import io.github.lukashornych.hole.idea.session.SessionServices;
import io.github.lukashornych.hole.idea.session.SessionState;
import io.github.lukashornych.hole.idea.session.SessionView;
import io.github.lukashornych.hole.idea.session.StartFailureNotifier;
import io.github.lukashornych.hole.idea.testutil.FakeHole;
import io.github.lukashornych.hole.idea.testutil.TerminalDrain;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * <i>Send to Hole…</i> as the button of the floating selection toolbar: shown only while an agent runs and text is
 * selected in a local file, and decided from memory only — the session manager is never created, the resolver never
 * called and the disk never read. Sessions run on the fake {@code hole}.
 */
public class SendToHoleActionToolbarTest extends BasePlatformTestCase {

    /**
     * A project of this class only: other light tests create the session manager in the shared project, and the
     * test that the toolbar never creates it needs a project where it does not exist yet.
     */
    private static final LightProjectDescriptor OWN_PROJECT = new LightProjectDescriptor();

    private Path temp;
    private FakeHole hole;
    private MetadataPoller poller;
    private ExecutorService background;
    private SandboxSessionManager manager;
    private VirtualFile local;
    private Path localPath;
    private boolean supportedOs = true;
    private final List<List<NoteReference>> opened = new CopyOnWriteArrayList<>();
    private final List<String> told = new CopyOnWriteArrayList<>();

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return OWN_PROJECT;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        this.temp = Files.createTempDirectory("hole-toolbar").toRealPath();
        final Path src = Files.createDirectories(this.temp.resolve("demo/src"));
        this.localPath = Files.writeString(src.resolve("Notes.txt"), "one\ntwo\nthree\nfour\n");
        this.local = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.localPath);
        assertNotNull(this.local);

        this.hole = FakeHole.install(this.temp.resolve("fake"));
        this.hole.environment().put("FAKE_HOLE_RUNNING_AFTER", "0.3");
        final Path project = this.temp.resolve("demo");
        final HoleListClient client = new HoleListClient(this.hole.executable().toString(), new CliRunner(this.hole::environment));
        this.poller = new MetadataPoller(client::listAll, Executors.newSingleThreadScheduledExecutor(), true,
            Duration.ofMillis(100), Duration.ofMillis(300));
        this.background = Executors.newCachedThreadPool();
        final HoleExecutable executable = new HoleExecutable(() -> this.hole.executable().toString(), new CliRunner(this.hole::environment));
        final SessionServices services = new SessionServices(
            new HoleTerminalRunner(), ProcessSignaller.PROCESS_GROUP, MetadataSource.of(this.poller),
            new InstanceIdGenerator()::generate, Clock.systemUTC(), this.background, PasteDirectory.disabled(), ClipboardSink.NONE
        );
        this.manager = new SandboxSessionManager(
            project, executable::probe, this.hole::environment, services,
            runnable -> ApplicationManager.getApplication().invokeLater(runnable, ModalityState.any()),
            new FailingNotifier()
        );
        this.manager.attachView(new DrainingView());
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            for (SandboxSession session : this.manager.sessions()) {
                session.forceStop();
            }
            this.manager.dispose();
            this.poller.dispose();
            this.background.shutdownNow();
            NioFiles.deleteRecursively(this.temp);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testWithoutASessionManagerTheButtonIsHiddenAndTheManagerIsNotCreated() {
        // the registered action, with the real lookup of the manager
        final AnAction action = ActionManager.getInstance().getAction(SelectionToolbarGroups.ACTION);
        assertInstanceOf(action, SendToHoleAction.class);
        assertNull("precondition: no manager yet", getProject().getServiceIfCreated(SandboxSessionManager.class));

        final AnActionEvent event = toolbarEvent(action, context(selectInLocalFile()));
        action.update(event);

        assertFalse(event.getPresentation().isVisible());
        assertNull("update never creates the manager", getProject().getServiceIfCreated(SandboxSessionManager.class));
    }

    public void testTheButtonShowsOnlyWhileAnAgentRuns() {
        final DataContext context = context(selectInLocalFile());
        assertFalse("no tab", update(context).isVisible());

        startDebugShell("aaaaaa");
        this.hole.environment().put("FAKE_HOLE_START_EXIT", "1");
        final SandboxSession exited = start("bbbbbb");
        this.hole.environment().remove("FAKE_HOLE_START_EXIT");
        this.hole.environment().put("FAKE_HOLE_RUNNING_AFTER", "100");
        final SandboxSession starting = start("cccccc");
        this.hole.environment().put("FAKE_HOLE_RUNNING_AFTER", "0.3");
        waitOnEdt(() -> exited.snapshot().state() == SessionState.EXITED
            && this.manager.sessions().stream().anyMatch(session -> session.launch().debug() && session.snapshot().state() == SessionState.RUNNING),
            "a running debug shell and an exited tab");
        assertEquals(SessionState.STARTING, starting.snapshot().state());
        assertFalse("a debug shell, an exited and a starting tab", update(context).isVisible());

        startRunningAgent("dddddd");
        final Presentation presentation = update(context);
        assertTrue(presentation.isEnabledAndVisible());
        assertEquals(SendSelectionIntention.TEXT, presentation.getText());
        assertNotNull("an icon button", ActionManager.getInstance().getAction(SelectionToolbarGroups.ACTION).getTemplatePresentation().getIcon());
    }

    public void testTheButtonNeedsASelectionInALocalFile() {
        startRunningAgent("aaaaaa");
        final Editor editor = selectInLocalFile();
        assertTrue(update(context(editor)).isVisible());

        editor.getSelectionModel().removeSelection();
        assertFalse("no selection", update(context(editor)).isVisible());

        final Editor memory = memoryEditor();
        memory.getSelectionModel().setSelection(0, 3);
        assertFalse("a file without a host path", update(context(memory)).isVisible());

        assertFalse("no editor", update(SimpleDataContext.getProjectContext(getProject())).isVisible());

        this.supportedOs = false;
        assertFalse("an unsupported OS", update(context(selectInLocalFile())).isVisible());
    }

    public void testTheButtonDoesNotReadTheDisk() throws Exception {
        startRunningAgent("aaaaaa");
        final DataContext context = context(selectInLocalFile());

        // deleted behind the VFS: an exists() or a stat in update would hide the button
        Files.delete(this.localPath);

        assertTrue(update(context).isEnabledAndVisible());
    }

    public void testTheButtonIsUpdatedOnABackgroundThread() throws Exception {
        startRunningAgent("aaaaaa");
        final DataContext context = context(selectInLocalFile());
        final SendToHoleAction action = action();

        final Presentation presentation = ApplicationManager.getApplication().executeOnPooledThread(() -> ReadAction.compute(() -> {
            final AnActionEvent event = toolbarEvent(action, context);
            action.update(event);
            return event.getPresentation();
        })).get(20, TimeUnit.SECONDS);

        assertTrue(presentation.isEnabledAndVisible());
    }

    public void testTheButtonSendsTheSelectedLinesOrNothing() {
        final Editor editor = selectInLocalFile();
        final DataContext context = context(editor);

        perform(context);
        editor.getSelectionModel().removeSelection();
        perform(context);

        assertEquals("never the file without lines", List.of(List.of(new NoteReference(this.local.getPath(), 2, 3))), this.opened);
        assertEquals(List.of(), this.told);
    }

    public void testTheDescriptionIsResetAfterADisabledEntry() {
        final SendToHoleAction action = new SendToHoleAction(SendSource::resolve, (project, references) -> this.opened.add(references),
            () -> true, (project, text) -> this.told.add(text), project -> this.manager);
        final Presentation presentation = action.getTemplatePresentation().clone();
        presentation.setDescription(DiffLines.REVISION);

        final AnActionEvent event = AnActionEvent.createEvent(
            context(selectInLocalFile()), presentation, ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, null
        );
        action.update(event);

        assertEquals(action.getTemplatePresentation().getDescription(), event.getPresentation().getDescription());
    }

    /**
     * Opens the local file with lines 2–3 selected.
     */
    @NotNull
    private Editor selectInLocalFile() {
        myFixture.configureFromExistingVirtualFile(this.local);
        final Editor editor = myFixture.getEditor();
        final var document = editor.getDocument();
        editor.getSelectionModel().setSelection(document.getLineStartOffset(1), document.getLineEndOffset(2));
        return editor;
    }

    @NotNull
    private Editor memoryEditor() {
        final var document = FileDocumentManager.getInstance().getDocument(new LightVirtualFile("memory.txt", "one\ntwo\n"));
        assertNotNull(document);
        final Editor editor = EditorFactory.getInstance().createEditor(document, getProject());
        Disposer.register(getTestRootDisposable(), () -> EditorFactory.getInstance().releaseEditor(editor));
        return editor;
    }

    @NotNull
    private DataContext context(@NotNull Editor editor) {
        return SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, getProject())
            .add(CommonDataKeys.EDITOR, editor)
            .add(CommonDataKeys.HOST_EDITOR, editor)
            .build();
    }

    /**
     * The action with this test's manager, a resolver that fails the test (the toolbar never resolves) and recording
     * seams.
     */
    @NotNull
    private SendToHoleAction action() {
        return new SendToHoleAction(
            (place, context, full) -> {
                throw new AssertionError("the toolbar must not resolve (place " + place + ")");
            },
            (project, references) -> this.opened.add(references), () -> this.supportedOs, (project, text) -> this.told.add(text),
            project -> this.manager
        );
    }

    @NotNull
    private static AnActionEvent toolbarEvent(@NotNull AnAction action, @NotNull DataContext context) {
        return AnActionEvent.createEvent(
            context, action.getTemplatePresentation().clone(), ActionPlaces.EDITOR_FLOATING_TOOLBAR, ActionUiKind.TOOLBAR, null
        );
    }

    @NotNull
    private Presentation update(@NotNull DataContext context) {
        final SendToHoleAction action = action();
        final AnActionEvent event = toolbarEvent(action, context);
        action.update(event);
        return event.getPresentation();
    }

    private void perform(@NotNull DataContext context) {
        final SendToHoleAction action = action();
        action.actionPerformed(toolbarEvent(action, context));
    }

    private void startRunningAgent(@NotNull String id) {
        final SandboxSession session = start(id);
        waitOnEdt(() -> session.snapshot().state() == SessionState.RUNNING, "running " + id);
    }

    private void startDebugShell(@NotNull String id) {
        startWith(id, true);
    }

    @NotNull
    private SandboxSession start(@NotNull String id) {
        return startWith(id, false);
    }

    @NotNull
    private SandboxSession startWith(@NotNull String id, boolean debug) {
        final CompletableFuture<SandboxSession> future = this.manager.start(SandboxConfig.defaults(), debug, id);
        waitOnEdt(future::isDone, "started " + id);
        final SandboxSession session = future.join();
        assertNotNull("started " + id, session);
        waitOnEdt(() -> this.manager.sessions().contains(session), "tab of " + id);
        return session;
    }

    private static void waitOnEdt(@NotNull BooleanSupplier condition, @NotNull String what) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
        fail("Timed out waiting for: " + what);
    }

    /**
     * Reads every tab's pty like a terminal.
     */
    private static final class DrainingView implements SessionView {

        @Override
        public void add(@NotNull SandboxSession session) {
            TerminalDrain.start(session.createConnector());
        }

        @Override
        public void update(@NotNull SandboxSession session) {
        }

        @Override
        public void processRestarted(@NotNull SandboxSession session) {
            TerminalDrain.start(session.createConnector());
        }

        @Override
        public void select(@NotNull SandboxSession session) {
        }

        @Override
        public void remove(@NotNull SandboxSession session) {
        }

        @Override
        public @NotNull CompletableFuture<NoteOutcome> type(
            @NotNull SandboxSession session, @NotNull String message, @NotNull BooleanSupplier sameProcess
        ) {
            return CompletableFuture.completedFuture(NoteOutcome.NOT_READY);
        }
    }

    private static final class FailingNotifier implements StartFailureNotifier {

        @Override
        public void cannotStart(@NotNull HoleCapability capability) {
            fail("cannot start: " + capability.message());
        }

        @Override
        public void environmentUnavailable(@NotNull String shell, @NotNull String reason, @NotNull Runnable retry) {
            fail("environment unavailable: " + reason);
        }

        @Override
        public void spawnFailed(@NotNull String reason) {
            fail("spawn failed: " + reason);
        }

        @Override
        public void restartFailed(@NotNull String reason) {
            fail("restart failed: " + reason);
        }

        @Override
        public void resolveFailed(@NotNull String agentSpec, @NotNull String project, @NotNull String message, boolean restart) {
            fail("resolve failed: " + message);
        }
    }
}
