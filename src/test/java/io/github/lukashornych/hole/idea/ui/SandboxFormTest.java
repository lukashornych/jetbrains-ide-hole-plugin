package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.model.SandboxConfig;
import org.junit.jupiter.api.Test;

import javax.swing.DefaultComboBoxModel;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The combo suggestions are replaced only when they changed: the debounced checks run after every keystroke, and a
 * new model closes the dropdown and resets the caret. An optional project path (Edit Favourites) is kept as typed and
 * may be empty, which has no project path problems.
 */
class SandboxFormTest {

    @Test
    void previewShowsTheBuiltinVariablesOnlyOnceTheChecksKnowTheSettings() {
        final SandboxConfig claude = SandboxConfig.defaults();
        assertEquals(List.of(), SandboxForm.previewEnvironment(claude, null));
        assertEquals(List.of(), SandboxForm.previewEnvironment(claude, checks(null)), "Hole without --env");
        assertEquals(List.of("CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1"), SandboxForm.previewEnvironment(claude, checks(Set.of())));
        assertEquals(List.of(), SandboxForm.previewEnvironment(claude, checks(Set.of("CLAUDE_CODE_DISABLE_MOUSE_CLICKS"))));
        assertEquals(List.of(), SandboxForm.previewEnvironment(claude.withAgent("codex"), checks(Set.of())));
    }

    private static FormChecks checks(Set<String> settingsVariables) {
        return new FormChecks(".", null, false, null, false, null, Set.of(), List.of(), List.of(), false, settingsVariables);
    }

    @Test
    void unchangedSuggestionsKeepTheModel() {
        // regression: the model was rebuilt after every keystroke
        final DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>(new String[]{"", "research", "work"});
        assertFalse(SandboxForm.shouldReplaceItems(SandboxForm.items(model), List.of("", "research", "work")));
    }

    @Test
    void changedSuggestionsReplaceTheModel() {
        final List<String> current = List.of("claude", "codex");
        assertTrue(SandboxForm.shouldReplaceItems(current, List.of("claude", "codex", "my-agent")));
        assertTrue(SandboxForm.shouldReplaceItems(current, List.of("claude")));
        assertTrue(SandboxForm.shouldReplaceItems(current, List.of("codex", "claude")), "order is shown, so it counts");
    }

    @Test
    void itemsOfModel() {
        assertEquals(List.of("a", "b"), SandboxForm.items(new DefaultComboBoxModel<>(new String[]{"a", "b"})));
        assertEquals(List.of(), SandboxForm.items(new DefaultComboBoxModel<>()));
    }

    @Test
    void requiredProjectPathIsNormalised() {
        assertEquals("/home/user/work", SandboxForm.projectPath(SandboxForm.PathMode.REQUIRED, " ~/work ", "/home/user"));
        assertEquals("../other", SandboxForm.projectPath(SandboxForm.PathMode.REQUIRED, "../other", "/home/user"));
        assertEquals("/home/user/work", SandboxForm.effectiveProjectPath(SandboxForm.PathMode.REQUIRED, "~/work", "/home/user"));
    }

    @Test
    void optionalProjectPathIsKeptAsTyped() {
        assertEquals("", SandboxForm.projectPath(SandboxForm.PathMode.OPTIONAL, "  ", "/home/user"), "blank: choose at start");
        assertEquals("~/work", SandboxForm.projectPath(SandboxForm.PathMode.OPTIONAL, " ~/work ", "/home/user"),
            "stored unexpanded, the start expands it");
        assertEquals(".", SandboxForm.effectiveProjectPath(SandboxForm.PathMode.OPTIONAL, "", "/home/user"),
            "the preview and the checks use the project root");
        assertEquals("/home/user/work", SandboxForm.effectiveProjectPath(SandboxForm.PathMode.OPTIONAL, "~/work", "/home/user"));
    }

    @Test
    void projectPathProblemsUnlessAnOptionalPathIsBlank() {
        final SandboxConfig config = SandboxConfig.defaults().withProjectPath("~bob/work").withAgent("");
        assertEquals(
            List.of(SandboxFormValidator.Field.AGENT, SandboxFormValidator.Field.PROJECT_PATH),
            fields(SandboxForm.problems(SandboxForm.PathMode.REQUIRED, "~bob/work", config, null))
        );
        assertEquals(
            List.of(SandboxFormValidator.Field.AGENT, SandboxFormValidator.Field.PROJECT_PATH),
            fields(SandboxForm.problems(SandboxForm.PathMode.OPTIONAL, "~bob/work", config, null)),
            "a non-blank optional path is validated"
        );
        assertEquals(
            List.of(SandboxFormValidator.Field.AGENT),
            fields(SandboxForm.problems(SandboxForm.PathMode.OPTIONAL, " ", config, null))
        );
        assertEquals(List.of(), fields(SandboxForm.problems(SandboxForm.PathMode.OPTIONAL, "~/work",
            SandboxConfig.defaults().withProjectPath("/home/user/work"), null)), "`~/` is validated expanded");
    }

    private static List<SandboxFormValidator.Field> fields(List<SandboxFormValidator.Problem> problems) {
        return problems.stream().map(SandboxFormValidator.Problem::field).toList();
    }
}
