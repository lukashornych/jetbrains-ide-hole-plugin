package io.github.lukashornych.hole.idea.ui;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.impl.DynamicActionConfigurationCustomizer;
import org.jetbrains.annotations.NotNull;

/**
 * Joins <i>Send to Hole…</i> to the floating code toolbar of the running IDE ({@link SelectionToolbarGroups}). Runs
 * inside the {@link ActionManager}'s constructor: no work beyond the given manager.
 */
public final class CodeToolbarCustomizer implements DynamicActionConfigurationCustomizer {

    @Override
    public void registerActions(@NotNull ActionManager actionManager) {
        SelectionToolbarGroups.joinCode(actionManager);
    }

    @Override
    public void unregisterActions(@NotNull ActionManager actionManager) {
        SelectionToolbarGroups.leave(actionManager);
    }
}
