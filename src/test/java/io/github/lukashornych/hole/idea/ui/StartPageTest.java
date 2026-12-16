package io.github.lukashornych.hole.idea.ui;

import com.intellij.ui.TitledSeparator;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.model.Favourite;
import io.github.lukashornych.hole.idea.model.FavouriteScope;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StartPageTest {

    private static final Favourite TESTS = new Favourite("acme tests", FavouriteScope.PROJECT,
        SandboxConfig.defaults().withProfile("research"));
    private static final Favourite CLAUDE = new Favourite("Claude here", FavouriteScope.GLOBAL, SandboxConfig.defaults());

    private final List<String> calls = new ArrayList<>();
    private final StartPage page = new StartPage(new StartPage.Handler() {
        @Override
        public void newSandbox() {
            StartPageTest.this.calls.add("new");
        }

        @Override
        public void editFavourites() {
            StartPageTest.this.calls.add("edit");
        }

        @Override
        public void more(@NotNull JComponent list, @NotNull Rectangle bounds) {
            StartPageTest.this.calls.add("more");
        }

        @Override
        public void start(@NotNull Favourite favourite, boolean debug) {
            StartPageTest.this.calls.add((debug ? "debug " : "agent ") + favourite.name());
        }
    });

    @Test
    void newSandboxIsTheFocusedDefaultButtonNextToEditFavourites() {
        this.page.show(EmptyStateModel.of(List.of(), null));

        assertEquals(List.of("New Sandbox…", "Edit Favourites…"), buttons());
        assertEquals("New Sandbox…", ((AbstractButton) this.page.focusComponent()).getText());
        assertNull(this.page.favourites(), "no list without favourites");
        click("New Sandbox…");
        click("Edit Favourites…");
        assertEquals(List.of("new", "edit"), this.calls);
    }

    @Test
    void favouritesAreListedPerGroupWithMoreAsTheLastRow() {
        final List<Favourite> many = new ArrayList<>(List.of(TESTS));
        for (int i = 0; i < 5; i++) {
            many.add(new Favourite("global " + i, FavouriteScope.GLOBAL, SandboxConfig.defaults()));
        }
        this.page.show(EmptyStateModel.of(many, null));

        final JList<StartPage.Row> list = list();
        assertEquals(List.of(
            "This project|acme tests|claude:research",
            "All projects|global 0|claude",
            "-|global 1|claude",
            "-|global 2|claude",
            "-|global 3|claude",
            "|More…|"
        ), rows(list));
        assertTrue(labels().contains("Shift+click starts in Debug Shell"));
        assertEquals(List.of("New Sandbox…", "Edit Favourites…"), buttons(), "More… is a row, not a button");
    }

    @Test
    void clickStartsInAgentModeShiftClickInDebugShellAndMoreOpensThePopup() {
        final List<Favourite> many = new ArrayList<>(List.of(TESTS, CLAUDE));
        for (int i = 0; i < 4; i++) {
            many.add(new Favourite("global " + i, FavouriteScope.GLOBAL, SandboxConfig.defaults()));
        }
        this.page.show(EmptyStateModel.of(many, null));
        final JList<StartPage.Row> list = list();
        list.setSize(list.getPreferredSize());

        release(list, 0, 0);
        release(list, 1, InputEvent.SHIFT_DOWN_MASK);
        release(list, list.getModel().getSize() - 1, 0);

        assertEquals(List.of("agent acme tests", "debug Claude here", "more"), this.calls);
    }

    @Test
    void favouritesAreNotStartedWhenHoleCannotStart() {
        final HoleCapability missing = new HoleCapability(HoleCapability.Status.NOT_FOUND, null, "Hole was not found");
        this.page.show(EmptyStateModel.of(List.of(TESTS), missing));
        final JList<StartPage.Row> list = list();
        list.setSize(list.getPreferredSize());

        release(list, 0, 0);

        assertEquals(List.of(), this.calls);
        assertTrue(labels().contains("Hole was not found"));
        assertTrue(!labels().contains("Shift+click starts in Debug Shell"), "no hint when nothing can start");
    }

    @Test
    void groupHeadersAreTitledSeparators() {
        this.page.show(EmptyStateModel.of(List.of(TESTS, CLAUDE), null));
        final JList<StartPage.Row> list = list();
        final Component cell = list.getCellRenderer().getListCellRendererComponent(list, list.getModel().getElementAt(1), 1, false, false);

        assertTrue(all(cell).stream().anyMatch(c -> c instanceof TitledSeparator));
    }

    @NotNull
    private JList<StartPage.Row> list() {
        final JList<StartPage.Row> list = this.page.favourites();
        assertNotNull(list);
        return list;
    }

    private static List<String> rows(@NotNull JList<StartPage.Row> list) {
        final List<String> rows = new ArrayList<>();
        for (int i = 0; i < list.getModel().getSize(); i++) {
            final StartPage.Row row = list.getModel().getElementAt(i);
            rows.add((row.header() == null ? "-" : row.header()) + "|" + row.text() + "|" + row.secondary());
        }
        return rows;
    }

    private static void release(@NotNull JList<StartPage.Row> list, int index, int modifiers) {
        final Rectangle bounds = list.getCellBounds(index, index);
        final MouseEvent event = new MouseEvent(list, MouseEvent.MOUSE_RELEASED, 0L, modifiers | InputEvent.BUTTON1_DOWN_MASK,
            bounds.x + 2, bounds.y + bounds.height / 2, 1, false, MouseEvent.BUTTON1);
        for (var listener : list.getMouseListeners()) {
            listener.mouseReleased(event);
        }
    }

    private void click(@NotNull String text) {
        all(this.page.component()).stream()
            .filter(c -> c instanceof AbstractButton button && text.equals(button.getText()))
            .map(AbstractButton.class::cast)
            .findFirst().orElseThrow().doClick();
    }

    private List<String> buttons() {
        return all(this.page.component()).stream().filter(AbstractButton.class::isInstance).map(c -> ((AbstractButton) c).getText()).toList();
    }

    private List<String> labels() {
        return all(this.page.component()).stream().filter(JLabel.class::isInstance).map(c -> ((JLabel) c).getText()).toList();
    }

    private static List<Component> all(@NotNull Component root) {
        final List<Component> result = new ArrayList<>();
        result.add(root);
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                result.addAll(all(child));
            }
        }
        return result;
    }
}
