package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Which floating toolbar groups <i>Send to Hole…</i> joins. The baseline is the real {@link ActionManager} after the
 * plugin loaded; every other case runs on stand-in groups under test ids, because the real ids differ between the IDE
 * versions the suite runs on (2026.3 has {@code Floating.CodeToolbar.Extensions}, 2025.2 does not), and Markdown's
 * group has a different shape in each.
 */
public class SelectionToolbarGroupsTest extends BasePlatformTestCase {

    private static final String EXTENSIONS = "Hole.Test.Floating.Extensions";
    private static final String CODE = "Hole.Test.Floating.Code";
    private static final String MARKDOWN = "Hole.Test.Floating.Markdown";
    private static final String MISSING = "Hole.Test.Floating.Missing";

    private final List<String> registered = new ArrayList<>();

    @Override
    protected void tearDown() throws Exception {
        try {
            final ActionManager actions = ActionManager.getInstance();
            SelectionToolbarGroups.leave(actions, EXTENSIONS, CODE, MARKDOWN);
            for (String id : this.registered) {
                actions.unregisterAction(id);
            }
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testTheCustomizerJoinedExactlyOneCodeToolbarGroupOfThisIde() {
        final ActionManager actions = ActionManager.getInstance();
        assertInstanceOf(actions.getAction(SelectionToolbarGroups.CODE), DefaultActionGroup.class);

        final boolean extensions = actions.getAction(SelectionToolbarGroups.EXTENSIONS) instanceof DefaultActionGroup;
        assertShape("Floating.CodeToolbar.Extensions exists", extensions);
        final String expected = extensions ? SelectionToolbarGroups.EXTENSIONS : SelectionToolbarGroups.CODE;
        // 2026.3: the group every code toolbar includes; 2025.2: the code toolbar itself
        assertTrue(expected, holdsAction(actions, expected));
        if (extensions) {
            assertFalse("not also in the code toolbar directly", holdsAction(actions, SelectionToolbarGroups.CODE));
            assertEquals("last in Extensions", SelectionToolbarGroups.ACTION, lastId(actions, SelectionToolbarGroups.EXTENSIONS));
        } else {
            assertEquals("first in the code toolbar", SelectionToolbarGroups.ACTION, firstId(actions, SelectionToolbarGroups.CODE));
        }
    }

    public void testTheMarkdownToolbarShowsTheButtonExactlyOnce() {
        // the bundled Markdown plugin is loaded in tests, so its optional descriptor and customizer ran
        final ActionManager actions = ActionManager.getInstance();
        assertInstanceOf(actions.getAction(SelectionToolbarGroups.MARKDOWN), DefaultActionGroup.class);

        final boolean reachesExtensions = Arrays.stream(children(actions, SelectionToolbarGroups.MARKDOWN))
            .map(actions::getId).anyMatch(SelectionToolbarGroups.EXTENSIONS::equals);
        assertShape("Markdown's toolbar includes Extensions", reachesExtensions);
        if (reachesExtensions) {
            // 2026.3: the button comes through Extensions; a direct join would draw it twice
            assertTrue(holdsAction(actions, SelectionToolbarGroups.EXTENSIONS));
            assertFalse(holdsAction(actions, SelectionToolbarGroups.MARKDOWN));
        } else {
            // 2025.2: Markdown's own actions only
            assertEquals("first", SelectionToolbarGroups.ACTION, firstId(actions, SelectionToolbarGroups.MARKDOWN));
            assertEquals(1, ids(actions, SelectionToolbarGroups.MARKDOWN).size());
        }
    }

    public void testTheCustomizersLeaveAndJoinTheRealGroupsAgain() {
        // leaving and joining while the action stays registered (the real unload order is in
        // testLeaveAfterTheActionWasUnregisteredRemovesTheInstance); the ActionManager is shared, so the start-up
        // state is restored
        final ActionManager actions = ActionManager.getInstance();
        final List<String> real = List.of(SelectionToolbarGroups.EXTENSIONS, SelectionToolbarGroups.CODE, SelectionToolbarGroups.MARKDOWN);
        try {
            SelectionToolbarGroups.leave(actions);
            for (String id : real) {
                if (actions.getAction(id) instanceof DefaultActionGroup) {
                    assertFalse(id, holdsAction(actions, id));
                }
            }
        } finally {
            SelectionToolbarGroups.joinCode(actions);
            SelectionToolbarGroups.joinMarkdown(actions);
            SelectionToolbarGroups.joinCode(actions);
            SelectionToolbarGroups.joinMarkdown(actions);
        }
        int held = 0;
        for (String id : real) {
            if (actions.getAction(id) instanceof DefaultActionGroup) {
                held += ids(actions, id).size();
            }
        }
        // one code toolbar group, plus Markdown's own group only where it does not include Extensions (2025.2)
        final boolean extensions = actions.getAction(SelectionToolbarGroups.EXTENSIONS) instanceof DefaultActionGroup;
        assertEquals(extensions ? 1 : 2, held);
        testTheCustomizerJoinedExactlyOneCodeToolbarGroupOfThisIde();
        testTheMarkdownToolbarShowsTheButtonExactlyOnce();
    }

    public void testLeaveAfterTheActionWasUnregisteredRemovesTheInstance() {
        // a dynamic unload unregisters the plugin's actions first, then calls unregisterActions: the instance in the
        // group has no id any more. Unregistering the real action would also take it out of the XML menus for the
        // rest of the JVM, so an instance that was never registered stands in for it.
        final ActionManager actions = ActionManager.getInstance();
        final SendToHoleAction unregistered = new SendToHoleAction();
        assertNull(actions.getId(unregistered));
        final DefaultActionGroup extensions = group(EXTENSIONS);
        final DefaultActionGroup markdown = group(MARKDOWN);
        extensions.add(unregistered, actions);
        markdown.add(unregistered, actions);

        SelectionToolbarGroups.leave(actions, EXTENSIONS, CODE, MARKDOWN);

        for (DefaultActionGroup group : List.of(extensions, markdown)) {
            assertFalse(Arrays.stream(group.getChildActionsOrStubs()).anyMatch(SendToHoleAction.class::isInstance));
        }
    }

    public void testWithExtensionsTheActionJoinsItAndNothingElse() {
        final ActionManager actions = ActionManager.getInstance();
        final DefaultActionGroup extensions = group(EXTENSIONS);
        extensions.add(Separator.create(), actions);
        group(CODE);

        SelectionToolbarGroups.joinCode(actions, EXTENSIONS, CODE);

        assertTrue(holdsAction(actions, EXTENSIONS));
        assertEquals("last", SelectionToolbarGroups.ACTION, lastId(actions, EXTENSIONS));
        assertFalse(holdsAction(actions, CODE));
    }

    public void testWithoutExtensionsTheActionJoinsTheCodeToolbarFirst() {
        final ActionManager actions = ActionManager.getInstance();
        group(CODE).add(Separator.create(), actions);

        SelectionToolbarGroups.joinCode(actions, MISSING, CODE);

        assertEquals(SelectionToolbarGroups.ACTION, firstId(actions, CODE));
    }

    public void testWithNeitherGroupNothingHappens() {
        SelectionToolbarGroups.joinCode(ActionManager.getInstance(), MISSING, MISSING + ".Code");
    }

    public void testAMarkdownToolbarWithoutExtensionsIsJoined() {
        // the 2025.2 shape: Markdown's own actions only
        final ActionManager actions = ActionManager.getInstance();
        group(MARKDOWN).add(Separator.create(), actions);
        group(EXTENSIONS);

        SelectionToolbarGroups.joinMarkdown(actions, MARKDOWN, EXTENSIONS);

        assertEquals("first", SelectionToolbarGroups.ACTION, firstId(actions, MARKDOWN));
    }

    public void testAMarkdownToolbarThatIncludesExtensionsIsNotJoinedAgain() {
        // the 2026.3 shape: the button comes through Extensions; a second join would draw it twice
        final ActionManager actions = ActionManager.getInstance();
        final DefaultActionGroup extensions = group(EXTENSIONS);
        group(MARKDOWN).add(extensions, actions);

        SelectionToolbarGroups.joinCode(actions, EXTENSIONS, CODE);
        SelectionToolbarGroups.joinMarkdown(actions, MARKDOWN, EXTENSIONS);

        assertTrue(holdsAction(actions, EXTENSIONS));
        assertFalse(holdsAction(actions, MARKDOWN));
    }

    public void testWithoutAMarkdownToolbarNothingHappens() {
        group(EXTENSIONS);

        SelectionToolbarGroups.joinMarkdown(ActionManager.getInstance(), MISSING, EXTENSIONS);
    }

    public void testJoiningTwiceAddsOnceAndLeavingRemovesEverywhere() {
        final ActionManager actions = ActionManager.getInstance();
        group(EXTENSIONS);
        group(MARKDOWN);

        SelectionToolbarGroups.joinCode(actions, EXTENSIONS, CODE);
        SelectionToolbarGroups.joinCode(actions, EXTENSIONS, CODE);
        SelectionToolbarGroups.joinMarkdown(actions, MARKDOWN, EXTENSIONS);
        SelectionToolbarGroups.joinMarkdown(actions, MARKDOWN, EXTENSIONS);
        assertEquals(1, ids(actions, EXTENSIONS).size());
        assertEquals(1, ids(actions, MARKDOWN).size());

        SelectionToolbarGroups.leave(actions, EXTENSIONS, CODE, MARKDOWN);
        assertFalse(holdsAction(actions, EXTENSIONS));
        assertFalse(holdsAction(actions, MARKDOWN));
        // harmless when it is in none, and for a group that does not exist
        SelectionToolbarGroups.leave(actions, EXTENSIONS, CODE, MARKDOWN, MISSING);
    }

    /**
     * The two IDE versions the suite runs on: 2025.2 has the old shape, 2026.3 the new one; builds in between are
     * not asserted.
     */
    private static void assertShape(@NotNull String what, boolean newShape) {
        final int baseline = ApplicationInfo.getInstance().getBuild().getBaselineVersion();
        if (baseline <= 252) {
            assertFalse(what + " on " + baseline, newShape);
        } else if (baseline >= 263) {
            assertTrue(what + " on " + baseline, newShape);
        }
    }

    /**
     * Registers an empty stand-in group, unregistered after the test.
     */
    @NotNull
    private DefaultActionGroup group(@NotNull String id) {
        final DefaultActionGroup group = new DefaultActionGroup();
        ActionManager.getInstance().registerAction(id, group);
        this.registered.add(id);
        return group;
    }

    private static boolean holdsAction(@NotNull ActionManager actions, @NotNull String groupId) {
        return ids(actions, groupId).contains(SelectionToolbarGroups.ACTION);
    }

    @NotNull
    private static String firstId(@NotNull ActionManager actions, @NotNull String groupId) {
        return String.valueOf(actions.getId(children(actions, groupId)[0]));
    }

    @NotNull
    private static String lastId(@NotNull ActionManager actions, @NotNull String groupId) {
        final AnAction[] children = children(actions, groupId);
        return String.valueOf(actions.getId(children[children.length - 1]));
    }

    @NotNull
    private static List<String> ids(@NotNull ActionManager actions, @NotNull String groupId) {
        return Arrays.stream(children(actions, groupId)).map(actions::getId).filter(SelectionToolbarGroups.ACTION::equals).toList();
    }

    private static AnAction @NotNull [] children(@NotNull ActionManager actions, @NotNull String groupId) {
        final AnAction group = actions.getAction(groupId);
        assertInstanceOf(group, DefaultActionGroup.class);
        // the group may hold stubs: compare ids
        return ((DefaultActionGroup) group).getChildActionsOrStubs();
    }
}
