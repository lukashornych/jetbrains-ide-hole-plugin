package io.github.lukashornych.hole.idea.ui;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffContext;
import com.intellij.diff.FrameDiffTool;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer;
import com.intellij.diff.tools.util.DiffDataKeys;
import com.intellij.diff.util.Side;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.NioFiles;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.lukashornych.hole.idea.session.NoteReference;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * <i>Send to Hole…</i> in the diff viewer and the Changes view: only a file on the disk is sent — the local side of
 * a side-by-side viewer with its document's lines, the local content of a unified viewer with the mapped lines, the
 * local files of the Changes view —, never a revision. Data contexts are built by hand; the unified cases run on a
 * real viewer, which also pins the platform's line mapping.
 */
public class SendToHoleActionDiffTest extends BasePlatformTestCase {

    /** The local file. */
    private static final String LOCAL_TEXT = "one\ntwo\nthree\nfour\n";
    /** The revision: merged with the local file, line 1 (old) is removed and line 2 (two) added. */
    private static final String REVISION_TEXT = "one\nold\nthree\nfour\n";

    private Path temp;
    private VirtualFile local;
    private VirtualFile other;
    private final List<List<NoteReference>> opened = new CopyOnWriteArrayList<>();
    private final List<String> told = new CopyOnWriteArrayList<>();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        this.temp = Files.createTempDirectory("hole-diff").toRealPath();
        final Path src = Files.createDirectories(this.temp.resolve("demo/src"));
        Files.writeString(src.resolve("Notes.txt"), LOCAL_TEXT);
        Files.writeString(src.resolve("Other.txt"), "other\n");
        this.local = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(src.resolve("Notes.txt"));
        this.other = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(src.resolve("Other.txt"));
        assertNotNull(this.local);
        assertNotNull(this.other);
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

    public void testTheUnifiedViewerMapsMergedLinesToTheLocalFile() {
        final UnifiedDiffViewer viewer = unifiedViewer(true);
        // merged: 0 one, 1 old (removed), 2 two (added), 3 three, 4 four
        assertEquals(0, viewer.transferLineFromOnesideStrict(Side.RIGHT, 0));
        assertTrue("a removed line has no line in the local file", viewer.transferLineFromOnesideStrict(Side.RIGHT, 1) < 0);
        assertEquals(1, viewer.transferLineFromOnesideStrict(Side.RIGHT, 2));
        assertEquals(2, viewer.transferLineFromOnesideStrict(Side.RIGHT, 3));
    }

    public void testTheLocalSideOfASideBySideViewerSendsItsDocumentsLines() {
        // the editor of the local side shows the file's own document: no diff API is involved
        myFixture.configureFromExistingVirtualFile(this.local);
        final Editor editor = myFixture.getEditor();
        select(editor, 1, 2);

        assertSends(context(editor, unifiedViewer(true), null, null), new NoteReference(this.local.getPath(), 2, 3));
    }

    public void testARevisionSideIsDisabledWithTheReason() {
        final DataContext context = context(revisionEditor(), unifiedViewer(true), null, null);

        final Presentation presentation = update(ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, context);
        assertTrue(presentation.isVisible());
        assertFalse(presentation.isEnabled());
        assertEquals(DiffLines.REVISION, presentation.getDescription());
    }

    public void testARevisionSideFromFindActionTellsTheReason() {
        final DataContext context = context(revisionEditor(), unifiedViewer(true), null, null);

        assertTrue(update(ActionPlaces.ACTION_SEARCH, ActionUiKind.SEARCH_POPUP, context).isEnabledAndVisible());
        perform(ActionPlaces.ACTION_SEARCH, context);

        assertEquals(List.of(), this.opened);
        assertEquals(List.of(DiffLines.REVISION), this.told);
    }

    public void testTheContextFileOfARevisionSideIsNeverSent() {
        // a revision built from a file path may name today's file: the document decides, not the context file
        final DataContext context = context(revisionEditor(), unifiedViewer(true), this.local, null);

        assertDisabled(context);
        perform(ActionPlaces.EDITOR_POPUP, context);
        assertEquals(List.of(), this.opened);
        assertEquals(List.of(DiffLines.REVISION), this.told);
    }

    public void testAnEditorWithoutAFileOutsideADiffHasNoEntry() {
        assertHidden(ActionPlaces.EDITOR_POPUP, context(revisionEditor(), null, null, null));
    }

    public void testTheTabMenuOfADiffTabHasNoEntry() {
        final VirtualFile tab = new LightVirtualFile("Diff: Notes.txt", "");
        final DataContext context = context(revisionEditor(), unifiedViewer(true), tab, null);

        assertHidden(ActionPlaces.EDITOR_TAB_POPUP, context);
    }

    public void testTheUnifiedViewerSendsTheMappedLinesOfTheLocalFile() {
        final UnifiedDiffViewer viewer = unifiedViewer(true);
        final Editor editor = viewer.getEditor();
        final DataContext context = context(editor, viewer, null, null);
        final String path = this.local.getPath();

        // unchanged and added lines
        select(editor, 2, 3);
        assertSends(context, new NoteReference(path, 2, 3));
        // a selection that spans the removed line
        select(editor, 0, 2);
        assertSends(context, new NoteReference(path, 1, 2));
        // one that starts in it, one that ends in it
        select(editor, 1, 3);
        assertSends(context, new NoteReference(path, 2, 3));
        select(editor, 0, 1);
        assertSends(context, new NoteReference(path, 1, 1));
        // whole lines: the end at column 0 of the next merged line leaves that line out
        editor.getSelectionModel().setSelection(editor.getDocument().getLineStartOffset(2), editor.getDocument().getLineStartOffset(4));
        assertSends(context, new NoteReference(path, 2, 3));
        // nothing selected: the file
        editor.getSelectionModel().removeSelection();
        assertSends(context, NoteReference.of(path));
    }

    public void testRemovedLinesOnlyAreNotInTheFile() {
        final UnifiedDiffViewer viewer = unifiedViewer(true);
        final DataContext context = context(viewer.getEditor(), viewer, null, null);
        select(viewer.getEditor(), 1, 1);

        // the selection is not read in update
        assertTrue(update(ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, context).isEnabledAndVisible());
        perform(ActionPlaces.EDITOR_POPUP, context);

        assertEquals(List.of(), this.opened);
        assertEquals(List.of(DiffLines.NOT_IN_FILE), this.told);
    }

    public void testAUnifiedViewerOfTwoLocalFilesSendsTheMasterSidesFile() throws Exception {
        final Path basePath = this.temp.resolve("demo/src/Base.txt");
        Files.writeString(basePath, REVISION_TEXT);
        final VirtualFile base = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(basePath);
        assertNotNull(base);
        final DiffContentFactory contents = DiffContentFactory.getInstance();
        final UnifiedDiffViewer viewer = computed(new UnifiedDiffViewer(new TestDiffContext(), new SimpleDiffRequest(
            "Notes", contents.createDocument(getProject(), base), contents.createDocument(getProject(), this.local), "base", "local"
        )));
        final Editor editor = viewer.getEditor();
        final DataContext context = context(editor, viewer, null, null);
        assertEquals("the default master side", Side.RIGHT, viewer.getMasterSide());

        // merged: 0 one, 1 old (only in the other file), 2 two, 3 three, 4 four
        select(editor, 0, 2);
        assertSends(context, new NoteReference(this.local.getPath(), 1, 2));

        // the lines of the other file only: they are not in the master side's file
        select(editor, 1, 1);
        this.opened.clear();
        perform(ActionPlaces.EDITOR_POPUP, context);
        assertEquals(List.of(), this.opened);
        assertEquals(List.of(DiffLines.NOT_IN_FILE), this.told);
    }

    public void testWhileTheDiffIsComputedTheFileIsSentWithoutLines() {
        final UnifiedDiffViewer viewer = unifiedViewer(true);
        final Document document = FileDocumentManager.getInstance().getDocument(this.local);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.insertString(0, "zero\n"));
        try {
            assertTrue("precondition: the differences are being computed", viewer.isStateIsOutOfDate());
            select(viewer.getEditor(), 2, 3);

            assertSends(context(viewer.getEditor(), viewer, null, null), NoteReference.of(this.local.getPath()));
        } finally {
            // never written to the disk: a save races with the deletion of the temporary folder
            FileDocumentManager.getInstance().reloadFromDisk(document);
        }
    }

    public void testADiffEditorIsUpdatedOnABackgroundThread() throws Exception {
        final UnifiedDiffViewer viewer = unifiedViewer(true);
        final DataContext local = context(viewer.getEditor(), viewer, null, null);
        final DataContext revision = context(revisionEditor(), viewer, null, null);

        assertTrue(updateOnPooledThread(local).isEnabledAndVisible());
        final Presentation disabled = updateOnPooledThread(revision);
        assertTrue(disabled.isVisible());
        assertFalse(disabled.isEnabled());
    }

    public void testAUnifiedViewerOfTwoRevisionsIsDisabled() {
        final UnifiedDiffViewer viewer = unifiedViewer(false);

        assertDisabled(context(viewer.getEditor(), viewer, null, null));
    }

    public void testTheChangesViewSendsItsLocalFilesWithoutLines() {
        // a file without a host path is left out
        final VirtualFile memory = new LightVirtualFile("memory.txt", "one\n");
        final DataContext context = context(null, null, null, new VirtualFile[]{this.local, memory, this.other});

        assertTrue(update(ActionPlaces.CHANGES_VIEW_POPUP, ActionUiKind.POPUP, context).isEnabledAndVisible());
        perform(ActionPlaces.CHANGES_VIEW_POPUP, context);
        assertEquals(List.of(List.of(NoteReference.of(this.local.getPath()), NoteReference.of(this.other.getPath()))), this.opened);

        assertHidden(ActionPlaces.CHANGES_VIEW_POPUP, context(null, null, null, new VirtualFile[]{memory}));
    }

    public void testAStaleArrayWithAnInvalidFileYieldsNoEntry() throws Exception {
        // the real Changes tree leaves deleted files out itself (it maps changes to their after-path files that are
        // valid); a stale array that still holds an invalid file is rejected by the platform's data validation
        final VirtualFile deleted = this.other;
        WriteAction.runAndWait(() -> deleted.delete(this));
        final DataContext context = context(null, null, null, new VirtualFile[]{this.local, deleted});

        assertNull(context.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY));
        assertHidden(ActionPlaces.CHANGES_VIEW_POPUP, context);
    }

    public void testTheActionIsInTheDiffAndChangesViewMenus() {
        final ActionManager actions = ActionManager.getInstance();
        for (String group : List.of("Diff.EditorPopupMenu", "ChangesViewPopupMenu")) {
            final AnAction parent = actions.getAction(group);
            assertInstanceOf(parent, DefaultActionGroup.class);
            // the group may still hold the action's stub: compare ids
            assertTrue(group, Arrays.stream(((DefaultActionGroup) parent).getChildActionsOrStubs())
                .map(actions::getId).anyMatch("Hole.SendToHole"::equals));
        }
    }

    /**
     * A unified viewer of the revision text (left) against the local file (right) or, with {@code withLocal} false,
     * against a second text; its differences computed.
     */
    @NotNull
    private UnifiedDiffViewer unifiedViewer(boolean withLocal) {
        final DiffContentFactory contents = DiffContentFactory.getInstance();
        final DocumentContent left = contents.create(getProject(), REVISION_TEXT);
        final DocumentContent right = withLocal ? contents.createDocument(getProject(), this.local) : contents.create(getProject(), LOCAL_TEXT);
        assertNotNull(right);
        return computed(new UnifiedDiffViewer(new TestDiffContext(), new SimpleDiffRequest("Notes", left, right, "base", "local")));
    }

    /**
     * Initialises the viewer and waits until its differences are computed.
     */
    @NotNull
    private UnifiedDiffViewer computed(@NotNull UnifiedDiffViewer viewer) {
        Disposer.register(getTestRootDisposable(), viewer);
        viewer.init();
        viewer.rediff(true);
        PlatformTestUtil.waitWithEventsDispatching("rediff", () -> !viewer.hasPendingRediff() && !viewer.isStateIsOutOfDate(), 10);
        return viewer;
    }

    /**
     * An editor of a revision: its document lives on a light file, as in the platform's diff.
     */
    @NotNull
    private Editor revisionEditor() {
        final Document document = FileDocumentManager.getInstance().getDocument(new LightVirtualFile("Notes.txt", REVISION_TEXT));
        assertNotNull(document);
        final Editor editor = EditorFactory.getInstance().createEditor(document, getProject());
        Disposer.register(getTestRootDisposable(), () -> EditorFactory.getInstance().releaseEditor(editor));
        return editor;
    }

    /**
     * Selects lines {@code first..last} (0-based) of the editor's document, the last one up to its end.
     */
    private static void select(@NotNull Editor editor, int first, int last) {
        final Document document = editor.getDocument();
        editor.getSelectionModel().setSelection(document.getLineStartOffset(first), document.getLineEndOffset(last));
    }

    @NotNull
    private SendToHoleAction action() {
        return new SendToHoleAction(SendSource::resolve, (project, references) -> this.opened.add(references),
            () -> true, (project, text) -> this.told.add(text), project -> null);
    }

    @NotNull
    private DataContext context(
        @Nullable Editor editor, @Nullable FrameDiffTool.DiffViewer viewer, @Nullable VirtualFile file, VirtualFile @Nullable [] files
    ) {
        final Project project = getProject();
        final SimpleDataContext.Builder builder = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project);
        if (editor != null) {
            builder.add(CommonDataKeys.EDITOR, editor).add(CommonDataKeys.HOST_EDITOR, editor);
        }
        if (viewer != null) {
            builder.add(DiffDataKeys.DIFF_VIEWER, viewer);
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

    @NotNull
    private Presentation updateOnPooledThread(@NotNull DataContext context) throws Exception {
        final SendToHoleAction action = action();
        return ApplicationManager.getApplication().executeOnPooledThread(() -> ReadAction.compute(() -> {
            final AnActionEvent event = AnActionEvent.createEvent(
                context, action.getTemplatePresentation().clone(), ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, null
            );
            action.update(event);
            return event.getPresentation();
        })).get(20, TimeUnit.SECONDS);
    }

    private void perform(@NotNull String place, @NotNull DataContext context) {
        final SendToHoleAction action = action();
        action.actionPerformed(AnActionEvent.createEvent(context, action.getTemplatePresentation().clone(), place, ActionUiKind.POPUP, null));
    }

    /**
     * The editor menu shows the entry enabled, and choosing it sends exactly the reference: update and
     * actionPerformed agree.
     */
    private void assertSends(@NotNull DataContext context, @NotNull NoteReference expected) {
        assertTrue(update(ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, context).isEnabledAndVisible());
        this.opened.clear();
        perform(ActionPlaces.EDITOR_POPUP, context);
        assertEquals(List.of(List.of(expected)), this.opened);
        assertEquals(List.of(), this.told);
    }

    private void assertDisabled(@NotNull DataContext context) {
        final Presentation presentation = update(ActionPlaces.EDITOR_POPUP, ActionUiKind.POPUP, context);
        assertTrue(presentation.isVisible());
        assertFalse(presentation.isEnabled());
    }

    private void assertHidden(@NotNull String place, @NotNull DataContext context) {
        assertFalse(place, update(place, ActionUiKind.POPUP, context).isVisible());
    }

    private final class TestDiffContext extends DiffContext {

        @Override
        public Project getProject() {
            return SendToHoleActionDiffTest.this.getProject();
        }

        @Override
        public boolean isWindowFocused() {
            return false;
        }

        @Override
        public boolean isFocusedInWindow() {
            return false;
        }

        @Override
        public void requestFocusInWindow() {
        }
    }
}
