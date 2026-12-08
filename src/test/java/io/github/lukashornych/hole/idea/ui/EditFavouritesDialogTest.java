package io.github.lukashornych.hole.idea.ui;

import io.github.lukashornych.hole.idea.model.Favourite;
import io.github.lukashornych.hole.idea.model.FavouriteScope;
import io.github.lukashornych.hole.idea.model.SandboxConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Swing-free parts of the Edit Favourites dialog: validation of all favourites on OK and the group captions.
 */
class EditFavouritesDialogTest {

    private static final Favourite VALID = new Favourite("Research", FavouriteScope.PROJECT, SandboxConfig.defaults());

    @Test
    void allValidFavouritesPass() {
        assertEquals(-1, EditFavouritesDialog.firstInvalid(List.of(VALID, VALID.withName("Other"))));
        assertEquals(-1, EditFavouritesDialog.firstInvalid(List.of()));
    }

    @Test
    void firstInvalidFavouriteIsFoundWhereverItIs() {
        // regression: only the selected favourite was validated on OK
        final Favourite badProfile = new Favourite("Bad profile", FavouriteScope.GLOBAL, SandboxConfig.defaults().withProfile("Not Valid"));
        final Favourite unnamed = VALID.withName(" ");
        assertEquals(2, EditFavouritesDialog.firstInvalid(List.of(VALID, VALID, badProfile, unnamed)));
        assertEquals(1, EditFavouritesDialog.firstInvalid(List.of(VALID, unnamed, badProfile)));
    }

    @Test
    void invalidAgentIsFound() {
        final Favourite badAgent = new Favourite("Agent", FavouriteScope.PROJECT, SandboxConfig.defaults().withAgent(""));
        assertEquals(0, EditFavouritesDialog.firstInvalid(List.of(badAgent, VALID)));
    }

    @Test
    void configProjectPathCannotMakeAFavouriteInvalid() {
        // the config of a favourite always holds `.`: a `~user` path in it is dropped
        final SandboxConfig tilde = SandboxConfig.defaults().withProjectPath("~bob/work");
        assertEquals(-1, EditFavouritesDialog.firstInvalid(List.of(new Favourite("Tilde", FavouriteScope.PROJECT, tilde))));
    }

    @Test
    void storedProjectPathIsValidatedWhenNotEmpty() {
        assertEquals(-1, EditFavouritesDialog.firstInvalid(List.of(VALID.withProjectPath("~/work/acme-cms"), VALID.withProjectPath("."),
            VALID.withProjectPath(""))));
        assertEquals(1, EditFavouritesDialog.firstInvalid(List.of(VALID, VALID.withProjectPath("~bob/work"))));
    }

    @Test
    void copyKeepsTheStoredProjectPath() {
        assertEquals("../acme-cms-worktree", VALID.withProjectPath("../acme-cms-worktree").withName("Research (copy)").projectPath());
    }

    @Test
    void pathHintWarnsAboutRoamingOnlyForAllProjects() {
        assertTrue(EditFavouritesDialog.pathHint(FavouriteScope.GLOBAL).contains("Settings Sync"));
        assertFalse(EditFavouritesDialog.pathHint(FavouriteScope.PROJECT).contains("Settings Sync"));
        assertTrue(EditFavouritesDialog.pathHint(FavouriteScope.PROJECT).contains("Empty: choose the project root"));
    }

    @Test
    void captionAboveTheFirstRowOfEachScope() {
        final List<FavouriteScope> scopes = List.of(FavouriteScope.PROJECT, FavouriteScope.PROJECT, FavouriteScope.GLOBAL);
        assertEquals("This project", EditFavouritesDialog.captionAbove(scopes, 0));
        assertNull(EditFavouritesDialog.captionAbove(scopes, 1));
        assertEquals("All projects", EditFavouritesDialog.captionAbove(scopes, 2));
        assertEquals("All projects", EditFavouritesDialog.captionAbove(List.of(FavouriteScope.GLOBAL), 0));
    }
}
