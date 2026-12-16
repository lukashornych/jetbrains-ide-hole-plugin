package io.github.lukashornych.hole.idea.ui;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.CaretState;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.LogicalPosition;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.NioFiles;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.lukashornych.hole.idea.session.NoteReference;
import io.github.lukashornych.hole.idea.session.NoteText;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/**
 * The two entry points into the Send to Agent dialog — the intention and <i>Send to Hole…</i> — with the dialog
 * replaced by a recording seam: when they are offered, and what they would send from each place.
 */
public class SendToAgentEntryPointsTest extends BasePlatformTestCase {

    private Path temp;
    private VirtualFile source;
    private VirtualFile docs;
    private final List<List<NoteReference>> opened = new CopyOnWriteArrayList<>();
    private final List<String> told = new CopyOnWriteArrayList<>();
    private boolean supportedOs = true;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        this.temp = Files.createTempDirectory("hole-send").toRealPath();
        final Path src = Files.createDirectories(this.temp.resolve("demo/src"));
        Files.writeString(src.resolve("Notes.txt"), "one\ntwo\nthree\nfour\n");
        Files.createDirectories(this.temp.resolve("demo/docs"));
        this.source = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(src.resolve("Notes.txt"));
        this.docs = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.temp.resolve("demo/docs"));
        assertNotNull(this.source);
        assertNotNull(this.docs);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            NioFiles.deleteRecursively(this.temp);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testTheIntentionIsOfferedForASelectionInALocalFile() {
        final Editor editor = openSelecting(1, 0, 3, 0);
        final SendSelectionIntention intention = intention();

        assertTrue(intention.isAvailable(getProject(), editor, myFixture.getFile()));
        assertTrue("registered for every language",
            myFixture.getAvailableIntentions().stream().anyMatch(action -> SendSelectionIntention.TEXT.equals(action.getText())));

        intention.invoke(getProject(), editor, myFixture.getFile());
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertEquals(List.of(List.of(new NoteReference(this.source.getPath(), 2, 3))), this.opened);
    }

    public void testTheIntentionIsNotOfferedWithoutASelection() {
        final Editor editor = openSelecting(1, 0, 1, 0);

        assertFalse(intention().isAvailable(getProject(), editor, myFixture.getFile()));
        assertFalse(myFixture.getAvailableIntentions().stream().anyMatch(action -> SendSelectionIntention.TEXT.equals(action.getText())));
    }

    public void testTheIntentionIsNotOfferedForAFileWithoutAHostPath() {
        final Editor editor = memoryEditor();
        editor.getSelectionModel().setSelection(0, 5);

        assertFalse(intention().isAvailable(getProject(), editor, null));
    }

    public void testTheIntentionIsNotOfferedWhereHoleDoesNotRun() {
        final Editor editor = openSelecting(1, 0, 3, 0);
        this.supportedOs = false;

        assertFalse(intention().isAvailable(getProject(), editor, myFixture.getFile()));
    }

    public void testTheIntentionNeverModifiesTheFile() {
        final Editor editor = openSelecting(0, 1, 0, 2);
        final IntentionAction intention = intention();

        assertFalse(intention.startInWriteAction());
        assertNull("no 'make writable' question", intention.getElementToMakeWritable(myFixture.getFile()));
        assertSame(IntentionPreviewInfo.EMPTY, intention.generatePreview(getProject(), editor, myFixture.getFile()));
    }

    public void testWithSeveralCaretsTheFirstSelectionInTheDocumentIsSent() {
        final Editor editor = openSelecting(0, 0, 0, 0);
        // the caret of the later selection comes first in the list
        editor.getCaretModel().setCaretsAndSelections(List.of(
            new CaretState(new LogicalPosition(3, 1), new LogicalPosition(2, 0), new LogicalPosition(3, 1)),
            new CaretState(new LogicalPosition(0, 2), new LogicalPosition(0, 0), new LogicalPosition(0, 2))
        ));
        assertEquals(2, editor.getCaretModel().getCaretCount());

        intention().invoke(getProject(), editor, myFixture.getFile());
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertEquals(List.of(List.of(new NoteReference(this.source.getPath(), 1, 1))), this.opened);
    }

    public void testTheEditorMenuSendsTheSelectedLinesOrTheFile() {
        final Editor editor = openSelecting(0, 0, 1, 2);
        final DataContext context = context(editor, this.source, null);

        assertEnabled(ActionPlaces.EDITOR_POPUP, context);
        perform(ActionPlaces.EDITOR_POPUP, context);
        editor.getSelectionModel().removeSelection();
        perform(ActionPlaces.EDITOR_POPUP, context);

        assertEquals(List.of(
            List.of(new NoteReference(this.source.getPath(), 1, 2)),
            List.of(NoteReference.of(this.source.getPath()))
        ), this.opened);
    }

    public void testTheEditorMenuUsesTheFileOfTheDocumentNotTheContextFile() {
        final Editor editor = openSelecting(0, 0, 0, 2);
        // another file in the context, as inside other editors: ignored
        perform(ActionPlaces.EDITOR_POPUP, context(editor, this.docs, null));

        assertEquals(List.of(List.of(new NoteReference(this.source.getPath(), 1, 1))), this.opened);
    }

    public void testTheEditorTabMenuSendsTheFileWithoutLines() {
        final Editor editor = openSelecting(0, 0, 2, 0);
        final DataContext context = context(editor, this.source, null);

        assertEnabled(ActionPlaces.EDITOR_TAB_POPUP, context);
        perform(ActionPlaces.EDITOR_TAB_POPUP, context);

        assertEquals(List.of(List.of(NoteReference.of(this.source.getPath()))), this.opened);
    }

    public void testAnEditorTabOfAFileWithoutAHostPathHasNoEntry() {
        final Editor editor = memoryEditor();
        final DataContext context = context(editor, FileDocumentManager.getInstance().getFile(editor.getDocument()), null);

        assertHidden(ActionPlaces.EDITOR_TAB_POPUP, context);
        assertHidden(ActionPlaces.EDITOR_POPUP, context);
    }

    public void testTheProjectViewSendsTheLocalFilesAndFoldersWithASlash() {
        final VirtualFile memory = new LightVirtualFile("memory.txt", "one\n");
        final DataContext context = context(null, null, new VirtualFile[]{this.source, memory, this.docs});

        assertEnabled(ActionPlaces.PROJECT_VIEW_POPUP, context);
        perform(ActionPlaces.PROJECT_VIEW_POPUP, context);

        assertEquals(List.of(List.of(NoteReference.of(this.source.getPath()), NoteReference.of(this.docs.getPath() + "/"))), this.opened);
    }

    public void testAMenuWithNothingToSendHasNoEntry() {
        assertHidden(ActionPlaces.PROJECT_VIEW_POPUP, context(null, null, new VirtualFile[]{new LightVirtualFile("memory.txt", "one\n")}));
        assertHidden(ActionPlaces.PROJECT_VIEW_POPUP, context(null, null, null));
    }

    public void testFindActionIsAlwaysAvailableAndExplainsWhenThereIsNothingToSend() {
        final DataContext nothing = context(null, null, null);
        final Presentation presentation = update(ActionPlaces.ACTION_SEARCH, ActionUiKind.SEARCH_POPUP, nothing);
        assertTrue(presentation.isEnabledAndVisible());

        perform(ActionPlaces.ACTION_SEARCH, nothing);

        assertEquals(List.of(), this.opened);
        assertEquals(List.of(SendToHoleAction.NOTHING_TO_SEND), this.told);
    }

    public void testTheEntryIsHiddenWhereHoleDoesNotRun() {
        final Editor editor = openSelecting(0, 0, 1, 0);
        this.supportedOs = false;

        assertHidden(ActionPlaces.EDITOR_POPUP, context(editor, this.source, null));
        assertFalse(update(ActionPlaces.ACTION_SEARCH, ActionUiKind.SEARCH_POPUP, context(editor, this.source, null)).isVisible());
    }

    public void testTheActionIsUpdatedOnABackgroundThread() throws Exception {
        final Editor editor = openSelecting(0, 0, 1, 0);
        final DataContext context = context(editor, this.source, null);
        final SendToHoleAction action = action();
        assertEquals(ActionUpdateThread.BGT, action.getActionUpdateThread());

        final Presentation presentation = ApplicationManager.getApplication().executeOnPooledThread(() -> ReadAction.compute(() -> {
            final AnActionEvent event = AnActionEvent.createEvent(
                context, action.getTemplatePresentation().clone(), ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, null
            );
            action.update(event);
            return event.getPresentation();
        })).get(20, TimeUnit.SECONDS);

        assertTrue(presentation.isEnabledAndVisible());
    }

    public void testTooManyFilesAreRefusedWithAWarning() {
        final List<Notification> shown = notifications();
        final List<NoteReference> references = IntStream.rangeClosed(1, NoteText.REFERENCES_MAX + 1)
            .mapToObj(index -> NoteReference.of(this.temp.resolve("demo/f" + index).toString()))
            .toList();

        SendToAgent.open(getProject(), references);
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertEquals(1, shown.size());
        assertEquals(NotificationType.WARNING, shown.get(0).getType());
        assertEquals("Hole", shown.get(0).getTitle());
        assertEquals(StringUtil.escapeXmlEntities(SendToAgentModel.TOO_MANY), shown.get(0).getContent());
    }

    public void testATooLongPathIsRefusedAsANoteNotSent() {
        final List<Notification> shown = notifications();

        SendToAgent.open(getProject(), List.of(NoteReference.of("/" + "a".repeat(NoteText.PATH_MAX_BYTES))));
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertEquals(1, shown.size());
        assertEquals(NotificationType.WARNING, shown.get(0).getType());
        assertEquals(SendToAgentModel.NOT_SENT, shown.get(0).getTitle());
        assertEquals(SendToAgentModel.INVALID_REFERENCE, shown.get(0).getContent());
    }

    public void testNothingToOpenShowsNothing() {
        final List<Notification> shown = notifications();

        SendToAgent.open(getProject(), List.of());
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

        assertEquals(List.of(), shown);
    }

    public void testTheActionIsRegisteredInTheThreeMenus() {
        final ActionManager actions = ActionManager.getInstance();
        final AnAction action = actions.getAction("Hole.SendToHole");
        assertInstanceOf(action, SendToHoleAction.class);
        assertEquals("Send to Hole…", action.getTemplatePresentation().getText());
        for (String group : List.of("EditorPopupMenu", "EditorTabPopupMenu", "ProjectViewPopupMenu")) {
            final AnAction parent = actions.getAction(group);
            assertInstanceOf(parent, DefaultActionGroup.class);
            // the group may still hold the action's stub: compare ids
            assertTrue(group, Arrays.stream(((DefaultActionGroup) parent).getChildActionsOrStubs())
                .map(actions::getId).anyMatch("Hole.SendToHole"::equals));
        }
    }

    /**
     * An editor of a document that exists only in memory, released with the test.
     */
    @NotNull
    private Editor memoryEditor() {
        final var document = FileDocumentManager.getInstance().getDocument(new LightVirtualFile("memory.txt", "one\ntwo\n"));
        assertNotNull(document);
        final Editor editor = EditorFactory.getInstance().createEditor(document, getProject());
        Disposer.register(getTestRootDisposable(), () -> EditorFactory.getInstance().releaseEditor(editor));
        return editor;
    }

    /**
     * Collects the balloons of the project from now on.
     */
    @NotNull
    private List<Notification> notifications() {
        final List<Notification> shown = new CopyOnWriteArrayList<>();
        getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
            @Override
            public void notify(@NotNull Notification notification) {
                shown.add(notification);
            }
        });
        return shown;
    }

    @NotNull
    private SendSelectionIntention intention() {
        return new SendSelectionIntention((project, references) -> this.opened.add(references), () -> this.supportedOs);
    }

    @NotNull
    private SendToHoleAction action() {
        return new SendToHoleAction(SendSource::resolve, (project, references) -> this.opened.add(references),
            () -> this.supportedOs, (project, text) -> this.told.add(text), project -> null);
    }

    /**
     * Opens the local file in an editor with the selection from (line, column) to (line, column), 0-based.
     */
    @NotNull
    private Editor openSelecting(int startLine, int startColumn, int endLine, int endColumn) {
        myFixture.configureFromExistingVirtualFile(this.source);
        final Editor editor = myFixture.getEditor();
        final var document = editor.getDocument();
        editor.getSelectionModel().setSelection(
            document.getLineStartOffset(startLine) + startColumn, document.getLineStartOffset(endLine) + endColumn
        );
        return editor;
    }

    @NotNull
    private DataContext context(@Nullable Editor editor, @Nullable VirtualFile file, VirtualFile @Nullable [] files) {
        final Project project = getProject();
        final SimpleDataContext.Builder builder = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project);
        if (editor != null) {
            builder.add(CommonDataKeys.EDITOR, editor).add(CommonDataKeys.HOST_EDITOR, editor);
        }
        if (file != null) {
            builder.add(CommonDataKeys.VIRTUAL_FILE, file);
        }
        if (files != null) {
            builder.add(CommonDataKeys.VIRTUAL_FILE_ARRAY, files);
        }
        return builder.build();
    }

    @NotNull
    private Presentation update(@NotNull String place, @NotNull ActionUiKind kind, @NotNull DataContext context) {
        final SendToHoleAction action = action();
        final AnActionEvent event = AnActionEvent.createEvent(context, action.getTemplatePresentation().clone(), place, kind, null);
        action.update(event);
        return event.getPresentation();
    }

    private void perform(@NotNull String place, @NotNull DataContext context) {
        final SendToHoleAction action = action();
        action.actionPerformed(AnActionEvent.createEvent(context, action.getTemplatePresentation().clone(), place, ActionUiKind.POPUP, null));
    }

    private void assertEnabled(@NotNull String place, @NotNull DataContext context) {
        assertTrue(place, update(place, ActionUiKind.POPUP, context).isEnabledAndVisible());
    }

    private void assertHidden(@NotNull String place, @NotNull DataContext context) {
        assertFalse(place, update(place, ActionUiKind.POPUP, context).isVisible());
    }
}
