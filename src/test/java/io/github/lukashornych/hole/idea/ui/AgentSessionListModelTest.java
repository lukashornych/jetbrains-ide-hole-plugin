package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.agent.AgentSessionSummary;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The rows of the session popup.
 */
class AgentSessionListModelTest {

    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    @Test
    void titleInBoldPromptInGreyAndTheMarking() {
        final List<AgentSessionListModel.Row> rows = AgentSessionListModel.rows(List.of(
            new AgentSessionSummary("a", "Login form", "Fix the login\n\n  form", "feature/login", NOW.minusSeconds(300)),
            new AgentSessionSummary("b", null, "Write the release notes", null, NOW.minusSeconds(30))
        ), Set.of("b"), NOW, UTC);

        final AgentSessionListModel.Row titled = rows.get(0);
        assertEquals("Login form", titled.title());
        assertEquals("Fix the login form", titled.prompt(), "one line");
        assertEquals("feature/login", titled.branch());
        assertEquals("5 min ago", titled.time());
        assertNull(titled.marking());
        assertEquals("Login form Fix the login\n\n  form", titled.searchText());

        final AgentSessionListModel.Row untitled = rows.get(1);
        assertEquals("Write the release notes", untitled.title(), "the prompt stands in for a missing title");
        assertEquals("", untitled.prompt());
        assertEquals("", untitled.branch());
        assertEquals("just now", untitled.time());
        assertEquals("(open in another tab)", untitled.marking());
    }

    @Test
    void longTextIsCut() {
        final String text = AgentSessionListModel.oneLine("x".repeat(500));
        assertEquals(AgentSessionListModel.MAX_TEXT, text.length());
        assertEquals('…', text.charAt(text.length() - 1));
    }

    @Test
    void relativeTimes() {
        assertEquals("3 h ago", AgentSessionListModel.relativeTime(NOW.minusSeconds(3 * 3600 + 60), NOW, UTC));
        assertEquals("yesterday", AgentSessionListModel.relativeTime(Instant.parse("2026-12-03T20:00:00Z"), NOW, UTC));
        assertEquals("4 days ago", AgentSessionListModel.relativeTime(Instant.parse("2026-11-30T20:00:00Z"), NOW, UTC));
        assertEquals("1 Nov 2026", AgentSessionListModel.relativeTime(Instant.parse("2026-11-01T20:00:00Z"), NOW, UTC));
    }
}
