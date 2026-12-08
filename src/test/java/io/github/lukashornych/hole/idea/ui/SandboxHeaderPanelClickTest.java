package io.github.lukashornych.hole.idea.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SandboxHeaderPanelClickTest {

    @Test
    void pillClickCountsWhenThePointerMovesSlightlyBetweenPressAndRelease() {
        final JLabel pill = pill();
        final AtomicInteger clicks = new AtomicInteger();
        SandboxHeaderPanel.onClick(pill, () -> true, clicks::incrementAndGet);

        // AWT generates no MOUSE_CLICKED for a press and release at different points
        press(pill, 10, 5, 0L);
        release(pill, 12, 6, 50L);

        assertEquals(1, clicks.get());
    }

    @Test
    void everyFastClickToggles() {
        final JLabel pill = pill();
        final AtomicBoolean on = new AtomicBoolean();
        SandboxHeaderPanel.onClick(pill, () -> true, () -> on.set(!on.get()));

        for (int i = 0; i < 3; i++) {
            press(pill, 10, 5, i * 100L);
            release(pill, 11, 5, i * 100L + 30);
        }

        assertEquals(true, on.get());
    }

    @Test
    void disabledPillIgnoresClicks() {
        final JLabel pill = pill();
        final AtomicInteger clicks = new AtomicInteger();
        SandboxHeaderPanel.onClick(pill, () -> false, clicks::incrementAndGet);

        press(pill, 10, 5, 0L);
        release(pill, 10, 5, 30L);

        assertEquals(0, clicks.get());
    }

    private static JLabel pill() {
        final JLabel pill = new JLabel("RESTRICTED");
        pill.setBounds(0, 0, 80, 16);
        return pill;
    }

    private static void press(JLabel pill, int x, int y, long when) {
        pill.dispatchEvent(new MouseEvent(pill, MouseEvent.MOUSE_PRESSED, when, InputEvent.BUTTON1_DOWN_MASK, x, y, 1, false, MouseEvent.BUTTON1));
    }

    private static void release(JLabel pill, int x, int y, long when) {
        pill.dispatchEvent(new MouseEvent(pill, MouseEvent.MOUSE_RELEASED, when, 0, x, y, 1, false, MouseEvent.BUTTON1));
    }
}
