package io.github.lukashornych.hole.idea.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The question of Save as Favourite….
 */
class NewSandboxDialogTest {

    @Test
    void saveAsFavouriteQuestionNamesThePath() {
        assertEquals("Store the project path '.' in the favourite? It will always start there. Otherwise the location is "
            + "chosen at every start.", NewSandboxDialog.saveAsFavouriteQuestion("."));
    }
}
