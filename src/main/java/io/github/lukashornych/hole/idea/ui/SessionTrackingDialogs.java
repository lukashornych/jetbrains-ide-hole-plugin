package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.session.TrackingServices;
import io.github.lukashornych.hole.idea.storage.HolePluginSettings;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicReference;

/**
 * The IDE side of {@link TrackingServices}: `hole settings resolve` through the CLI, the consent stored in
 * {@link HolePluginSettings}, the consent dialog, shown from the start's background thread with {@code invokeAndWait}
 * in the default modality (the manager's own UI executor runs in any modality, which is not fit for a modal dialog),
 * and the session popup ({@link SessionPopupQuestion}), which opens at once and fills in when the sessions are listed. A project that is closed meanwhile closes the
 * question.
 */
public final class SessionTrackingDialogs {


    private SessionTrackingDialogs() {
    }

    /**
     * Returns the services of the project's sandbox starts.
     */
    @NotNull
    public static TrackingServices platform(@NotNull Project project) {
        return new TrackingServices(
            TrackingServices.SettingsResolver.CLI,
            HolePluginSettings.getInstance(),
            kind -> askConsent(project, kind),
            (agentSpec, folder) -> SessionPopupQuestion.open(project, agentSpec, folder),
            () -> {
                final HoleCapability capability = HoleExecutable.getInstance().lastCapability();
                return capability != null && capability.supportsResolve();
            }
        );
    }

    @NotNull
    private static TrackingServices.ConsentAnswer askConsent(@NotNull Project project, @NotNull AgentKind kind) {
        final AtomicReference<TrackingServices.ConsentAnswer> answer = new AtomicReference<>(TrackingServices.ConsentAnswer.CLOSED);
        ApplicationManager.getApplication().invokeAndWait(() -> {
            if (project.isDisposed()) {
                return;
            }
            // two starts of the same agent may both have found no answer: the second one takes the first's
            final Boolean stored = HolePluginSettings.getInstance().sessionTracking(kind);
            if (stored != null) {
                answer.set(stored ? TrackingServices.ConsentAnswer.TRACK : TrackingServices.ConsentAnswer.NOT_NOW);
                return;
            }
            final SessionTrackingConsentDialog dialog = new SessionTrackingConsentDialog(project, kind);
            dialog.show();
            answer.set(switch (dialog.getExitCode()) {
                case SessionTrackingConsentDialog.OK_EXIT_CODE -> TrackingServices.ConsentAnswer.TRACK;
                case SessionTrackingConsentDialog.NOT_NOW_EXIT_CODE -> TrackingServices.ConsentAnswer.NOT_NOW;
                default -> TrackingServices.ConsentAnswer.CLOSED;
            });
        }, ModalityState.defaultModalityState());
        return answer.get();
    }
}
