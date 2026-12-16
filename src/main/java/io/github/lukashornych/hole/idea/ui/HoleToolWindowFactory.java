package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.openapi.wm.ex.ToolWindowEx;
import com.intellij.openapi.wm.impl.content.ToolWindowContentUi;
import com.intellij.util.ui.StatusText;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.process.ShellEnvironment;
import io.github.lukashornych.hole.idea.session.SandboxSessionManager;
import io.github.lukashornych.hole.idea.storage.HolePluginSettings;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Creates the bottom <b>Hole</b> tool window, in which each tab is one running sandbox. The tab strip ends with
 * {@code +}, which opens the popup with <i>New Sandbox…</i> and the favourites; without tabs the window shows a
 * start page with <i>New Sandbox…</i>, <i>Edit Favourites…</i> and the favourites ({@link HoleEmptyState}). On Windows
 * it only shows that Hole is not supported.
 *
 * <p>The window opts in to the platform's tab drag and drop, which also offers <i>Split Right / Split Down</i>:
 * sandbox tabs can be shown side by side in panes ({@link HoleToolWindowView}).</p>
 */
public final class HoleToolWindowFactory implements ToolWindowFactory, DumbAware {

    /** Tool window ID from `plugin.xml`. */
    public static final String ID = "Hole";

    private static final Logger LOG = Logger.getInstance(HoleToolWindowFactory.class);
    /** The notice that session tracking needs a newer Hole was shown in this IDE run (in any project). */
    private static final AtomicBoolean OLDER_HOLE_NOTICE_SHOWN = new AtomicBoolean();

    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        final StatusText emptyText = toolWindow instanceof ToolWindowEx toolWindowEx ? toolWindowEx.getEmptyText() : null;
        if (!supportedOs()) {
            if (emptyText != null) {
                emptyText.setText("Hole is supported on macOS and Linux");
            }
            return;
        }
        final SandboxSessionManager manager = SandboxSessionManager.getInstance(project);
        final HoleToolWindowView view = new HoleToolWindowView(project, toolWindow, manager);
        allowTabSplitting(toolWindow);
        if (toolWindow instanceof ToolWindowEx toolWindowEx) {
            toolWindowEx.setTabActions(new FavouritesPopupAction());
        }
        if (emptyText != null) {
            keepShownWhenEmpty(emptyText);
        }
        final HoleEmptyState emptyState = new HoleEmptyState(project, toolWindow);
        emptyState.render();
        view.attachStartPage(emptyState.component(), emptyState::focusComponent);
        manager.attachView(view);
        // tell the user early when Hole is missing or too old; starts are gated again by every start
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            // read the shell environment first, so the probe and the first CLI calls look up `hole` on its PATH
            ShellEnvironment.getInstance().latest();
            final HoleCapability capability = HoleExecutable.getInstance().probe();
            if (capability.status() == HoleCapability.Status.UNSUPPORTED && !project.isDisposed()) {
                new HoleNotifications(project).cannotStart(capability);
            }
            showOlderHoleNotice(project, capability);
            // favourites are greyed out when Hole cannot start
            ApplicationManager.getApplication().invokeLater(emptyState::render);
        });
    }

    /**
     * Keeps the window open when its last tab is closed. The platform hides a window that can close its contents
     * once its root manager runs empty, unless its empty text differs from the default one; the start page comes back
     * only a moment later, so the empty text says what the page says.
     */
    static void keepShownWhenEmpty(@NotNull StatusText emptyText) {
        emptyText.setText(EmptyStateModel.TITLE);
    }

    /**
     * Returns whether Hole can run here: macOS and Linux, not Windows. The tool window, the context action and
     * <i>Send to Hole…</i> ask this one check.
     */
    public static boolean supportedOs() {
        return !SystemInfo.isWindows;
    }

    /**
     * Tells once per IDE run that session tracking needs a newer Hole, unless the user chose <i>Don't show again</i>.
     * <i>I have updated</i> probes Hole again; the probe cache is keyed by the executable's modification time, so a
     * `hole update` is seen.
     */
    private static void showOlderHoleNotice(@NotNull Project project, @NotNull HoleCapability capability) {
        final HolePluginSettings settings = HolePluginSettings.getInstance();
        if (project.isDisposed()
            || !SessionTrackingConsent.shouldShowOlderHoleNotice(capability, settings.isOlderHoleNoticeDismissed(), OLDER_HOLE_NOTICE_SHOWN.get())
            || !OLDER_HOLE_NOTICE_SHOWN.compareAndSet(false, true)) {
            return;
        }
        final HoleNotifications notifications = new HoleNotifications(project);
        notifications.olderHole(
            () -> settings.setOlderHoleNoticeDismissed(true),
            () -> ApplicationManager.getApplication().executeOnPooledThread(() -> {
                final HoleCapability probed = HoleExecutable.getInstance().probe();
                if (!project.isDisposed()) {
                    notifications.olderHoleRechecked(SessionTrackingConsent.recheckResult(probed));
                }
            })
        );
    }

    /**
     * Lets the user split the window into panes. No stable API covers every supported IDE, so this is a known
     * exception to the "no deprecated or experimental API" rule: 2025.2 and 2025.3 enable splitting through the
     * {@code ALLOW_DND_FOR_TABS} client property (deprecated from 2025.3), 2026.1+ only through
     * {@code ToolWindow.setTabsSplittingAllowed(boolean)} ({@code @ApiStatus.Experimental}), which does not exist in
     * 2025.2 and is therefore called reflectively. Replace both with the stable API once there is one and
     * {@code sinceBuild} reaches it.
     */
    @ApiStatus.Experimental
    static void allowTabSplitting(@NotNull ToolWindow toolWindow) {
        toolWindow.getComponent().putClientProperty(ToolWindowContentUi.ALLOW_DND_FOR_TABS, Boolean.TRUE);
        try {
            ToolWindow.class.getMethod("setTabsSplittingAllowed", boolean.class).invoke(toolWindow, true);
        } catch (NoSuchMethodException e) {
            // IDE older than 2026.1: the client property is enough
        } catch (ReflectiveOperationException e) {
            LOG.warn("Cannot allow splitting of the Hole tool window", e);
        }
    }
}
