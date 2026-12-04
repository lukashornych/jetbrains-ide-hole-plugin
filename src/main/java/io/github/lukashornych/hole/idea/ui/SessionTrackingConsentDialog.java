package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.components.JBLabel;
import com.intellij.xml.util.XmlStringUtil;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.lukashornych.hole.idea.agent.AgentKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;

/**
 * Asks once per agent whether its sessions may be tracked (texts in {@link SessionTrackingConsent}). <i>Track
 * Sessions</i> is OK, <i>Not Now</i> has its own exit code; closing the dialog any other way (Esc, the title bar)
 * counts as neither.
 */
final class SessionTrackingConsentDialog extends DialogWrapper {

    /** Exit code of <i>Not Now</i>. */
    static final int NOT_NOW_EXIT_CODE = NEXT_USER_EXIT_CODE;

    private final AgentKind kind;

    SessionTrackingConsentDialog(@Nullable Project project, @NotNull AgentKind kind) {
        super(project, false);
        this.kind = kind;
        setTitle("Hole Session Tracking");
        setOKButtonText(SessionTrackingConsent.TRACK);
        init();
    }

    @Override
    protected Action @NotNull [] createActions() {
        return new Action[]{getOKAction(), new DialogWrapperExitAction(SessionTrackingConsent.NOT_NOW, NOT_NOW_EXIT_CODE)};
    }

    @Nullable
    @Override
    protected JComponent createCenterPanel() {
        final JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        final JBLabel question = new JBLabel(SessionTrackingConsent.question(this.kind));
        question.setFont(JBUI.Fonts.label().asBold());
        // HTML only for the wrapping; the text is escaped
        final JBLabel reason = new JBLabel(XmlStringUtil.wrapInHtml(StringUtil.escapeXmlEntities(SessionTrackingConsent.reason(this.kind))));
        reason.setForeground(UIUtil.getContextHelpForeground());
        panel.add(question, BorderLayout.NORTH);
        panel.add(reason, BorderLayout.CENTER);
        panel.setPreferredSize(JBUI.size(460, 110));
        return panel;
    }
}
