package io.github.lukashornych.hole.idea.session;

import io.github.lukashornych.hole.idea.agent.AgentKind;
import io.github.lukashornych.hole.idea.agent.AgentSessionSummary;
import io.github.lukashornych.hole.idea.hole.HoleSettingsResolveClient;
import io.github.lukashornych.hole.idea.process.CliRunner;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * What the manager needs for `hole settings resolve` and session tracking. The dialogs are blocking seams, so tests
 * script the user's answers.
 *
 * @param resolver    runs `hole settings resolve` with the environment of the start
 * @param preferences the stored consent per agent
 * @param consent     asks the user once per agent whether its sessions may be tracked
 * @param chooser     asks which session a start continues
 * @param resolveLikely whether the last probe found a Hole with `settings resolve`, without probing: the session
 *                      question may then open before the start has resolved anything
 */
public record TrackingServices(
    @NotNull SettingsResolver resolver,
    @NotNull Preferences preferences,
    @NotNull ConsentAsker consent,
    @NotNull SessionChooser chooser,
    @NotNull BooleanSupplier resolveLikely
) {

    /**
     * Services whose session question opens only once the sessions are known.
     */
    public TrackingServices(
        @NotNull SettingsResolver resolver, @NotNull Preferences preferences, @NotNull ConsentAsker consent,
        @NotNull SessionChooser chooser
    ) {
        this(resolver, preferences, consent, chooser, () -> false);
    }

    public TrackingServices {
        Objects.requireNonNull(resolver, "resolver");
        Objects.requireNonNull(preferences, "preferences");
        Objects.requireNonNull(consent, "consent");
        Objects.requireNonNull(chooser, "chooser");
        Objects.requireNonNull(resolveLikely, "resolveLikely");
    }

    /**
     * Returns services that resolve through the CLI but never ask: nothing is stored, the consent question is closed
     * (so nothing is tracked) and the session question starts a new session.
     */
    @NotNull
    public static TrackingServices withoutQuestions() {
        return new TrackingServices(SettingsResolver.CLI, new InMemoryPreferences(), kind -> ConsentAnswer.CLOSED,
            SessionChooser.answering((agentSpec, project, sessions, openElsewhere) -> Choice.newSession()));
    }

    /**
     * Runs `hole settings resolve`. Blocking.
     */
    @FunctionalInterface
    public interface SettingsResolver {

        /** Resolves through {@link HoleSettingsResolveClient} with the given environment. */
        SettingsResolver CLI = (executable, environment, agentSpec, projectDirectory) ->
            new HoleSettingsResolveClient(executable.toString(), new CliRunner(() -> environment)).resolve(agentSpec, projectDirectory);

        /**
         * @param executable       the probed `hole`
         * @param environment      the environment of the start
         * @param agentSpec        `agent` or `agent:profile`
         * @param projectDirectory the absolute project directory
         */
        @NotNull
        HoleSettingsResolveClient.Resolution resolve(
            @NotNull Path executable, @NotNull Map<String, String> environment, @NotNull String agentSpec,
            @NotNull Path projectDirectory
        );
    }

    /**
     * The user's answer per agent.
     */
    public interface Preferences {

        /**
         * Returns whether sessions of the agent may be tracked, {@code null} when the user was not asked yet.
         */
        @Nullable
        Boolean sessionTracking(@NotNull AgentKind kind);

        /**
         * Stores the answer.
         */
        void setSessionTracking(@NotNull AgentKind kind, boolean track);
    }

    /**
     * Preferences that live as long as the object (tests, and services without questions).
     */
    public static final class InMemoryPreferences implements Preferences {

        private final Map<AgentKind, Boolean> values = new EnumMap<>(AgentKind.class);

        @Nullable
        @Override
        public synchronized Boolean sessionTracking(@NotNull AgentKind kind) {
            return this.values.get(kind);
        }

        @Override
        public synchronized void setSessionTracking(@NotNull AgentKind kind, boolean track) {
            this.values.put(kind, track);
        }
    }

    /**
     * The answer to the consent question.
     */
    public enum ConsentAnswer {
        /** Track the agent's sessions; stored. */
        TRACK,
        /** Do not track them; stored. */
        NOT_NOW,
        /** The dialog was closed: not tracked for this start, nothing stored. */
        CLOSED
    }

    /**
     * Asks whether the sessions of an agent may be tracked. Blocking: waits for the user.
     */
    @FunctionalInterface
    public interface ConsentAsker {

        @NotNull
        ConsentAnswer ask(@NotNull AgentKind kind);
    }

    /**
     * Asks which session a start continues. Blocking: waits for the user.
     */
    @FunctionalInterface
    public interface SessionChooser {

        /**
         * Opens the question at once, still without sessions: <i>New Session</i> can be chosen while they load.
         *
         * @param agentSpec the agent spec of the start
         * @param project   the project folder name
         */
        @NotNull
        SessionQuestion open(@NotNull String agentSpec, @NotNull String project);

        /**
         * Returns a chooser whose question answers with {@code answer} once the sessions are offered.
         */
        @NotNull
        static SessionChooser answering(@NotNull Answer answer) {
            return (agentSpec, project) -> new SessionQuestion() {
                private Choice choice;

                @Override
                public synchronized void offer(@NotNull List<AgentSessionSummary> sessions, @NotNull Set<String> openElsewhere) {
                    this.choice = answer.choose(agentSpec, project, sessions, openElsewhere);
                }

                @Override
                public void dismiss() {
                }

                @Nullable
                @Override
                public synchronized Choice answered() {
                    return this.choice;
                }

                @NotNull
                @Override
                public synchronized Choice await() {
                    return this.choice == null ? Choice.cancel() : this.choice;
                }
            };
        }
    }

    /**
     * Answers the session question at once.
     */
    @FunctionalInterface
    public interface Answer {

        /**
         * @param agentSpec     the agent spec of the start
         * @param project       the project folder name
         * @param sessions      the sessions offered, newest first; never empty
         * @param openElsewhere sessions that are current in another tab of this project
         */
        @NotNull
        Choice choose(
            @NotNull String agentSpec, @NotNull String project, @NotNull List<AgentSessionSummary> sessions,
            @NotNull Set<String> openElsewhere
        );
    }

    /**
     * One open session question. Thread-safe; the start's background thread drives it.
     */
    public interface SessionQuestion {

        /**
         * Shows the sessions, newest first; an empty list says that none were found (<i>New Session</i> stays).
         *
         * @param openElsewhere sessions that are current in another tab of this project
         */
        void offer(@NotNull List<AgentSessionSummary> sessions, @NotNull Set<String> openElsewhere);

        /**
         * Closes the question without asking any more (nothing to offer, or the start ended); no-op once answered.
         * The close it causes is no answer: {@link #answered()} stays as it was.
         */
        void dismiss();

        /**
         * Returns the answer so far, {@code null} while the user has not chosen.
         */
        @Nullable
        Choice answered();

        /**
         * Waits for the answer; closing the question answers <i>Cancel</i>.
         */
        @NotNull
        Choice await();
    }

    /**
     * The answer of the session question.
     *
     * @param kind      what the user chose
     * @param sessionId the session for {@link Kind#RESUME}, {@code null} otherwise
     */
    public record Choice(@NotNull Kind kind, @Nullable String sessionId) {

        public enum Kind {
            /** Resume the selected session. */
            RESUME,
            /** Start a new session. */
            NEW,
            /** Start nothing. */
            CANCEL
        }

        @NotNull
        public static Choice resume(@NotNull String sessionId) {
            return new Choice(Kind.RESUME, sessionId);
        }

        @NotNull
        public static Choice newSession() {
            return new Choice(Kind.NEW, null);
        }

        @NotNull
        public static Choice cancel() {
            return new Choice(Kind.CANCEL, null);
        }
    }
}
