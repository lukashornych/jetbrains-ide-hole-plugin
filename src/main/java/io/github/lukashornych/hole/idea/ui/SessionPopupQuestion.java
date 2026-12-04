package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.JBPopupListener;
import com.intellij.openapi.ui.popup.LightweightWindowEvent;
import com.intellij.openapi.ui.popup.ListPopup;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.awt.RelativePoint;
import io.github.lukashornych.hole.idea.agent.AgentSessionSummary;
import io.github.lukashornych.hole.idea.session.TrackingServices;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.SwingConstants;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The session question as a list popup at the mouse pointer. It opens at once with <i>New Session</i> and
 * <i>Loading sessions…</i>; when the start has listed the sessions, the popup is replaced by one with the sessions at
 * the same place (a list popup's items are fixed, and only the public popup API is used). Choosing answers at once;
 * Esc, a click outside or the project closing answers <i>Cancel</i>; {@link #dismiss()} closes it without an
 * answer. Popups are touched only on the EDT; the start's background thread calls the methods.
 */
final class SessionPopupQuestion implements TrackingServices.SessionQuestion {

    /** Ad text of the popup. */
    static final String CANCEL_HINT = "Esc starts nothing";

    private final Project project;
    private final String title;
    private final CompletableFuture<TrackingServices.Choice> answer = new CompletableFuture<>();
    /** Closed by the start, not by the user: its close is no answer. */
    private final AtomicBoolean dismissed = new AtomicBoolean();
    /** The popup shown now. EDT only. */
    private ListPopup popup;
    /** The current popup is closed to be replaced: its close is no answer. EDT only. */
    private boolean replacing;

    private SessionPopupQuestion(@NotNull Project project, @NotNull String title) {
        this.project = project;
        this.title = title;
    }

    /**
     * Opens the question (on the EDT, later) and returns it at once.
     */
    @NotNull
    static SessionPopupQuestion open(@NotNull Project project, @NotNull String agentSpec, @NotNull String folder) {
        final SessionPopupQuestion question = new SessionPopupQuestion(project, "Start '" + agentSpec + "' in '" + folder + "'");
        question.onEdt(() -> question.show(new SessionPopupStep(question.title, question.answer), null));
        return question;
    }

    @Override
    public void offer(@NotNull List<AgentSessionSummary> sessions, @NotNull Set<String> openElsewhere) {
        final List<AgentSessionListModel.Row> rows =
            AgentSessionListModel.rows(sessions, openElsewhere, Clock.systemUTC().instant(), ZoneId.systemDefault());
        onEdt(() -> {
            final Point at = this.popup != null && this.popup.isVisible() ? this.popup.getLocationOnScreen() : null;
            closeCurrent(true);
            show(new SessionPopupStep(this.title, rows, this.answer), at);
        });
    }

    @Override
    public void dismiss() {
        if (this.dismissed.compareAndSet(false, true)) {
            ApplicationManager.getApplication().invokeLater(() -> closeCurrent(true), ModalityState.any());
        }
    }

    @Nullable
    @Override
    public TrackingServices.Choice answered() {
        return this.answer.getNow(null);
    }

    @NotNull
    @Override
    public TrackingServices.Choice await() {
        try {
            return this.answer.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return TrackingServices.Choice.cancel();
        } catch (ExecutionException e) {
            return TrackingServices.Choice.cancel();
        }
    }

    /**
     * Runs on the EDT unless the question is answered or dismissed; a failure answers <i>Cancel</i>, so the start never
     * waits for a popup that is not there.
     */
    private void onEdt(@NotNull Runnable action) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (this.answer.isDone() || this.dismissed.get()) {
                return;
            }
            if (this.project.isDisposed()) {
                this.answer.complete(TrackingServices.Choice.cancel());
                return;
            }
            try {
                action.run();
            } catch (RuntimeException e) {
                this.answer.complete(TrackingServices.Choice.cancel());
                throw e;
            }
        }, ModalityState.defaultModalityState());
    }

    /**
     * Shows a popup, at {@code at} (the place of the one it replaces) or at the mouse pointer like the favourites and
     * location popups the start came from.
     */
    private void show(@NotNull SessionPopupStep step, @Nullable Point at) {
        final ListPopup next = JBPopupFactory.getInstance().createListPopup(step);
        next.setAdText(CANCEL_HINT, SwingConstants.LEFT);
        next.addListener(new JBPopupListener() {
            @Override
            public void onClosed(@NotNull LightweightWindowEvent event) {
                if (!SessionPopupQuestion.this.replacing && !SessionPopupQuestion.this.dismissed.get()) {
                    SessionPopupQuestion.this.answer.complete(TrackingServices.Choice.cancel());
                }
            }
        });
        Disposer.register(this.project, next);
        this.popup = next;
        final PointerInfo pointer = MouseInfo.getPointerInfo();
        if (at != null) {
            next.show(RelativePoint.fromScreen(at));
        } else if (pointer != null) {
            next.show(RelativePoint.fromScreen(pointer.getLocation()));
        } else {
            next.showCenteredInCurrentWindow(this.project);
        }
    }

    /**
     * Closes the current popup. EDT only.
     *
     * @param silently the close is no answer
     */
    private void closeCurrent(boolean silently) {
        final ListPopup current = this.popup;
        this.popup = null;
        if (current == null || current.isDisposed()) {
            return;
        }
        this.replacing = silently;
        try {
            current.cancel();
        } finally {
            this.replacing = false;
        }
    }
}
