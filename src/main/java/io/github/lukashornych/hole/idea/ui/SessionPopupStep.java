package io.github.lukashornych.hole.idea.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.ui.popup.ListPopupStepEx;
import com.intellij.openapi.ui.popup.ListSeparator;
import com.intellij.openapi.ui.popup.PopupStep;
import com.intellij.openapi.ui.popup.util.BaseListPopupStep;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.util.ui.StatusText;
import io.github.lukashornych.hole.idea.session.TrackingServices;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.awt.event.InputEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Items of the session popup of a start, styled like the favourites popup: <i>New Session</i> first, a separator
 * <i>Sessions</i>, then <i>Loading sessions…</i> (not selectable) while they load, <i>No sessions found</i> (not
 * selectable) when there are none, or the agent's sessions newest first, each with its title (the first prompt when it has none)
 * and, in grey on the right, the branch, the relative time and <i>(open in another tab)</i>. The first prompt is the
 * tooltip. Choosing an item completes the answer at once (not in a final step, which would run after the popup closed
 * and its close had answered <i>Cancel</i>).
 */
final class SessionPopupStep extends BaseListPopupStep<SessionPopupStep.Item> implements ListPopupStepEx<SessionPopupStep.Item> {

    /** The text of the first item. */
    static final String NEW_SESSION = "New Session";
    /** The separator above the sessions. */
    static final String SESSIONS = "Sessions";
    /** The row while the sessions load. */
    static final String LOADING = "Loading sessions…";
    /** The row when there is no session to offer. */
    static final String NONE = "No sessions found";

    private final CompletableFuture<TrackingServices.Choice> answer;

    /**
     * @param title  e.g. {@code Start 'claude' in 'my-project'}
     * @param answer completed with the choice; the popup's close completes it with <i>Cancel</i> when nothing was chosen
     */
    SessionPopupStep(@NotNull String title, @NotNull List<AgentSessionListModel.Row> rows,
                     @NotNull CompletableFuture<TrackingServices.Choice> answer) {
        super(title, items(rows));
        this.answer = answer;
    }

    /**
     * A step without sessions yet: <i>New Session</i> and a row that says they are loading.
     */
    SessionPopupStep(@NotNull String title, @NotNull CompletableFuture<TrackingServices.Choice> answer) {
        super(title, List.of(new NewSessionItem(), new LoadingItem()));
        this.answer = answer;
    }

    @NotNull
    static List<Item> items(@NotNull List<AgentSessionListModel.Row> rows) {
        final List<Item> items = new ArrayList<>(rows.size() + 1);
        items.add(new NewSessionItem());
        rows.forEach(row -> items.add(new SessionItem(row)));
        if (rows.isEmpty()) {
            items.add(new NoSessionsItem());
        }
        return List.copyOf(items);
    }

    @Override
    public boolean isSelectable(Item value) {
        return !(value instanceof LoadingItem) && !(value instanceof NoSessionsItem);
    }

    @Override
    public @NotNull String getTextFor(Item value) {
        return switch (value) {
            case NewSessionItem ignored -> NEW_SESSION;
            case LoadingItem ignored -> LOADING;
            case NoSessionsItem ignored -> NONE;
            case SessionItem session -> session.row().title();
        };
    }

    @Override
    public @Nullable String getSecondaryTextFor(Item value) {
        return value instanceof SessionItem session ? session.row().details() : null;
    }

    @Override
    public Icon getIconFor(Item value) {
        return value instanceof NewSessionItem ? AllIcons.General.Add : null;
    }

    @Override
    public @Nullable ListSeparator getSeparatorAbove(Item value) {
        return separatorAbove(getValues(), value);
    }

    /**
     * A labelled separator above the first session.
     */
    @Nullable
    static ListSeparator separatorAbove(@NotNull List<Item> values, @NotNull Item value) {
        final int index = values.indexOf(value);
        return !(value instanceof NewSessionItem) && index > 0 && values.get(index - 1) instanceof NewSessionItem
            ? new ListSeparator(SESSIONS)
            : null;
    }

    /**
     * Returns the full first prompt of a session with a title, escaped (tooltips render HTML).
     */
    @Override
    public @Nullable String getTooltipTextFor(Item value) {
        return value instanceof SessionItem session && !session.row().prompt().isEmpty()
            ? StringUtil.escapeXmlEntities(session.row().prompt())
            : null;
    }

    @Override
    public void setEmptyText(@NotNull StatusText emptyText) {
    }

    @Override
    public @Nullable PopupStep<?> onChosen(Item selectedValue, boolean finalChoice, @Nullable InputEvent inputEvent) {
        return onChosen(selectedValue, finalChoice);
    }

    @Override
    public @Nullable PopupStep<?> onChosen(Item selectedValue, boolean finalChoice) {
        this.answer.complete(choice(selectedValue));
        return FINAL_CHOICE;
    }

    /**
     * Returns the answer for a chosen item.
     */
    @NotNull
    static TrackingServices.Choice choice(@NotNull Item item) {
        return switch (item) {
            case NewSessionItem ignored -> TrackingServices.Choice.newSession();
            case LoadingItem ignored -> throw new IllegalArgumentException("The loading row cannot be chosen");
            case NoSessionsItem ignored -> throw new IllegalArgumentException("The empty row cannot be chosen");
            case SessionItem session -> TrackingServices.Choice.resume(session.row().id());
        };
    }

    @Override
    public boolean isSpeedSearchEnabled() {
        return true;
    }

    /**
     * One row of the popup.
     */
    sealed interface Item permits NewSessionItem, LoadingItem, NoSessionsItem, SessionItem {
    }

    /**
     * There is no session to offer; not selectable.
     */
    record NoSessionsItem() implements Item {
    }

    /**
     * The sessions are still loading; not selectable.
     */
    record LoadingItem() implements Item {
    }

    /**
     * Start a new session.
     */
    record NewSessionItem() implements Item {
    }

    /**
     * Resume a session.
     */
    record SessionItem(@NotNull AgentSessionListModel.Row row) implements Item {
    }
}
