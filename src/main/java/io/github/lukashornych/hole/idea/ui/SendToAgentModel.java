package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.session.NoteOutcome;
import io.github.lukashornych.hole.idea.session.NoteReference;
import io.github.lukashornych.hole.idea.session.NoteTargets;
import io.github.lukashornych.hole.idea.session.NoteText;
import io.github.lukashornych.hole.idea.session.SandboxSession;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * The Send to Agent dialog without Swing: what it shows for the references and the chosen sandbox, and how it reacts
 * to a send — pending, sent, refused, not confirmed in time, or answered after the dialog was closed. The dialog
 * ({@link SendToAgentDialog}) renders it and does the threading. EDT only.
 */
final class SendToAgentModel {

    /** How long a send may stay unconfirmed before the dialog says so and lets the user send again. */
    static final int CONFIRM_TIMEOUT_MS = 10_000;

    static final String TITLE = "Send to Agent";
    static final String NO_AGENT = "No agent is running in the Hole tool window. Start one to send a note.";
    static final String NOT_SENT = "Note not sent";
    static final String NOT_CONFIRMED = "Note not confirmed: check the sandbox before sending again (the note may still arrive).";
    static final String TOO_MANY = "Too many files to send at once: select at most " + NoteText.REFERENCES_MAX
        + " files and folders, with paths of at most " + NoteText.REFERENCES_MAX_BYTES / 1024 + " KiB together.";
    static final String INVALID_REFERENCE = "The reference of the note is not valid.";

    private final List<NoteReference> references;
    private final List<NoteTargets.Target> targets;
    @Nullable
    private NoteTargets.Target chosen;
    /** Increases with every send; a result or timeout of an older send is told apart by it. */
    private int attempt;
    private boolean pending;
    private boolean sent;
    private boolean closed;

    /**
     * @param references what is sent, at least one
     * @param targets    the running agents when the dialog opened
     * @param selected   the tool window's selected session, preselected when it is a target
     */
    SendToAgentModel(
        @NotNull List<NoteReference> references, @NotNull List<NoteTargets.Target> targets, @Nullable SandboxSession selected
    ) {
        if (references.isEmpty()) {
            throw new IllegalArgumentException("Nothing to send.");
        }
        this.references = List.copyOf(references);
        this.targets = List.copyOf(targets);
        this.chosen = NoteTargets.preselect(this.targets, selected);
    }

    /**
     * Returns why the references cannot be sent at all (too many, or a path too long), {@code null} when they can.
     * Checked before the dialog opens.
     */
    @Nullable
    static String refusal(@NotNull List<NoteReference> references) {
        if (!NoteText.fit(references.stream().map(NoteReference::path).toList())) {
            return TOO_MANY;
        }
        for (NoteReference reference : references) {
            if (!NoteText.pathFits(reference.path())) {
                return INVALID_REFERENCE;
            }
        }
        return null;
    }

    /**
     * Returns the part of an insertion into the note that fits {@code room} UTF-16 code units, never ending in half a
     * surrogate pair.
     */
    @NotNull
    static String insertable(@NotNull String inserted, int room) {
        if (room <= 0) {
            return "";
        }
        if (inserted.length() <= room) {
            return inserted;
        }
        final boolean splitsPair = Character.isHighSurrogate(inserted.charAt(room - 1));
        return inserted.substring(0, splitsPair ? room - 1 : room);
    }

    @NotNull
    List<NoteTargets.Target> targets() {
        return this.targets;
    }

    @Nullable
    NoteTargets.Target chosen() {
        return this.chosen;
    }

    /**
     * The user picked another sandbox; the references follow its project directory.
     */
    void choose(@Nullable NoteTargets.Target target) {
        if (target != null && this.targets.contains(target)) {
            this.chosen = target;
        }
    }

    /**
     * Returns the label of the read-only references field: <i>Reference</i> for one, <i>References</i> for more.
     */
    @NotNull
    String referenceLabel() {
        return this.references.size() == 1 ? "Reference" : "References";
    }

    /**
     * Returns whether the references are shown in a multi-line field.
     */
    boolean multiline() {
        return this.references.size() > 1;
    }

    /**
     * Returns the mentions, relative to the chosen sandbox's project directory.
     */
    @NotNull
    String referenceText() {
        return NoteText.references(this.references, this.chosen == null ? null : this.chosen.projectDirectory());
    }

    /**
     * Returns the placeholder of the note.
     */
    @NotNull
    String placeholder() {
        final boolean lines = this.references.stream().allMatch(NoteReference::hasLines);
        return "Optional: what the agent should do with " + (lines ? "these lines" : "these files");
    }

    /**
     * Returns the message shown instead of the sandbox list when no agent runs, {@code null} otherwise.
     */
    @Nullable
    String noAgentMessage() {
        return this.targets.isEmpty() ? NO_AGENT : null;
    }

    /**
     * Returns whether <i>Send</i> is enabled: a sandbox is chosen and no send is pending or done.
     */
    boolean canSend() {
        return this.chosen != null && !this.pending && !this.sent && !this.closed;
    }

    /**
     * Starts a send: returns what to type into which tab, or {@code null} when <i>Send</i> is not possible now (e.g. a
     * held shortcut while the first send is pending).
     */
    @Nullable
    Send send(@NotNull String note) {
        if (!canSend()) {
            return null;
        }
        this.pending = true;
        this.attempt++;
        return new Send(this.attempt, this.chosen, NoteText.message(referenceText(), note));
    }

    /**
     * A send was answered.
     */
    @NotNull
    Reaction answered(@NotNull Send send, @NotNull NoteOutcome outcome) {
        final boolean current = send.attempt() == this.attempt && this.pending;
        if (current) {
            this.pending = false;
        }
        if (outcome == NoteOutcome.SENT) {
            this.sent = true;
            // also a late answer after "not confirmed": the note did arrive
            return this.closed ? Reaction.NONE : new Reaction(Reaction.Kind.CLOSE, null);
        }
        final String reason = reason(outcome, send.target().instanceId());
        if (this.closed) {
            return new Reaction(Reaction.Kind.BALLOON, reason);
        }
        // a stale failure while a newer send is pending says nothing; the newer one answers
        return this.pending ? Reaction.NONE : new Reaction(Reaction.Kind.ERROR, reason);
    }

    /**
     * {@link #CONFIRM_TIMEOUT_MS} passed since the send started.
     */
    @NotNull
    Reaction timedOut(@NotNull Send send) {
        if (send.attempt() != this.attempt || !this.pending) {
            return Reaction.NONE;
        }
        this.pending = false;
        return new Reaction(Reaction.Kind.WARNING, NOT_CONFIRMED);
    }

    /**
     * The dialog was closed without a confirmed send; a later failure is told in a balloon.
     */
    void closed() {
        this.closed = true;
    }

    @NotNull
    private static String reason(@NotNull NoteOutcome outcome, @NotNull String instanceId) {
        return switch (outcome) {
            case NOT_READY -> "The agent in " + instanceId + " is not ready for input.";
            case NOT_RUNNING, FAILED, SENT -> "The sandbox " + instanceId + " is no longer running.";
        };
    }

    /**
     * What one press of <i>Send</i> types.
     *
     * @param attempt identifies the send in {@link #answered} and {@link #timedOut}
     * @param target  the chosen tab
     * @param message the references and the note, cleaned
     */
    record Send(int attempt, @NotNull NoteTargets.Target target, @NotNull String message) {
    }

    /**
     * What the dialog does with an answer.
     *
     * @param kind what to do
     * @param text the reason, for {@link Kind#ERROR}, {@link Kind#WARNING} and {@link Kind#BALLOON}
     */
    record Reaction(@NotNull Kind kind, @Nullable String text) {

        static final Reaction NONE = new Reaction(Kind.NONE, null);

        enum Kind {
            /** Close the dialog and bring the tab to the front. */
            CLOSE,
            /** Show the reason in the dialog, which stays open with the note. */
            ERROR,
            /** Show a warning in the dialog; <i>Send</i> is enabled again. */
            WARNING,
            /** The dialog is gone: tell the reason in a balloon. */
            BALLOON,
            /** Nothing to do. */
            NONE
        }
    }
}
