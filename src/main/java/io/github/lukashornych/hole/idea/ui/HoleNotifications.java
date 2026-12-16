package io.github.lukashornych.hole.idea.ui;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.util.text.StringUtil;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.session.StartFailureNotifier;
import org.jetbrains.annotations.NotNull;

/**
 * Balloon notifications of the plugin (group {@value #GROUP_ID}, registered in `plugin.xml`), and the dialog for an
 * unreadable shell environment.
 */
public final class HoleNotifications implements StartFailureNotifier {

    /** Notification group ID. */
    public static final String GROUP_ID = "Hole";

    private final Project project;

    /**
     * @param project project the notifications belong to
     */
    public HoleNotifications(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void cannotStart(@NotNull HoleCapability capability) {
        final String title = switch (capability.status()) {
            case NOT_FOUND -> "Hole not found";
            case UNSUPPORTED -> "Hole update needed";
            default -> "Hole sandbox not started";
        };
        notify(title, capability.message(), NotificationType.WARNING);
    }

    /**
     * Asks on the EDT whether to retry; a dialog rather than a balloon, because the user is waiting for the start.
     * Non-modal context is enough: every start runs after the New Sandbox dialog has closed.
     */
    @Override
    public void environmentUnavailable(@NotNull String shell, @NotNull String reason, @NotNull Runnable retry) {
        ApplicationManager.getApplication().invokeLater(() -> {
            final boolean again = MessageDialogBuilder.yesNo(
                    "Hole sandbox not started",
                    "Could not read the environment of your shell (" + shell + ": " + reason + "). "
                        + "Variables from your shell profile would be missing in the sandbox."
                )
                .yesText("Retry")
                .noText("Cancel")
                .asWarning()
                .ask(this.project);
            if (again) {
                retry.run();
            }
        }, this.project.getDisposed());
    }

    @Override
    public void spawnFailed(@NotNull String reason) {
        notify("Hole sandbox not started", "The Hole process could not be started: " + reason, NotificationType.ERROR);
    }

    @Override
    public void restartFailed(@NotNull String reason) {
        notify("Hole sandbox could not be restarted",
            "The sandbox has stopped, and the new Hole process could not be started: " + reason, NotificationType.ERROR);
    }

    /**
     * Shows Hole's message in the balloon only; nothing of it is logged, because it can quote a settings value.
     */
    @Override
    public void resolveFailed(@NotNull String agentSpec, @NotNull String project, @NotNull String message, boolean restart) {
        plain(restart ? "Hole sandbox not restarted" : "Hole sandbox not started",
            StringUtil.escapeXmlEntities(SessionTrackingConsent.resolveFailed(agentSpec, project, message, restart)),
            NotificationType.ERROR);
    }

    /**
     * Session tracking needs a newer Hole: offers <i>Don't show again</i> and <i>I have updated</i>.
     *
     * @param dismiss  stores that the notice is not shown again
     * @param recheck  probes Hole again (called on the EDT; must move off it)
     */
    public void olderHole(@NotNull Runnable dismiss, @NotNull Runnable recheck) {
        final Notification notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(SessionTrackingConsent.OLDER_HOLE_TITLE, SessionTrackingConsent.OLDER_HOLE_NOTICE,
                NotificationType.INFORMATION);
        notification.addAction(NotificationAction.createSimpleExpiring("Don't show again", dismiss));
        notification.addAction(NotificationAction.createSimpleExpiring("I have updated", recheck));
        notification.notify(this.project);
    }

    /**
     * The answer to <i>I have updated</i>.
     *
     * @param message what the new probe found
     */
    public void olderHoleRechecked(@NotNull String message) {
        plain(SessionTrackingConsent.OLDER_HOLE_TITLE, StringUtil.escapeXmlEntities(message), NotificationType.INFORMATION);
    }

    /**
     * A settings file from the sandbox header could not be opened or created.
     *
     * @param scope   `global` or `project`
     * @param message Hole's message
     */
    public void settingsFileFailed(@NotNull String scope, @NotNull String message) {
        notify("Hole " + scope + " settings not opened", message.isBlank() ? "Hole gave no reason." : message,
            NotificationType.WARNING);
    }

    /**
     * An image could not be pasted into a sandbox terminal (or the sandbox has no image paste).
     *
     * @param reason why, for the user
     */
    public void imagePasteFailed(@NotNull String reason) {
        plain("Image not pasted", reason, NotificationType.WARNING);
    }

    /**
     * A note to the agent was not typed into its tab; the dialog that would have shown it is gone.
     *
     * @param reason why, for the user
     */
    public void noteNotSent(@NotNull String reason) {
        plain("Note not sent", StringUtil.escapeXmlEntities(reason), NotificationType.WARNING);
    }

    /**
     * <i>Send to Hole…</i> had nothing to send, or what was selected cannot be sent.
     *
     * @param message what to do instead, for the user
     * @param warning a warning (too many files) rather than an information
     */
    public void sendToHole(@NotNull String message, boolean warning) {
        plain("Hole", StringUtil.escapeXmlEntities(message), warning ? NotificationType.WARNING : NotificationType.INFORMATION);
    }

    /**
     * A recent external folder chosen in the location popup does not exist any more; nothing was started.
     */
    public void externalFolderMissing(@NotNull String path) {
        plain("Hole sandbox not started", "The folder " + path + " no longer exists.", NotificationType.ERROR);
    }

    /**
     * The stored project path of a favourite does not exist here; the location popup is shown instead.
     */
    public void favouritePathMissing(@NotNull String path, @NotNull String favourite) {
        plain("Project path not found",
            "The project path '" + path + "' of favourite '" + favourite + "' does not exist; choose where to start.",
            NotificationType.WARNING);
    }

    private void plain(@NotNull String title, @NotNull String message, @NotNull NotificationType type) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(title, message, type)
            .notify(this.project);
    }

    private void notify(@NotNull String title, @NotNull String message, @NotNull NotificationType type) {
        final Notification notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(title, message, type);
        notification.addAction(NotificationAction.createSimpleExpiring(
            "Open Settings",
            () -> ShowSettingsUtil.getInstance().showSettingsDialog(this.project, HoleSettingsConfigurable.class)
        ));
        notification.notify(this.project);
    }
}
