package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.agent.AgentSessionSummary;
import io.github.lukashornych.hole.idea.session.TrackingServices;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The session popup: New Session first, a separator, the sessions; choosing answers at once.
 */
class SessionPopupStepTest {

    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    private final List<AgentSessionListModel.Row> rows = AgentSessionListModel.rows(List.of(
        new AgentSessionSummary("6f1c2d3e-4a5b-4c6d-8e7f-000000000001", "Login form", "Fix the <login> form", "main", NOW.minusSeconds(300)),
        new AgentSessionSummary("6f1c2d3e-4a5b-4c6d-8e7f-000000000002", null, "Write the release notes", null, NOW.minusSeconds(30))
    ), Set.of("6f1c2d3e-4a5b-4c6d-8e7f-000000000002"), NOW, ZoneOffset.UTC);

    @Test
    void newSessionFirstThenASeparatorAndTheSessions() {
        final SessionPopupStep step = new SessionPopupStep("Start 'claude' in 'demo'", this.rows, new CompletableFuture<>());
        final List<SessionPopupStep.Item> items = step.getValues();

        assertEquals(3, items.size());
        assertEquals(SessionPopupStep.NEW_SESSION, step.getTextFor(items.get(0)));
        assertNull(step.getSeparatorAbove(items.get(0)));
        assertEquals(SessionPopupStep.SESSIONS, step.getSeparatorAbove(items.get(1)).getText());
        assertNull(step.getSeparatorAbove(items.get(2)));
        assertEquals("Login form", step.getTextFor(items.get(1)));
        assertEquals("main · 5 min ago", step.getSecondaryTextFor(items.get(1)));
        assertEquals("Fix the &lt;login&gt; form", step.getTooltipTextFor(items.get(1)), "the prompt, escaped");
        assertEquals("Write the release notes", step.getTextFor(items.get(2)));
        assertEquals("just now · (open in another tab)", step.getSecondaryTextFor(items.get(2)));
        assertNull(step.getTooltipTextFor(items.get(2)), "the prompt is the title already");
        assertEquals("Start 'claude' in 'demo'", step.getTitle());
        assertTrue(step.isSpeedSearchEnabled());
    }

    @Test
    void choosingAnswersBeforeThePopupCloses() {
        final CompletableFuture<TrackingServices.Choice> answer = new CompletableFuture<>();
        final SessionPopupStep step = new SessionPopupStep("t", this.rows, answer);
        step.onChosen(step.getValues().get(1), true);
        assertEquals(TrackingServices.Choice.resume("6f1c2d3e-4a5b-4c6d-8e7f-000000000001"), answer.getNow(null));
        answer.complete(TrackingServices.Choice.cancel());
        assertEquals(TrackingServices.Choice.Kind.RESUME, answer.getNow(null).kind(), "the close does not overwrite the choice");

        assertEquals(TrackingServices.Choice.newSession(), SessionPopupStep.choice(step.getValues().get(0)));
    }

    @Test
    void noSessionsFoundIsSaidInTheList() {
        final SessionPopupStep step = new SessionPopupStep("t", List.of(), new CompletableFuture<>());
        final List<SessionPopupStep.Item> items = step.getValues();
        assertEquals(List.of(SessionPopupStep.NEW_SESSION, SessionPopupStep.NONE), items.stream().map(step::getTextFor).toList());
        assertEquals(false, step.isSelectable(items.get(1)));
    }

    @Test
    void whileLoadingOnlyNewSessionCanBeChosen() {
        final SessionPopupStep step = new SessionPopupStep("t", new CompletableFuture<>());
        final List<SessionPopupStep.Item> items = step.getValues();
        assertEquals(List.of(SessionPopupStep.NEW_SESSION, SessionPopupStep.LOADING), items.stream().map(step::getTextFor).toList());
        assertTrue(step.isSelectable(items.get(0)));
        assertEquals(false, step.isSelectable(items.get(1)));
        assertEquals(SessionPopupStep.SESSIONS, step.getSeparatorAbove(items.get(1)).getText());
    }
}
