package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.util.Disposer;
import io.github.lukashornych.hole.idea.hole.MetadataPoller;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import io.github.lukashornych.hole.idea.session.ClipboardSink;
import io.github.lukashornych.hole.idea.session.HoleTerminalRunner;
import io.github.lukashornych.hole.idea.session.MetadataSource;
import io.github.lukashornych.hole.idea.session.NoteOutcome;
import io.github.lukashornych.hole.idea.session.NoteReference;
import io.github.lukashornych.hole.idea.session.NoteTargets;
import io.github.lukashornych.hole.idea.session.NoteText;
import io.github.lukashornych.hole.idea.session.PasteDirectory;
import io.github.lukashornych.hole.idea.session.ProcessSignaller;
import io.github.lukashornych.hole.idea.session.SandboxSession;
import io.github.lukashornych.hole.idea.session.SessionServices;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SendToAgentModelTest {

    private static final NoteReference LINES = new NoteReference("/home/user/demo/src/Main.java", 3, 7);
    private final NoteTargets.Target demo = target("aaaaaa", "/home/user/demo");
    private final NoteTargets.Target other = target("bbbbbb", "/home/user/other");

    @Test
    void oneSelectionIsAReferenceToTheseLines() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo), null);

        assertEquals("Reference", model.referenceLabel());
        assertFalse(model.multiline());
        assertEquals("@src/Main.java:3-7", model.referenceText());
        assertEquals("Optional: what the agent should do with these lines", model.placeholder());
        assertNull(model.noAgentMessage());
        assertTrue(model.canSend());
    }

    @Test
    void severalFilesAreReferencesToTheseFiles() {
        final SendToAgentModel model = new SendToAgentModel(
            List.of(NoteReference.of("/home/user/demo/a.md"), NoteReference.of("/home/user/demo/docs/")), List.of(this.demo), null
        );

        assertEquals("References", model.referenceLabel());
        assertTrue(model.multiline());
        assertEquals("@a.md\n@docs/", model.referenceText());
        assertEquals("Optional: what the agent should do with these files", model.placeholder());
    }

    @Test
    void theReferenceFollowsTheChosenSandbox() {
        final SandboxSession selected = this.other.session();
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo, this.other), selected);
        assertSame(this.other, model.chosen(), "the selected tab is preselected");
        assertEquals("@/home/user/demo/src/Main.java:3-7", model.referenceText(), "outside that project: absolute");

        model.choose(this.demo);

        assertEquals("@src/Main.java:3-7", model.referenceText());
        final SendToAgentModel.Send send = model.send("Why?  \n");
        assertNotNull(send);
        assertSame(this.demo, send.target());
        assertEquals("@src/Main.java:3-7\nWhy?", send.message());
    }

    @Test
    void withoutARunningAgentNothingCanBeSent() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(), null);

        assertEquals("No agent is running in the Hole tool window. Start one to send a note.", model.noAgentMessage());
        assertNull(model.chosen());
        assertFalse(model.canSend());
        assertNull(model.send("x"));
        assertEquals("@/home/user/demo/src/Main.java:3-7", model.referenceText());
    }

    @Test
    void aConfirmedSendClosesTheDialogAndASecondPressSendsNothing() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo), null);
        final SendToAgentModel.Send send = model.send("");

        assertNotNull(send);
        assertEquals("@src/Main.java:3-7", send.message(), "an empty note sends only the reference");
        assertFalse(model.canSend(), "pending");
        assertNull(model.send(""), "a held shortcut does not send twice");
        assertEquals(SendToAgentModel.Reaction.Kind.CLOSE, model.answered(send, NoteOutcome.SENT).kind());
        assertFalse(model.canSend());
        assertNull(model.send(""));
    }

    @Test
    void aRefusalStaysInTheDialogWithTheNote() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo), null);

        final SendToAgentModel.Reaction notReady = model.answered(model.send("x"), NoteOutcome.NOT_READY);
        assertEquals(new SendToAgentModel.Reaction(SendToAgentModel.Reaction.Kind.ERROR, "The agent in aaaaaa is not ready for input."), notReady);
        assertTrue(model.canSend(), "the user may send again");

        final SendToAgentModel.Reaction gone = model.answered(model.send("x"), NoteOutcome.NOT_RUNNING);
        assertEquals(new SendToAgentModel.Reaction(SendToAgentModel.Reaction.Kind.ERROR, "The sandbox aaaaaa is no longer running."), gone);

        final SendToAgentModel.Reaction failed = model.answered(model.send("x"), NoteOutcome.FAILED);
        assertEquals("The sandbox aaaaaa is no longer running.", failed.text(), "the pty refused the write");
    }

    @Test
    void anUnconfirmedSendWarnsAndALateConfirmationStillCloses() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo), null);
        final SendToAgentModel.Send send = model.send("x");

        final SendToAgentModel.Reaction warning = model.timedOut(send);

        assertEquals(SendToAgentModel.Reaction.Kind.WARNING, warning.kind());
        assertTrue(warning.text().startsWith("Note not confirmed"), warning.text());
        assertTrue(model.canSend(), "Send is enabled again");
        assertEquals(SendToAgentModel.Reaction.Kind.CLOSE, model.answered(send, NoteOutcome.SENT).kind(), "the note did arrive");
    }

    @Test
    void anAnsweredSendDoesNotTimeOut() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo), null);
        final SendToAgentModel.Send send = model.send("x");
        model.answered(send, NoteOutcome.NOT_READY);

        assertEquals(SendToAgentModel.Reaction.NONE, model.timedOut(send));
    }

    @Test
    void aStaleFailureDoesNotDisturbANewerSend() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo), null);
        final SendToAgentModel.Send first = model.send("x");
        model.timedOut(first);
        final SendToAgentModel.Send second = model.send("x");

        assertEquals(SendToAgentModel.Reaction.NONE, model.answered(first, NoteOutcome.FAILED));
        assertEquals(SendToAgentModel.Reaction.NONE, model.timedOut(first));
        assertFalse(model.canSend(), "the second one is still pending");
        assertEquals(SendToAgentModel.Reaction.Kind.CLOSE, model.answered(second, NoteOutcome.SENT).kind());
    }

    @Test
    void aFailureAfterTheDialogWasClosedIsABalloon() {
        final SendToAgentModel model = new SendToAgentModel(List.of(LINES), List.of(this.demo), null);
        final SendToAgentModel.Send send = model.send("x");
        model.closed();

        assertEquals(new SendToAgentModel.Reaction(SendToAgentModel.Reaction.Kind.BALLOON, "The sandbox aaaaaa is no longer running."),
            model.answered(send, NoteOutcome.FAILED));
        assertEquals(SendToAgentModel.Reaction.NONE, model.answered(send, NoteOutcome.SENT), "nothing to close");
    }

    @Test
    void referencesBeyondTheLimitsAreRefusedBeforeTheDialog() {
        assertNull(SendToAgentModel.refusal(List.of(LINES)));
        assertNull(SendToAgentModel.refusal(Collections.nCopies(NoteText.REFERENCES_MAX, NoteReference.of("/a"))));
        assertEquals("Too many files to send at once: select at most 100 files and folders, with paths of at most 8 KiB together.",
            SendToAgentModel.refusal(Collections.nCopies(NoteText.REFERENCES_MAX + 1, NoteReference.of("/a"))));
        assertEquals("The reference of the note is not valid.",
            SendToAgentModel.refusal(List.of(NoteReference.of("/" + "a".repeat(NoteText.PATH_MAX_BYTES)))));
    }

    @Test
    void theNoteIsCutAtTheLimitWithoutSplittingASurrogatePair() {
        assertEquals("abc", SendToAgentModel.insertable("abc", 3));
        assertEquals("ab", SendToAgentModel.insertable("abc", 2));
        assertEquals("", SendToAgentModel.insertable("abc", 0));
        // an astral character takes two of the 8,192 units
        assertEquals("a", SendToAgentModel.insertable("a😀", 2));
        assertEquals("a😀", SendToAgentModel.insertable("a😀", 3));
    }

    @NotNull
    private static NoteTargets.Target target(@NotNull String instanceId, @NotNull String directory) {
        final SandboxSession session = new SandboxSession(
            new SandboxSession.Launch(SandboxConfig.defaults(), false, Path.of("/usr/local/bin/hole"), Path.of(directory),
                Path.of(directory), Map.of()),
            instanceId,
            new SessionServices(new HoleTerminalRunner(), ProcessSignaller.PROCESS_GROUP, new MetadataSource() {
                @Override
                public @NotNull Disposable subscribe(@NotNull String id, @NotNull MetadataPoller.Listener listener) {
                    return Disposer.newDisposable();
                }

                @Override
                public void refreshNow() {
                }
            }, () -> instanceId, Clock.systemUTC(), Runnable::run, PasteDirectory.disabled(), ClipboardSink.NONE),
            new SandboxSession.Listener() {
                @Override
                public void sessionChanged(@NotNull SandboxSession changed) {
                }

                @Override
                public void processRestarted(@NotNull SandboxSession changed) {
                }
            }
        );
        return new NoteTargets.Target(session, instanceId, "claude · " + instanceId + " — demo", directory);
    }
}
