package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.text.HtmlBuilder;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.hole.HoleCapability;
import io.github.lukashornych.hole.idea.hole.HoleExecutable;
import io.github.lukashornych.hole.idea.storage.HolePluginSettings;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.util.EnumMap;
import java.util.Map;

/**
 * Settings page <i>Tools › Hole</i>: the path of the `hole` executable, and <i>Agent sessions</i> with the consent to
 * track the sessions of each agent (disabled with a Hole without `settings resolve`). An agent never asked keeps its
 * unanswered state until a checkbox is changed: checking stores {@code true}, unchecking {@code false}.
 */
public final class HoleSettingsConfigurable implements SearchableConfigurable {

    /** Configurable ID, also referenced from notifications that link to this page. */
    public static final String ID = "io.github.lukashornych.hole.idea.settings";

    /** Characters per line of a checkbox hint before it wraps. */
    private static final int HINT_LINE_LENGTH = 90;
    /** Hints start under the checkbox text, not under the box. */
    private static final int CHECKBOX_INDENT = 24;

    private TextFieldWithBrowseButton executableField;
    private final Map<AgentKind, JBCheckBox> trackingBoxes = new EnumMap<>(AgentKind.class);
    private JPanel panel;

    @NotNull
    @Override
    public String getId() {
        return ID;
    }

    @Nls
    @Override
    public String getDisplayName() {
        return "Hole";
    }

    @Nullable
    @Override
    public JComponent createComponent() {
        this.executableField = new TextFieldWithBrowseButton();
        this.executableField.addBrowseFolderListener(
            null,
            FileChooserDescriptorFactory.singleFile().withTitle("Hole Executable")
        );
        final FormBuilder builder = FormBuilder.createFormBuilder()
            .addLabeledComponent("Hole executable:", this.executableField)
            .addTooltip("Absolute path, or ~/... Leave empty to use hole from the shell PATH, or ~/.local/bin/hole.")
            .addComponent(new TitledSeparator("Agent Sessions"));
        // not probed here: the page must open at once; the last probe tells whether Hole has `settings resolve`
        final HoleCapability capability = HoleExecutable.getInstance().lastCapability();
        final boolean olderHole = capability != null && capability.isSupported() && !capability.supportsResolve();
        for (AgentKind kind : AgentKind.values()) {
            final JBCheckBox box = new JBCheckBox(SessionTrackingConsent.checkbox(kind));
            box.setEnabled(!olderHole);
            this.trackingBoxes.put(kind, box);
            // FormBuilder.addTooltip does not wrap its text
            final JComponent hint = hint(olderHole ? SessionTrackingConsent.NEEDS_NEWER_HOLE : SessionTrackingConsent.checkboxHint(kind));
            hint.setBorder(JBUI.Borders.emptyLeft(CHECKBOX_INDENT));
            builder.addComponent(box).addComponent(hint);
        }
        this.panel = builder.addComponentFillVertically(new JPanel(), 0).getPanel();
        reset();
        return this.panel;
    }

    /**
     * A grey hint under a checkbox, wrapped at about {@link #HINT_LINE_LENGTH} characters, as the platform's form
     * comments ({@code ComponentPanelBuilder}, deprecated) render it.
     */
    @NotNull
    private static JComponent hint(@NotNull String text) {
        final JBLabel label = new JBLabel() {
            @Override
            public void updateUI() {
                super.updateUI();
                setFont(JBFont.medium());
            }
        };
        label.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);
        label.setCopyable(true).setAllowAutoWrapping(true);
        label.setVerticalTextPosition(SwingConstants.TOP);
        label.setFocusable(false);
        final HtmlChunk.Element body = text.length() > HINT_LINE_LENGTH
            ? HtmlChunk.div().attr("width", label.getFontMetrics(label.getFont()).stringWidth(text.substring(0, HINT_LINE_LENGTH)))
            : HtmlChunk.div();
        label.setText(new HtmlBuilder().append(HtmlChunk.text(text).wrapWith(body).wrapWith("body")).wrapWith("html").toString());
        return label;
    }

    @Override
    public boolean isModified() {
        if (this.executableField == null) {
            return false;
        }
        final HolePluginSettings settings = HolePluginSettings.getInstance();
        return !this.executableField.getText().trim().equals(settings.getHoleExecutablePath())
            || this.trackingBoxes.entrySet().stream()
                .anyMatch(entry -> entry.getValue().isSelected() != Boolean.TRUE.equals(settings.sessionTracking(entry.getKey())));
    }

    @Override
    public void apply() throws ConfigurationException {
        final String error = HolePluginSettings.validateExecutablePath(this.executableField.getText());
        if (error != null) {
            throw new ConfigurationException(error);
        }
        final HolePluginSettings settings = HolePluginSettings.getInstance();
        settings.setHoleExecutablePath(this.executableField.getText());
        this.trackingBoxes.forEach((kind, box) -> {
            if (box.isSelected() != Boolean.TRUE.equals(settings.sessionTracking(kind))) {
                settings.setSessionTracking(kind, box.isSelected());
            }
        });
    }

    @Override
    public void reset() {
        if (this.executableField != null) {
            this.executableField.setText(HolePluginSettings.getInstance().getHoleExecutablePath());
        }
        this.trackingBoxes.forEach((kind, box) -> box.setSelected(Boolean.TRUE.equals(HolePluginSettings.getInstance().sessionTracking(kind))));
    }

    @Override
    public void disposeUIResources() {
        this.executableField = null;
        this.trackingBoxes.clear();
        this.panel = null;
    }
}
