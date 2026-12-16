package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import io.github.lukashornych.hole.idea.session.NoteReference;
import io.github.lukashornych.hole.idea.session.NoteTargets;
import io.github.lukashornych.hole.idea.session.SandboxSessionManager;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * The step both entries end in — <i>Hole: Send Selection to Sandbox…</i> and <i>Send to Hole…</i> —, so neither can
 * skip the limits: too many files or a path too long are refused with a balloon, otherwise the Send to Agent dialog
 * opens with the running agents of the project's Hole tool window, also when that window was never opened (the dialog
 * then says that no agent runs). After a confirmed send the tool window comes to the front with the tab selected.
 */
final class SendToAgent {

    private SendToAgent() {
    }

    /**
     * Opens the dialog for the references. Call on the EDT.
     */
    static void open(@NotNull Project project, @NotNull List<NoteReference> references) {
        if (project.isDisposed() || references.isEmpty()) {
            return;
        }
        final HoleNotifications notifications = new HoleNotifications(project);
        final String refusal = SendToAgentModel.refusal(references);
        if (refusal != null) {
            if (refusal.equals(SendToAgentModel.TOO_MANY)) {
                notifications.sendToHole(refusal, true);
            } else {
                notifications.noteNotSent(refusal);
            }
            return;
        }
        final SandboxSessionManager manager = SandboxSessionManager.getInstance(project);
        final SendToAgentModel model = new SendToAgentModel(
            references, NoteTargets.of(manager.sessions()), manager.selectedSession()
        );
        new SendToAgentDialog(
            project, model,
            (target, message) -> manager.sendNote(target.session(), target.instanceId(), message),
            target -> reveal(project, manager, target),
            notifications::noteNotSent
        ).show();
    }

    private static void reveal(@NotNull Project project, @NotNull SandboxSessionManager manager, @NotNull NoteTargets.Target target) {
        if (project.isDisposed()) {
            return;
        }
        final ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow(HoleToolWindowFactory.ID);
        if (toolWindow == null) {
            manager.reveal(target.session());
        } else {
            toolWindow.activate(() -> manager.reveal(target.session()));
        }
    }
}
