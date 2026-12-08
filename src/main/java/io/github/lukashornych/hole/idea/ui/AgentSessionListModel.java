package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.agent.AgentSessionSummary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The rows of the session popup: texts, relative time and the marking of sessions open in another tab; free of
 * Swing. The texts come from the agent's files and are shown as plain text, never as HTML.
 */
public final class AgentSessionListModel {

    /** The longest text shown for a title or a prompt on its one line. */
    static final int MAX_TEXT = 120;
    /** The marking of a session that is current in another tab. */
    static final String OPEN_ELSEWHERE = "(open in another tab)";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private AgentSessionListModel() {
    }

    /**
     * Returns the rows, in the order of the sessions (newest first).
     *
     * @param openElsewhere sessions current in another tab of this project
     * @param now           the time the relative times count from
     * @param zone          the zone of "yesterday" and dates
     */
    @NotNull
    public static List<Row> rows(
        @NotNull List<AgentSessionSummary> sessions, @NotNull Set<String> openElsewhere, @NotNull Instant now, @NotNull ZoneId zone
    ) {
        return sessions.stream().map(session -> row(session, openElsewhere.contains(session.id()), now, zone)).toList();
    }

    @NotNull
    private static Row row(@NotNull AgentSessionSummary session, boolean openElsewhere, @NotNull Instant now, @NotNull ZoneId zone) {
        final String prompt = oneLine(session.firstPrompt());
        final String title = session.title() == null || session.title().isBlank() ? null : oneLine(session.title());
        return new Row(
            session.id(),
            title != null ? title : prompt,
            title != null ? prompt : "",
            session.gitBranch() == null ? "" : session.gitBranch(),
            relativeTime(session.lastActivity(), now, zone),
            openElsewhere,
            (title != null ? title + " " : "") + session.firstPrompt()
        );
    }

    /**
     * Returns the text on one line: whitespace runs (line breaks included) become one space, and a long text is cut.
     */
    @NotNull
    static String oneLine(@NotNull String text) {
        final String flat = text.strip().replaceAll("\\s+", " ");
        return flat.length() <= MAX_TEXT ? flat : flat.substring(0, MAX_TEXT - 1).stripTrailing() + "…";
    }

    /**
     * Returns e.g. <i>just now</i>, <i>5 min ago</i>, <i>3 h ago</i>, <i>yesterday</i>, <i>4 days ago</i>, or the date.
     */
    @NotNull
    static String relativeTime(@NotNull Instant time, @NotNull Instant now, @NotNull ZoneId zone) {
        final Duration age = Duration.between(time, now);
        if (age.compareTo(Duration.ofMinutes(1)) < 0) {
            return "just now";
        }
        if (age.compareTo(Duration.ofHours(1)) < 0) {
            return age.toMinutes() + " min ago";
        }
        final LocalDate day = time.atZone(zone).toLocalDate();
        final LocalDate today = now.atZone(zone).toLocalDate();
        if (day.equals(today)) {
            return age.toHours() + " h ago";
        }
        if (day.equals(today.minusDays(1))) {
            return "yesterday";
        }
        final long days = java.time.temporal.ChronoUnit.DAYS.between(day, today);
        return days < 7 ? days + " days ago" : DATE.format(day);
    }

    /**
     * One row of the list.
     *
     * @param id            the session ID
     * @param title         the bold text: the title, or the first prompt when there is no title
     * @param prompt        the grey text: the first prompt, empty when it is the title already
     * @param branch        the git branch, empty when unknown
     * @param time          the relative time of the last activity
     * @param openElsewhere the session is current in another tab
     * @param searchText    what speed search matches: the title and the full first prompt
     */
    public record Row(
        @NotNull String id,
        @NotNull String title,
        @NotNull String prompt,
        @NotNull String branch,
        @NotNull String time,
        boolean openElsewhere,
        @NotNull String searchText
    ) {

        /**
         * Returns the marking, {@code null} when the session is not open elsewhere.
         */
        @Nullable
        public String marking() {
            return this.openElsewhere ? OPEN_ELSEWHERE : null;
        }

        /**
         * Returns the grey text at the right of the row: the branch, the relative time and the marking, e.g.
         * {@code main · 5 min ago · (open in another tab)}.
         */
        @NotNull
        public String details() {
            final StringBuilder text = new StringBuilder();
            if (!this.branch.isEmpty()) {
                text.append(this.branch).append(" · ");
            }
            text.append(this.time);
            if (this.openElsewhere) {
                text.append(" · ").append(OPEN_ELSEWHERE);
            }
            return text.toString();
        }

        @Override
        public String toString() {
            return "Row[" + this.id + "]";
        }
    }
}
