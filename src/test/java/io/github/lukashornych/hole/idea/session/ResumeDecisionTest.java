package io.github.lukashornych.hole.idea.session;

import org.junit.jupiter.api.Test;

import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Which session a launch resumes, every branch.
 */
class ResumeDecisionTest {

    private static final String ID = "6f1c2d3e-4a5b-4c6d-8e7f-000000000001";
    private static final String OTHER = "6f1c2d3e-4a5b-4c6d-8e7f-000000000002";
    private static final Predicate<String> CONVERSATION = id -> true;
    private static final Predicate<String> NO_CONVERSATION = id -> false;

    @Test
    void newSessionResumesNothing() {
        assertNull(ResumeDecision.resumeId(ResumePolicy.newSession(), ID, false, CONVERSATION));
    }

    @Test
    void chosenSessionIsResumedAsChosen() {
        assertEquals(OTHER, ResumeDecision.resumeId(ResumePolicy.resume(OTHER), ID, true, NO_CONVERSATION));
    }

    @Test
    void continueResumesTheExitedSessionWhenItIsAConversation() {
        assertEquals(ID, ResumeDecision.resumeId(ResumePolicy.continueCurrent(), ID, false, CONVERSATION));
        assertNull(ResumeDecision.resumeId(ResumePolicy.continueCurrent(), ID, false, NO_CONVERSATION));
    }

    @Test
    void continueStartsNewWithoutASessionOrAfterAFailedResume() {
        assertNull(ResumeDecision.resumeId(ResumePolicy.continueCurrent(), null, false, CONVERSATION));
        assertNull(ResumeDecision.resumeId(ResumePolicy.continueCurrent(), ID, true, CONVERSATION));
    }
}
