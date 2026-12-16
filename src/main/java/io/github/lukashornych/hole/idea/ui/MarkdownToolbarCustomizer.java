package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.impl.DynamicActionConfigurationCustomizer;
import org.jetbrains.annotations.NotNull;

/**
 * Joins <i>Send to Hole…</i> to Markdown's floating toolbar when it does not reach the code toolbar's group already
 * ({@link SelectionToolbarGroups}). Registered by the optional {@code hole-markdown.xml}; it must name no Markdown
 * class, only the group id, so the build needs no Markdown plugin.
 */
public final class MarkdownToolbarCustomizer implements DynamicActionConfigurationCustomizer {

    @Override
    public void registerActions(@NotNull ActionManager actionManager) {
        SelectionToolbarGroups.joinMarkdown(actionManager);
    }

    @Override
    public void unregisterActions(@NotNull ActionManager actionManager) {
        SelectionToolbarGroups.leaveMarkdown(actionManager);
    }
}
