/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import org.junit.jupiter.api.Test;


/**
 * {@link TabTearOff#windowOrigin}: the 800 × 600 torn-off window opens 20 left of and 50 above the drop
 * position, clamped into the visual bounds of the screen under the pointer — expected values hand-computed from
 * {@code x = max(minX, min(px - 20, maxX - 800))} and {@code y = max(minY, min(py - 50, maxY - 600))}.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class TabTearOffTest
{

    /* A 1920 × 1080 primary screen. */
    private static final Rectangle2D PRIMARY = new Rectangle2D(0, 0, 1920, 1080);


    @Test
    void aDropInsideTheScreenOpensTheWindowUpLeftOfThePointer()
    {
        assertThat(TabTearOff.windowOrigin(500, 400, PRIMARY)).isEqualTo(new Point2D(480, 350));
    }


    @Test
    void aDropNearTheTopLeftCornerKeepsTheWindowBelowTheMenuBar()
    {
        Rectangle2D belowMenuBar = new Rectangle2D(0, 25, 1920, 1055);

        assertThat(TabTearOff.windowOrigin(10, 30, belowMenuBar)).isEqualTo(new Point2D(0, 25));
    }


    @Test
    void aDropNearTheBottomRightCornerKeepsTheWholeWindowOnTheScreen()
    {
        assertThat(TabTearOff.windowOrigin(1900, 1070, PRIMARY)).isEqualTo(new Point2D(1120, 480));
    }


    @Test
    void aDropOnAScreenLeftOfThePrimaryKeepsItsNegativeCoordinates()
    {
        Rectangle2D leftScreen = new Rectangle2D(-1920, 0, 1920, 1080);

        assertThat(TabTearOff.windowOrigin(-1000, 300, leftScreen)).isEqualTo(new Point2D(-1020, 250));
    }


    @Test
    void aTabWhoseWindowDoesNotOpenReturnsToItsPlace()
    {
        JavaFxTestSupport.startToolkit();
        TabletPane pane = onFx(() -> new TabletPane(
                TabletEnvironment.builder(new InMemoryConfigStore(), new PlainTablet.Factory()).sceneFill(() -> {
                    throw new IllegalStateException("no fill");
                }).build()));
        try {
            onFx(() -> {
                Tablet first = pane.openTablet("chart", "Chart");
                Tablet second = pane.openTablet("help", "Help");
                pane.getSupport().setSourceTabPane(pane);
                pane.getSupport().setDraggedTab(first.getTab());

                TabTearOff.tearOff(pane, 100, 100);

                assertThat(pane.getTabs()).containsExactly(first.getTab(), second.getTab());
                assertThat(pane.windows()).containsExactly(pane);
                assertThat(first.getWindowId()).isEqualTo("win1");
            });
        } finally {
            pane.getSupport().shutdown();
        }
    }
}
