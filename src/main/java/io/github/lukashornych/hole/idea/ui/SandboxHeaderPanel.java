package io.github.lukashornych.hole.idea.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.ClickListener;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.IconUtil;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.ui.WrapLayout;
import io.github.lukashornych.hole.idea.hole.HoleSettingsClient;
import org.jetbrains.annotations.NotNull;

import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The small header above a sandbox terminal: project, Debug Shell pill, network mode and Docker; the stopping (or
 * restarting) timer with Force Stop; or "Exited with code N" with Close. Fields Hole reports are skeleton placeholders
 * until the first metadata arrives. While the sandbox runs, a click on the Network or Docker pill stages the toggled
 * value for the next restart: the pill shows the target with a warning icon until a restart applies it. The toolbar at
 * the right end offers Apply while changes are staged (a restart that applies them), Sandbox Information (a dialog with
 * the instance ID), Restart while the sandbox runs or has exited, Network… and Libraries… while it runs, and a Settings
 * popup with the Global / Project settings files once the metadata is known.
 */
final class SandboxHeaderPanel extends JPanel {

    /** Resolved on every paint, so a theme switch applies (a static snapshot would keep the old theme's color). */
    private static final Color MUTED = JBColor.lazy(UIUtil::getContextHelpForeground);
    private static final Color ERROR = JBColor.namedColor("Label.errorForeground", new JBColor(0xD1323F, 0xF27C7C));
    private static final Color OK = new JBColor(0x208A3C, 0x5FB865);
    private static final Color WARN = new JBColor(0xB36B00, 0xE5B550);
    /** Marks a pill whose value is staged; scaled to the small pill font so the header keeps its height. */
    private static final Icon STAGED_ICON = IconUtil.scale(AllIcons.General.Warning, null, 0.75f);

    private final Pill debugPill = new Pill("DEBUG SHELL", WARN);
    private final JComponent networkField;
    private final Pill networkPill = new Pill("RESTRICTED", WARN);
    private final Skeleton networkSkeleton = new Skeleton(90);
    private final JComponent dockerField;
    private final Pill dockerPill = new Pill("NO", MUTED);
    private final Skeleton dockerSkeleton = new Skeleton(26);
    private final JComponent projectField;
    private final JBLabel project = value();
    private final Skeleton projectSkeleton = new Skeleton(90);
    private final JBLabel status = new JBLabel();
    private final JButton forceStop = new JButton("Force Stop");
    private final JBLabel forceStopHint = new JBLabel("Closes the tab; Hole's teardown continues in the background.");
    private final JButton close = new JButton("Close");
    private final ActionToolbar toolbar;
    /** Last model shown; {@code null} before the first render. Written on the EDT, read by action updates. */
    private volatile HeaderModel model;

    /**
     * @param onForceStop     called when Force Stop is pressed
     * @param onClose         called when Close is pressed
     * @param onToggleNetwork called when the Network pill of a running sandbox is clicked
     * @param onToggleDocker  called when the Docker pill of a running sandbox is clicked
     * @param onApply         called when Apply is pressed (only shown while changes are staged)
     * @param onRestart       called when Restart is pressed (only enabled while the sandbox runs or has exited)
     * @param onSettings      called with the scope when Global or Project is chosen in the Settings popup
     * @param onNetwork       called when Network is pressed (only enabled while the sandbox runs)
     * @param onLibraries     called when Libraries is pressed (only enabled while the sandbox runs)
     */
    SandboxHeaderPanel(
        @NotNull Runnable onForceStop,
        @NotNull Runnable onClose,
        @NotNull Runnable onToggleNetwork,
        @NotNull Runnable onToggleDocker,
        @NotNull Runnable onApply,
        @NotNull Runnable onRestart,
        @NotNull Consumer<HoleSettingsClient.Scope> onSettings,
        @NotNull Runnable onNetwork,
        @NotNull Runnable onLibraries
    ) {
        super(new BorderLayout());
        setBorder(JBUI.Borders.compound(JBUI.Borders.customLineBottom(JBUI.CurrentTheme.ToolWindow.borderColor()), JBUI.Borders.empty(2, 6)));
        final JPanel fields = new JPanel(new WrapLayout(FlowLayout.LEFT, JBUI.scale(16), JBUI.scale(4)));
        fields.setOpaque(false);
        this.dockerField = field("Docker", this.dockerPill, this.dockerSkeleton);
        this.projectField = field("Project", this.project, this.projectSkeleton);
        this.networkField = field("Network", this.networkPill, this.networkSkeleton);
        fields.add(this.projectField);
        fields.add(this.debugPill);
        fields.add(this.networkField);
        fields.add(this.dockerField);
        onClick(this.networkPill, () -> this.model != null && this.model.networkToggle(), onToggleNetwork);
        onClick(this.dockerPill, () -> this.model != null && this.model.dockerToggle(), onToggleDocker);
        this.status.setForeground(ERROR);
        fields.add(this.status);
        this.forceStop.addActionListener(event -> onForceStop.run());
        fields.add(this.forceStop);
        this.forceStopHint.setForeground(MUTED);
        this.forceStopHint.setFont(JBFont.small());
        fields.add(this.forceStopHint);
        this.close.addActionListener(event -> onClose.run());
        fields.add(this.close);
        // GridBag centres the fields vertically when the toolbar makes the header taller than one row of fields
        final JPanel centre = new JPanel(new GridBagLayout());
        centre.setOpaque(false);
        final GridBagConstraints constraints = new GridBagConstraints();
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.anchor = GridBagConstraints.WEST;
        centre.add(fields, constraints);
        add(centre, BorderLayout.CENTER);

        this.toolbar = ActionManager.getInstance()
            .createActionToolbar("HoleSandboxHeader", new DefaultActionGroup(
                new ApplyAction(onApply), new InfoAction(), new RestartAction(onRestart), new NetworkAction(onNetwork), new LibrariesAction(onLibraries),
                new SettingsAction(onSettings)
            ), true);
        this.toolbar.setTargetComponent(this);
        this.toolbar.getComponent().setOpaque(false);
        // no toolbar padding, so the header stays as low as a row of fields
        this.toolbar.getComponent().setBorder(JBUI.Borders.empty());
        add(this.toolbar.getComponent(), BorderLayout.EAST);
    }

    /**
     * Shows the model.
     */
    void render(@NotNull HeaderModel model) {
        this.model = model;
        this.debugPill.setVisible(model.debug());

        final boolean fields = model.pending() || model.metadata();
        this.dockerField.setVisible(fields);
        this.networkField.setVisible(fields);
        this.projectField.setVisible(fields);

        this.dockerSkeleton.setVisible(model.pending());
        this.networkSkeleton.setVisible(model.pending());
        this.projectSkeleton.setVisible(model.pending());
        this.dockerPill.setVisible(model.metadata());
        this.networkPill.setVisible(model.metadata());
        this.project.setVisible(model.metadata());
        this.dockerPill.setPill(model.docker() ? "ON" : "NO", model.docker() ? OK : MUTED, model.dockerStaged());
        this.dockerPill.setCursor(model.dockerToggle() ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null);
        this.dockerPill.setToolTipText(HeaderModel.pillTooltip("Docker-in-Docker", model.docker(), model.dockerStaged(), model.dockerToggle()));
        this.networkPill.setPill(model.unrestricted() ? "UNRESTRICTED" : "RESTRICTED", model.unrestricted() ? ERROR : WARN,
            model.unrestrictedStaged());
        this.networkPill.setCursor(model.networkToggle() ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null);
        this.networkPill.setToolTipText(HeaderModel.pillTooltip("unrestricted network", model.unrestricted(), model.unrestrictedStaged(),
            model.networkToggle()));
        this.project.setText(model.project());
        this.project.setToolTipText(model.projectPath().isEmpty() ? null : model.projectPath());

        final String text = model.exited() != null ? model.exited() : model.stopping();
        this.status.setText(text == null ? "" : text);
        this.status.setVisible(text != null);
        this.forceStop.setVisible(model.forceStop());
        this.forceStop.setToolTipText(model.forceStopCloses()
            ? "Sends SIGKILL to the Hole process and closes the tab. Hole's watchdog keeps tearing the sandbox down "
                + "in the background."
            : "Sends SIGKILL to the Hole process; the sandbox then starts again in this tab. Hole's watchdog keeps "
                + "tearing the old sandbox down in the background.");
        this.forceStopHint.setVisible(model.forceStopCloses());
        this.close.setVisible(model.exited() != null);
        // the Restart action reads the model; refresh it now instead of on the next periodic update
        this.toolbar.updateActionsAsync();
        revalidate();
        repaint();
    }

    /**
     * Apply in the header toolbar, shown with its text: restarts the sandbox with the staged pill changes; visible only
     * while changes are staged and the sandbox runs or has exited. The confirmation is the caller's job.
     */
    private final class ApplyAction extends DumbAwareAction {
        private final Runnable onApply;

        private ApplyAction(@NotNull Runnable onApply) {
            super("Apply", "Restart the sandbox with the staged changes", null);
            this.onApply = onApply;
            getTemplatePresentation().putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true);
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            final HeaderModel current = SandboxHeaderPanel.this.model;
            event.getPresentation().setEnabledAndVisible(current != null && current.apply());
            event.getPresentation().putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true);
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            this.onApply.run();
        }
    }

    /**
     * Network in the header toolbar: opens the runtime network editor; enabled only while the sandbox runs.
     */
    private final class NetworkAction extends DumbAwareAction {
        private final Runnable onNetwork;

        private NetworkAction(@NotNull Runnable onNetwork) {
            super("Network…", "Change the network allow list of the running sandbox (hole modify)", AllIcons.General.Web);
            this.onNetwork = onNetwork;
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            final HeaderModel current = SandboxHeaderPanel.this.model;
            event.getPresentation().setEnabled(current != null && current.network());
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            this.onNetwork.run();
        }
    }

    /**
     * Libraries in the header toolbar: opens the editor of the `libraries` in the settings files.
     */
    private final class LibrariesAction extends DumbAwareAction {
        private final Runnable onLibraries;

        private LibrariesAction(@NotNull Runnable onLibraries) {
            super("Libraries…", "Add, change or remove the libraries in the global or project settings file (applies on restart)",
                AllIcons.Nodes.PpLib);
            this.onLibraries = onLibraries;
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            final HeaderModel current = SandboxHeaderPanel.this.model;
            event.getPresentation().setEnabled(current != null && current.libraries());
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            this.onLibraries.run();
        }
    }

    /**
     * Restart in the header toolbar: enabled only while the sandbox runs or has exited. The confirmation is the caller's
     * job.
     */
    private final class RestartAction extends DumbAwareAction {
        private final Runnable onRestart;

        private RestartAction(@NotNull Runnable onRestart) {
            super("Restart Sandbox", "Stop this sandbox and start it again in this tab, e.g. to apply changed settings",
                AllIcons.Actions.Restart);
            this.onRestart = onRestart;
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            final HeaderModel current = SandboxHeaderPanel.this.model;
            event.getPresentation().setEnabled(current != null && current.restart());
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            // reads only the immutable model through a volatile field
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            this.onRestart.run();
        }
    }

    /**
     * Sandbox information in the header toolbar: a dialog with the instance ID.
     */
    private final class InfoAction extends DumbAwareAction {

        private InfoAction() {
            // ShowInfos is the monochrome outlined "i" in the new UI; General.Information is the blue status icon
            super("Sandbox Information", "Show the instance ID of this sandbox", AllIcons.General.ShowInfos);
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            event.getPresentation().setEnabled(SandboxHeaderPanel.this.model != null);
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            final HeaderModel current = SandboxHeaderPanel.this.model;
            if (current != null) {
                new InfoDialog(SandboxHeaderPanel.this, current.instanceId()).show();
            }
        }
    }

    /**
     * Settings in the header toolbar: a popup with the Global and Project settings files; enabled once the metadata is
     * known.
     */
    private final class SettingsAction extends DumbAwareAction {
        private final Consumer<HoleSettingsClient.Scope> onSettings;

        private SettingsAction(@NotNull Consumer<HoleSettingsClient.Scope> onSettings) {
            super("Settings Files", "Open the global or project settings file of this sandbox", AllIcons.General.Settings);
            this.onSettings = onSettings;
        }

        @Override
        public void update(@NotNull AnActionEvent event) {
            final HeaderModel current = SandboxHeaderPanel.this.model;
            event.getPresentation().setEnabled(current != null && current.metadata());
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            final HeaderModel current = SandboxHeaderPanel.this.model;
            if (current == null) {
                return;
            }
            final JBPopup popup = JBPopupFactory.getInstance().createActionGroupPopup(
                "Settings used: " + current.settingsTooltip(),
                new DefaultActionGroup(
                    new SettingsFileAction("Global", current.globalUsed(), HoleSettingsClient.Scope.GLOBAL, this.onSettings),
                    new SettingsFileAction("Project", current.projectUsed(), HoleSettingsClient.Scope.PROJECT, this.onSettings)
                ),
                event.getDataContext(),
                JBPopupFactory.ActionSelectionAid.SPEEDSEARCH,
                false
            );
            final Component source = event.getInputEvent() == null ? null : event.getInputEvent().getComponent();
            if (source != null) {
                popup.showUnderneathOf(source);
            } else {
                popup.showInBestPositionFor(event.getDataContext());
            }
        }
    }

    /**
     * One settings file in the Settings popup; a file the sandbox does not use (missing, or created after the start)
     * is marked but still opens / creates it.
     */
    private static final class SettingsFileAction extends DumbAwareAction {
        private final HoleSettingsClient.Scope scope;
        private final Consumer<HoleSettingsClient.Scope> onSettings;

        private SettingsFileAction(
            @NotNull String name,
            boolean used,
            @NotNull HoleSettingsClient.Scope scope,
            @NotNull Consumer<HoleSettingsClient.Scope> onSettings
        ) {
            super(used ? name : name + " (not used; restart to apply after creating it)");
            this.scope = scope;
            this.onSettings = onSettings;
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent event) {
            this.onSettings.accept(this.scope);
        }
    }

    /**
     * Information about the sandbox; for now its instance ID (copyable).
     */
    private static final class InfoDialog extends DialogWrapper {
        private final String instanceId;

        private InfoDialog(@NotNull Component parent, @NotNull String instanceId) {
            super(parent, false);
            this.instanceId = instanceId;
            setTitle("Sandbox Information");
            init();
        }

        @Override
        protected @NotNull JComponent createCenterPanel() {
            return FormBuilder.createFormBuilder()
                .addLabeledComponent("Instance ID:", value(this.instanceId))
                .getPanel();
        }

        @Override
        protected Action @NotNull [] createActions() {
            return new Action[]{getOKAction()};
        }
    }

    /**
     * Runs {@code action} on every click of {@code component} while {@code enabled}. Not {@code mouseClicked}: AWT
     * drops the click when the pointer moves by a pixel between press and release, which fast clicks on a trackpad
     * often do; {@link ClickListener} tolerates that.
     */
    static void onClick(@NotNull JComponent component, @NotNull BooleanSupplier enabled, @NotNull Runnable action) {
        new ClickListener() {
            @Override
            public boolean onClick(@NotNull MouseEvent event, int clickCount) {
                if (!enabled.getAsBoolean()) {
                    return false;
                }
                action.run();
                return true;
            }
        }.installOn(component);
    }

    @NotNull
    private static JComponent field(@NotNull String key, @NotNull JComponent... values) {
        final JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0));
        panel.setOpaque(false);
        final JBLabel label = new JBLabel(key);
        label.setForeground(MUTED);
        panel.add(label);
        for (JComponent value : values) {
            panel.add(value);
        }
        return panel;
    }

    @NotNull
    private static JBLabel value() {
        return value("");
    }

    @NotNull
    private static JBLabel value(@NotNull String text) {
        final JBLabel label = new JBLabel(text);
        label.setFont(JBFont.create(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, JBFont.label().getSize() - 1)));
        label.setCopyable(true);
        return label;
    }

    /**
     * Small rounded label with a tinted background; a staged value gets a small warning icon left of the text.
     */
    private static final class Pill extends JBLabel {
        private Color color;

        private Pill(@NotNull String text, @NotNull Color color) {
            super(text);
            setFont(JBFont.small().asBold());
            setBorder(JBUI.Borders.empty(1, 5));
            setIconTextGap(JBUI.scale(3));
            setPill(text, color, false);
        }

        private void setPill(@NotNull String text, @NotNull Color color, boolean staged) {
            this.color = color;
            setText(text);
            setForeground(color);
            setIcon(staged ? STAGED_ICON : null);
        }

        @Override
        protected void paintComponent(Graphics g) {
            final Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(new Color(this.color.getRed(), this.color.getGreen(), this.color.getBlue(), 46));
                final int arc = JBUI.scale(6);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
            } finally {
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }

    /**
     * Grey bar standing in for a value that is not known yet.
     */
    private static final class Skeleton extends JComponent {
        private static final Color COLOR = new JBColor(0xE4E6EB, 0x393B40);
        private final int width;

        private Skeleton(int width) {
            this.width = width;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(JBUI.scale(this.width), JBUI.scale(14));
        }

        @Override
        protected void paintComponent(Graphics g) {
            final Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(COLOR);
                final int height = JBUI.scale(10);
                g2.fillRoundRect(0, (getHeight() - height) / 2, getWidth(), height, JBUI.scale(3), JBUI.scale(3));
            } finally {
                g2.dispose();
            }
        }
    }
}
