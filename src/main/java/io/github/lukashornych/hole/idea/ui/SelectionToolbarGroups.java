package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.Constraints;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;

/**
 * Puts <i>Send to Hole…</i> ({@code Hole.SendToHole}) into the IDE's floating selection toolbars. Their group ids
 * differ between IDE versions, and an {@code <add-to-group>} on a missing group is an error at every start, so the
 * groups are joined in code, by what exists:
 * <ul>
 *     <li>code toolbars: {@code Floating.CodeToolbar.Extensions} when it exists (2026.3; every code toolbar group
 *     includes it), and only there; otherwise {@code Floating.CodeToolbar} (2025.2);</li>
 *     <li>Markdown's toolbar: {@code Markdown.Toolbar.Floating}, unless it already includes
 *     {@code Floating.CodeToolbar.Extensions} (2026.3), which would draw the button twice.</li>
 * </ul>
 * Called by the customizers from the {@link ActionManager}'s constructor: everything goes through the manager handed
 * in — the short forms of {@code add} and {@code remove} would ask {@code ActionManager.getInstance()} for the
 * service that is still being built. Groups are asked by child ids, because a group may hold an action's stub instead
 * of the action. Stateless; no group is an error and nothing is logged.
 */
final class SelectionToolbarGroups {

    static final String ACTION = "Hole.SendToHole";
    static final String EXTENSIONS = "Floating.CodeToolbar.Extensions";
    static final String CODE = "Floating.CodeToolbar";
    static final String MARKDOWN = "Markdown.Toolbar.Floating";

    private SelectionToolbarGroups() {
    }

    static void joinCode(@NotNull ActionManager actions) {
        joinCode(actions, EXTENSIONS, CODE);
    }

    static void joinMarkdown(@NotNull ActionManager actions) {
        joinMarkdown(actions, MARKDOWN, EXTENSIONS);
    }

    /**
     * Removes the action from the code and the Markdown toolbar groups, wherever it is.
     */
    static void leave(@NotNull ActionManager actions) {
        leave(actions, EXTENSIONS, CODE, MARKDOWN);
    }

    static void leaveMarkdown(@NotNull ActionManager actions) {
        leave(actions, MARKDOWN);
    }

    /**
     * Last in {@code extensions} when it exists (the IDE's own entries add themselves first there), else first in
     * {@code code}, where 2026.3 puts {@code extensions}.
     */
    static void joinCode(@NotNull ActionManager actions, @NotNull String extensions, @NotNull String code) {
        if (actions.getAction(extensions) instanceof DefaultActionGroup group) {
            join(actions, group, Constraints.LAST);
        } else if (actions.getAction(code) instanceof DefaultActionGroup group) {
            join(actions, group, Constraints.FIRST);
        }
    }

    static void joinMarkdown(@NotNull ActionManager actions, @NotNull String markdown, @NotNull String extensions) {
        if (actions.getAction(markdown) instanceof DefaultActionGroup group && !contains(actions, group, extensions)) {
            join(actions, group, Constraints.FIRST);
        }
    }

    static void leave(@NotNull ActionManager actions, @NotNull String... groupIds) {
        for (String groupId : groupIds) {
            if (actions.getAction(groupId) instanceof DefaultActionGroup group) {
                for (AnAction child : group.getChildActionsOrStubs()) {
                    if (isHoleAction(actions, child)) {
                        group.remove(child, actions);
                    }
                }
            }
        }
    }

    private static void join(@NotNull ActionManager actions, @NotNull DefaultActionGroup group, @NotNull Constraints constraints) {
        final AnAction action = actions.getAction(ACTION);
        if (action != null && Arrays.stream(group.getChildActionsOrStubs()).noneMatch(child -> isHoleAction(actions, child))) {
            group.add(action, constraints, actions);
        }
    }

    /**
     * The action by its id, or by its class: on a dynamic unload the platform unregisters the plugin's actions before
     * it calls the customizers, so the id is gone by then while the instance is still in the group.
     */
    private static boolean isHoleAction(@NotNull ActionManager actions, @NotNull AnAction child) {
        return child instanceof SendToHoleAction || ACTION.equals(actions.getId(child));
    }

    private static boolean contains(@NotNull ActionManager actions, @NotNull DefaultActionGroup group, @NotNull String id) {
        for (AnAction child : group.getChildActionsOrStubs()) {
            if (id.equals(actions.getId(child))) {
                return true;
            }
        }
        return false;
    }
}
