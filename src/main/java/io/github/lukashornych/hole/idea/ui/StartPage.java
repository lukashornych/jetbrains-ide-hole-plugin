package io.github.lukashornych.hole.idea.ui;

import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI;
import com.intellij.ui.JBColor;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.lukashornych.hole.idea.model.Favourite;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Box;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Rectangle;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * The page the tool window shows while no sandbox runs, laid out from an {@link EmptyStateModel}: the status, the
 * buttons <i>New Sandbox…</i> (default style) and <i>Edit Favourites…</i>, and the favourites in a framed list like
 * the favourites popup (a titled separator per group, the agent in grey, <i>More…</i> as its last row, the Shift hint
 * below it). Top-left aligned and scrollable. EDT only.
 */
final class StartPage {

    private final Handler handler;
    private final JPanel column = new JPanel(new VerticalLayout(JBUI.scale(10)));
    private final JScrollPane component;
    @Nullable
    private JButton newSandbox;
    @Nullable
    private JList<Row> favourites;

    /**
     * @param handler what the buttons and rows do
     */
    StartPage(@NotNull Handler handler) {
        this.handler = handler;
        this.column.setOpaque(false);
        final JPanel left = new JPanel(new BorderLayout());
        left.setOpaque(false);
        left.add(this.column, BorderLayout.NORTH);
        final JPanel page = new JPanel(new BorderLayout());
        page.setBorder(JBUI.Borders.empty(12, 16));
        page.add(left, BorderLayout.WEST);
        this.component = ScrollPaneFactory.createScrollPane(page, true);
    }

    /**
     * The scrollable page.
     */
    @NotNull
    JComponent component() {
        return this.component;
    }

    /**
     * The component to focus when the page is shown: <i>New Sandbox…</i>.
     */
    @Nullable
    JComponent focusComponent() {
        return this.newSandbox;
    }

    /**
     * The list of favourites, {@code null} when there are none.
     */
    @Nullable
    JList<Row> favourites() {
        return this.favourites;
    }

    /**
     * Lays the page out anew.
     */
    void show(@NotNull EmptyStateModel model) {
        this.column.removeAll();
        final List<Row> rows = new ArrayList<>();
        String header = null;
        String hint = null;
        String capability = null;
        boolean more = false;
        final JButton newSandbox = new JButton();
        final JButton edit = new JButton();
        for (EmptyStateModel.Line line : model.lines()) {
            switch (line.kind()) {
                case TITLE -> {
                    final JBLabel title = new JBLabel(line.text());
                    title.setForeground(UIUtil.getContextHelpForeground());
                    this.column.add(title);
                }
                case NEW_SANDBOX -> newSandbox.setText(line.text());
                case EDIT_FAVOURITES -> edit.setText(line.text());
                case MORE_AND_EDIT -> {
                    edit.setText(line.text());
                    more = true;
                }
                case HEADER -> header = line.text();
                case FAVOURITE, DISABLED_FAVOURITE -> {
                    rows.add(new Row(header, line.favourite(), line.text(), line.secondary(), line.kind() == EmptyStateModel.Kind.FAVOURITE));
                    header = null;
                }
                case HINT -> hint = line.text();
                case CAPABILITY -> capability = line.text();
                case GAP -> {
                }
            }
        }
        newSandbox.putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, Boolean.TRUE);
        newSandbox.addActionListener(event -> this.handler.newSandbox());
        edit.addActionListener(event -> this.handler.editFavourites());
        final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(newSandbox);
        buttons.add(Box.createHorizontalStrut(JBUI.scale(8)));
        buttons.add(edit);
        this.column.add(buttons);
        this.newSandbox = newSandbox;
        if (more) {
            rows.add(Row.MORE);
        }
        this.favourites = rows.isEmpty() ? null : list(rows);
        if (this.favourites != null) {
            final JPanel box = new JPanel(new BorderLayout());
            box.setBackground(UIUtil.getListBackground());
            box.setBorder(JBUI.Borders.customLine(JBColor.border()));
            box.add(this.favourites, BorderLayout.CENTER);
            if (hint != null) {
                final JBLabel footer = new JBLabel(hint);
                footer.setForeground(UIUtil.getContextHelpForeground());
                footer.setBorder(JBUI.Borders.compound(JBUI.Borders.customLineTop(JBColor.border()), JBUI.Borders.empty(4, 8)));
                box.add(footer, BorderLayout.SOUTH);
            }
            this.column.add(box);
        }
        if (capability != null) {
            final JBLabel reason = new JBLabel(capability);
            reason.setForeground(UIUtil.getContextHelpForeground());
            this.column.add(reason);
        }
        this.column.revalidate();
        this.column.repaint();
    }

    @NotNull
    private JList<Row> list(@NotNull List<Row> rows) {
        final DefaultListModel<Row> model = new DefaultListModel<>();
        rows.forEach(model::addElement);
        final JBList<Row> list = new JBList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new RowRenderer());
        list.setVisibleRowCount(rows.size());
        // rows are chosen on release: Shift must still be held then
        final MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent event) {
                if (!SwingUtilities.isLeftMouseButton(event)) {
                    return;
                }
                final int index = rowAt(list, event);
                if (index >= 0) {
                    choose(list, index, event.isShiftDown());
                }
            }

            @Override
            public void mouseMoved(MouseEvent event) {
                // the selection follows the pointer, as in a popup
                final int index = rowAt(list, event);
                if (index >= 0) {
                    list.setSelectedIndex(index);
                } else {
                    list.clearSelection();
                }
            }

            @Override
            public void mouseExited(MouseEvent event) {
                if (!list.hasFocus()) {
                    list.clearSelection();
                }
            }
        };
        list.addMouseListener(mouse);
        list.addMouseMotionListener(mouse);
        list.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.VK_ENTER && list.getSelectedIndex() >= 0) {
                    event.consume();
                    choose(list, list.getSelectedIndex(), event.isShiftDown());
                }
            }
        });
        return list;
    }

    private void choose(@NotNull JList<Row> list, int index, boolean debug) {
        final Row row = list.getModel().getElementAt(index);
        if (row.more()) {
            final Rectangle bounds = list.getCellBounds(index, index);
            this.handler.more(list, bounds);
        } else if (row.enabled() && row.favourite() != null) {
            this.handler.start(row.favourite(), debug);
        }
    }

    private static int rowAt(@NotNull JList<Row> list, @NotNull MouseEvent event) {
        final int index = list.locationToIndex(event.getPoint());
        final Rectangle bounds = index < 0 ? null : list.getCellBounds(index, index);
        return bounds != null && bounds.contains(event.getPoint()) ? index : -1;
    }

    /**
     * What the page's buttons and rows do.
     */
    interface Handler {

        /** <i>New Sandbox…</i>. */
        void newSandbox();

        /** <i>Edit Favourites…</i>. */
        void editFavourites();

        /**
         * <i>More…</i>: the favourites popup.
         *
         * @param list   the list of favourites
         * @param bounds the bounds of the <i>More…</i> row in the list
         */
        void more(@NotNull JComponent list, @NotNull Rectangle bounds);

        /**
         * A favourite was chosen.
         *
         * @param debug Shift was held: Debug Shell instead of the agent
         */
        void start(@NotNull Favourite favourite, boolean debug);
    }

    /**
     * A row of the favourites list.
     *
     * @param header    the title of the group the row starts, {@code null} inside a group; empty for a plain line
     * @param favourite the favourite, {@code null} for <i>More…</i>
     * @param text      the name
     * @param secondary the agent, in grey
     * @param enabled   whether Hole can start it
     */
    record Row(@Nullable String header, @Nullable Favourite favourite, @NotNull String text, @NotNull String secondary, boolean enabled) {

        static final Row MORE = new Row("", null, "More…", "", true);

        boolean more() {
            return this.favourite == null;
        }
    }

    private static final class RowRenderer implements ListCellRenderer<Row> {

        @Override
        public Component getListCellRendererComponent(JList<? extends Row> list, Row row, int index, boolean selected, boolean focused) {
            final SimpleColoredComponent label = new SimpleColoredComponent();
            label.setBorder(JBUI.Borders.empty(3, 8));
            label.setOpaque(true);
            label.setBackground(JBUI.CurrentTheme.List.background(selected, list.hasFocus()));
            label.setForeground(JBUI.CurrentTheme.List.foreground(selected, list.hasFocus()));
            label.append(row.text(), row.enabled() ? SimpleTextAttributes.REGULAR_ATTRIBUTES : SimpleTextAttributes.GRAYED_ATTRIBUTES);
            if (!row.secondary().isEmpty()) {
                label.append("  " + row.secondary(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            }
            final JPanel cell = new JPanel(new BorderLayout());
            cell.setBackground(list.getBackground());
            if (row.header() != null) {
                final JComponent separator = row.header().isEmpty() ? new JSeparator() : new TitledSeparator(row.header());
                separator.setBorder(JBUI.Borders.empty(index == 0 ? 2 : 4, 8, 0, 8));
                cell.add(separator, BorderLayout.NORTH);
            }
            cell.add(label, BorderLayout.CENTER);
            return cell;
        }
    }
}
