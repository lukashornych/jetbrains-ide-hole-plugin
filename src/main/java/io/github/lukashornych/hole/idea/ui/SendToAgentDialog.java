package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonShortcuts;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.lukashornych.hole.idea.session.NoteOutcome;
import io.github.lukashornych.hole.idea.session.NoteTargets;
import io.github.lukashornych.hole.idea.session.NoteText;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.Timer;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * The modal <b>Send to Agent</b> dialog: the references (read-only), the running agent to send to, a note, and
 * <i>Send</i> ({@code ⌘↵} / {@code Ctrl+Enter}). What it shows and how it reacts to a send is
 * {@link SendToAgentModel}; this class renders it and brings the answers of the pooled write back to the EDT in the
 * dialog's modality (with the default one they would wait until the dialog closed).
 */
final class SendToAgentDialog extends DialogWrapper {

    private static final int MAX_REFERENCE_ROWS = 4;

    private final SendToAgentModel model;
    private final BiFunction<NoteTargets.Target, String, CompletableFuture<NoteOutcome>> sender;
    private final Consumer<NoteTargets.Target> reveal;
    private final Consumer<String> notSent;
    private final JTextComponent references;
    private final JBTextArea note = new JBTextArea(6, 60);
    @Nullable
    private final ComboBox<String> sandbox;
    /** The confirmation timeout of the last send; stopped when the dialog goes. EDT only. */
    @Nullable
    private Timer timer;

    /**
     * @param sender  types the message into the target's tab (UI thread)
     * @param reveal  brings the tool window and the target's tab to the front after a confirmed send
     * @param notSent tells a refusal that arrives after the dialog was closed
     */
    SendToAgentDialog(
        @NotNull Project project, @NotNull SendToAgentModel model,
        @NotNull BiFunction<NoteTargets.Target, String, CompletableFuture<NoteOutcome>> sender,
        @NotNull Consumer<NoteTargets.Target> reveal, @NotNull Consumer<String> notSent
    ) {
        super(project, true);
        this.model = model;
        this.sender = sender;
        this.reveal = reveal;
        this.notSent = notSent;
        if (model.multiline()) {
            final JBTextArea area = new JBTextArea(Math.min(model.referenceText().split("\n").length, MAX_REFERENCE_ROWS), 60);
            area.setLineWrap(false);
            this.references = area;
        } else {
            this.references = new JBTextField();
        }
        this.references.setEditable(false);
        final List<NoteTargets.Target> targets = model.targets();
        if (targets.isEmpty()) {
            this.sandbox = null;
        } else {
            this.sandbox = new ComboBox<>(targets.stream().map(NoteTargets.Target::label).toArray(String[]::new));
            this.sandbox.setSelectedIndex(targets.indexOf(model.chosen()));
            this.sandbox.addActionListener(event -> {
                final int index = this.sandbox.getSelectedIndex();
                this.model.choose(index < 0 ? null : targets.get(index));
                showReferences();
            });
        }
        this.note.setLineWrap(true);
        this.note.setWrapStyleWord(true);
        this.note.getEmptyText().setText(model.placeholder());
        this.note.setEnabled(model.chosen() != null);
        ((AbstractDocument) this.note.getDocument()).setDocumentFilter(new LengthLimit(NoteText.NOTE_MAX_UTF16));
        new DumbAwareAction() {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                doOKAction();
            }
        }.registerCustomShortcutSet(CommonShortcuts.getCtrlEnter(), this.note, getDisposable());
        setTitle(SendToAgentModel.TITLE);
        setOKButtonText("Send");
        showReferences();
        init();
        setOKActionEnabled(model.canSend());
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        final FormBuilder form = FormBuilder.createFormBuilder()
            .addLabeledComponent(this.model.referenceLabel(),
                this.model.multiline() ? new JBScrollPane(this.references) : this.references, true);
        final String noAgent = this.model.noAgentMessage();
        if (noAgent == null && this.sandbox != null) {
            // FormBuilder keeps a combo box at its preferred width; the wrapper lets it fill the row
            final JPanel fill = new JPanel(new BorderLayout());
            fill.add(this.sandbox, BorderLayout.CENTER);
            form.addLabeledComponent("Sandbox", fill, true);
        } else {
            final JBLabel none = new JBLabel(noAgent);
            none.setForeground(UIUtil.getErrorForeground());
            form.addLabeledComponent("Sandbox", none, true);
        }
        final JBScrollPane noteScroll = new JBScrollPane(this.note);
        noteScroll.setPreferredSize(JBUI.size(560, 140));
        form.addLabeledComponentFillVertically("Note", noteScroll);
        return form.getPanel();
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return this.model.chosen() != null ? this.note : this.sandbox;
    }

    /**
     * <i>Send</i>: types the note into the chosen tab; the dialog stays open until the terminal took it.
     */
    @Override
    protected void doOKAction() {
        final SendToAgentModel.Send send = this.model.send(this.note.getText());
        if (send == null) {
            return;
        }
        setOKActionEnabled(false);
        setErrorInfoAll(List.of());
        final Timer timer = new Timer(SendToAgentModel.CONFIRM_TIMEOUT_MS, event -> react(send, this.model.timedOut(send)));
        timer.setRepeats(false);
        timer.start();
        this.timer = timer;
        this.sender.apply(send.target(), send.message())
            .whenComplete((result, error) -> ApplicationManager.getApplication().invokeLater(() -> {
                timer.stop();
                react(send, this.model.answered(send, error == null && result != null ? result : NoteOutcome.FAILED));
            }, ModalityState.any()));
    }

    @Override
    public void doCancelAction() {
        this.model.closed();
        super.doCancelAction();
    }

    @Override
    protected void dispose() {
        if (this.timer != null) {
            this.timer.stop();
        }
        this.model.closed();
        super.dispose();
    }

    private void react(@NotNull SendToAgentModel.Send send, @NotNull SendToAgentModel.Reaction reaction) {
        switch (reaction.kind()) {
            case CLOSE -> {
                if (!isDisposed()) {
                    close(OK_EXIT_CODE);
                }
                this.reveal.accept(send.target());
            }
            case ERROR -> showProblem(new ValidationInfo(reaction.text()));
            case WARNING -> showProblem(new ValidationInfo(reaction.text()).asWarning());
            case BALLOON -> this.notSent.accept(reaction.text());
            case NONE -> {
            }
        }
    }

    private void showProblem(@NotNull ValidationInfo info) {
        if (isDisposed()) {
            return;
        }
        setErrorInfoAll(List.of(info));
        setOKActionEnabled(this.model.canSend());
    }

    private void showReferences() {
        this.references.setText(this.model.referenceText());
        this.references.setCaretPosition(0);
    }

    /**
     * Keeps a text at most {@code max} UTF-16 code units long; a longer paste is cut.
     */
    private static final class LengthLimit extends DocumentFilter {
        private final int max;

        private LengthLimit(int max) {
            this.max = max;
        }

        @Override
        public void insertString(FilterBypass bypass, int offset, String text, AttributeSet attributes) throws BadLocationException {
            replace(bypass, offset, 0, text, attributes);
        }

        @Override
        public void replace(FilterBypass bypass, int offset, int length, String text, AttributeSet attributes) throws BadLocationException {
            final String fitting = SendToAgentModel.insertable(
                text == null ? "" : text, this.max - (bypass.getDocument().getLength() - length)
            );
            super.replace(bypass, offset, length, fitting, attributes);
        }
    }
}
