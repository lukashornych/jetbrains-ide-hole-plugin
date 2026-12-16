package io.github.lukashornych.hole.idea.ui.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.io.NioFiles;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.lukashornych.hole.idea.hole.HoleSettingsClient;
import io.github.lukashornych.hole.idea.hole.SettingsEntries;
import io.github.lukashornych.hole.idea.hole.SettingsFileResolver;
import io.github.lukashornych.hole.idea.model.NetworkSetting;
import io.github.lukashornych.hole.idea.process.CliRunner;
import io.github.lukashornych.hole.idea.testutil.FakeHole;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Future;

/**
 * Settings files are changed through their IDE documents.
 */
public class SettingsDocumentsTest extends BasePlatformTestCase {

    private Path temp;
    private Path global;
    private SettingsDocuments documents;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        this.temp = Files.createTempDirectory("hole-documents").toRealPath();
        final FakeHole hole = FakeHole.install(this.temp.resolve("fake"));
        this.global = this.temp.resolve("config/hole/settings.json");
        hole.environment().put("HOLE_SETTINGS_FILE", this.global.toString());
        this.documents = new SettingsDocuments(getProject(), new SettingsFileResolver(
            new HoleSettingsClient(hole.executable().toString(), new CliRunner(hole::environment))
        ), Files.createDirectories(this.temp.resolve("project")));
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            NioFiles.deleteRecursively(this.temp);
        } finally {
            super.tearDown();
        }
    }

    public void testUnsavedEditorChangesAreKept() throws Exception {
        Files.createDirectories(this.global.getParent());
        Files.writeString(this.global, "{}");
        final VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.global);
        assertNotNull(file);
        final Document document = FileDocumentManager.getInstance().getDocument(file);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("{\"container\": {\"memory\": 4}}"));

        assertNull(this.documents.write(file, text -> SettingsEntries.withEntries(text, NetworkSetting.ALLOW, List.of("a.example.com"))));

        final String saved = Files.readString(this.global);
        assertTrue(saved, saved.contains("\"memory\": 4"));
        assertTrue(saved, saved.contains("\"a.example.com\""));
    }

    /**
     * Regression: from IntelliJ IDEA 2026.2 the IDE writes a saved file to disk later, on a background writer, so
     * `hole` (which reads the file on disk) run right after an edit could read the old file. The write ends by setting
     * the file's modification time to the IDE's, so a different time means it has not finished. Large writes of other
     * files just before only make the window wide enough to see reliably; they are written at once.
     */
    public void testEditedFileIsOnDiskWhenTheEditReturns() throws Exception {
        Files.createDirectories(this.global.getParent());
        Files.writeString(this.global, "{}");
        final VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.global);
        assertNotNull(file);
        final List<VirtualFile> others = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            final Path other = Files.writeString(this.temp.resolve("other-" + i + ".txt"), "");
            others.add(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(other));
        }
        final byte[] content = new byte[700 * 1024];
        WriteAction.run(() -> {
            for (VirtualFile other : others) {
                other.setBinaryContent(content);
            }
        });

        try {
            assertNull(this.documents.write(file, text -> Optional.of("{\"changed\": true}")));

            assertEquals("{\"changed\": true}", Files.readString(this.global));
            // the write ends by setting the modification time: nothing of it is left to run
            assertEquals(file.getTimeStamp(), Files.getLastModifiedTime(this.global).toMillis());
        } finally {
            // should any of them be queued after all: a refresh writes it first, before tearDown deletes the files
            others.forEach(other -> other.refresh(false, false));
        }
    }

    /**
     * The edit as the windows call it, off the EDT: the file is on disk when it returns. The race itself is shown by
     * {@link #testEditedFileIsOnDiskWhenTheEditReturns()}; this one passes without the refresh too.
     */
    public void testEditOffTheEdtWritesTheFileBeforeItReturns() throws Exception {
        Files.createDirectories(this.global.getParent());
        Files.writeString(this.global, "{}");
        final Future<Optional<String>> future = ApplicationManager.getApplication().executeOnPooledThread(() -> this.documents.edit(
            HoleSettingsClient.Scope.GLOBAL, false, ModalityState.nonModal(), text -> Optional.of("{\"changed\": true}")));
        assertEquals(Optional.empty(), PlatformTestUtil.waitForFuture(future, 30_000));
        assertEquals("{\"changed\": true}", Files.readString(this.global));
        final VirtualFile file = LocalFileSystem.getInstance().findFileByNioFile(this.global);
        assertNotNull(file);
        assertEquals(file.getTimeStamp(), Files.getLastModifiedTime(this.global).toMillis());
    }

    /**
     * Regression: from IntelliJ IDEA 2026.2 a save whose write to disk fails later (here a read-only file the IDE still
     * takes for writable) was only logged, so the windows reported the change as saved.
     */
    public void testFailedWriteToDiskIsReported() throws Exception {
        final Path directory = Files.createDirectories(this.global.getParent());
        Files.writeString(this.global, "{}");
        assertNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.global));
        Files.setPosixFilePermissions(this.global, PosixFilePermissions.fromString("r--r--r--"));
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            final Future<String> future = ApplicationManager.getApplication().executeOnPooledThread(() -> {
                try {
                    return this.documents.edit(HoleSettingsClient.Scope.GLOBAL, false, ModalityState.nonModal(),
                        text -> Optional.of("{\"changed\": true}")).orElse("saved");
                } catch (RuntimeException e) {
                    // 2025.2 writes at once and reports the failed save itself: a notification, thrown in tests
                    assertTrue(String.valueOf(e.getMessage()), String.valueOf(e.getMessage()).contains("Cannot save"));
                    return "reported by the IDE";
                }
            });
            final String outcome = PlatformTestUtil.waitForFuture(future, 30_000);
            assertTrue(outcome, outcome.equals(this.global + " could not be saved to disk") || outcome.equals("reported by the IDE"));
            assertEquals("{}", Files.readString(this.global));
        } finally {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwxr-xr-x"));
            Files.setPosixFilePermissions(this.global, PosixFilePermissions.fromString("rw-r--r--"));
        }
    }

    public void testRefusedChangeLeavesTheFileAlone() throws Exception {
        Files.createDirectories(this.global.getParent());
        Files.writeString(this.global, "{\"network\": true}");
        final VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(this.global);
        assertNotNull(file);
        final String failure = this.documents.write(file, text -> {
            throw new IllegalArgumentException("refused");
        });
        assertNotNull(failure);
        assertTrue(failure, failure.endsWith("was not changed: refused"));
        assertEquals("{\"network\": true}", Files.readString(this.global));
    }
}
