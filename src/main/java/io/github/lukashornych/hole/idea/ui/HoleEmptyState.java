package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.ui.awt.RelativePoint;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.model.Favourite;
import io.github.lukashornych.hole.idea.storage.FavouritesListener;
import io.github.lukashornych.hole.idea.storage.GlobalFavouritesService;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.awt.Point;
import java.awt.Rectangle;

/**
 * The tool window's start page while no sandbox runs ({@link StartPage} of the {@link EmptyStateModel}): <i>New
 * Sandbox…</i>, <i>Edit Favourites…</i> and up to five favourites (a click starts one in agent mode, a Shift+click
 * in Debug Shell), <i>More…</i> when there are more. Re-rendered when favourites are saved and after the Hole probe.
 * EDT only.
 */
final class HoleEmptyState {

    private final Project project;
    private final ToolWindow toolWindow;
    private final StartPage page;

    /**
     * @param project    the IDE project
     * @param toolWindow the Hole tool window; its disposal ends the favourites subscription
     */
    HoleEmptyState(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        this.project = project;
        this.toolWindow = toolWindow;
        this.page = new StartPage(new StartPage.Handler() {
            @Override
            public void newSandbox() {
                NewSandboxAction.showDialog(project);
            }

            @Override
            public void editFavourites() {
                new EditFavouritesDialog(project, null).show();
            }

            @Override
            public void more(@NotNull JComponent list, @NotNull Rectangle bounds) {
                FavouritesPopupAction.show(project, popup -> popup.show(new RelativePoint(list, new Point(bounds.x, bounds.y + bounds.height))));
            }

            @Override
            public void start(@NotNull Favourite favourite, boolean debug) {
                FavouriteStarter.start(project, favourite, debug, popup -> {
                    if (toolWindow.getComponent().isShowing()) {
                        popup.showInCenterOf(toolWindow.getComponent());
                    } else {
                        popup.showInFocusCenter();
                    }
                });
            }
        });
        ApplicationManager.getApplication().getMessageBus().connect(toolWindow.getDisposable())
            .subscribe(FavouritesListener.TOPIC, (FavouritesListener) () -> ApplicationManager.getApplication().invokeLater(this::render));
    }

    /**
     * The page.
     */
    @NotNull
    JComponent component() {
        return this.page.component();
    }

    /**
     * The component to focus when the page is shown.
     */
    @Nullable
    JComponent focusComponent() {
        return this.page.focusComponent();
    }

    /**
     * Shows the current favourites and the last known Hole capability.
     */
    void render() {
        if (this.project.isDisposed() || this.toolWindow.isDisposed()) {
            return;
        }
        this.page.show(EmptyStateModel.of(GlobalFavouritesService.all(this.project), HoleExecutable.getInstance().lastCapability()));
    }
}
