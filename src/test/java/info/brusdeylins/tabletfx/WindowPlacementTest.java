/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import javafx.geometry.Rectangle2D;
import org.junit.jupiter.api.Test;


/**
 * {@link WindowPlacement}: maximized counts only while the window fills its screen — the macOS flag
 * sticks after an edge resize (JDK-8089765) — and a maximized, fullscreen or iconified window keeps
 * its normal bounds.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class WindowPlacementTest
{

    /* The owner's 49" screen: 5120 × 1440 points, visual bounds without menu bar and dock 5120 × 1368. */
    private static final List<Rectangle2D> SCREEN = List.of(new Rectangle2D(0, 25, 5120, 1368));

    private static final Rectangle2D NORMAL = new Rectangle2D(100, 100, 1792, 1048);

    private static final WindowPlacement LEFT_NORMAL = new WindowPlacement(NORMAL, false, false);

    /* A laptop screen alone, after the 49" screen the placements were saved on is gone. */
    private static final Rectangle2D LAPTOP = new Rectangle2D(0, 0, 1512, 982);


    @Test
    void aMaximizedWindowFillingItsScreenStaysMaximizedAndKeepsItsNormalBounds()
    {
        WindowPlacement placement = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(0, 25, 5120, 1368), true, false, false, SCREEN);

        assertThat(placement).isEqualTo(new WindowPlacement(NORMAL, true, false));
    }


    @Test
    void aStuckMaximizedFlagAt1792x1048CountsAsNormalWithThatSize()
    {
        Rectangle2D resized = new Rectangle2D(200, 150, 1792, 1048);

        WindowPlacement placement = WindowPlacement
                .of(new WindowPlacement(NORMAL, true, false), resized, true, false, false, SCREEN);

        assertThat(placement).isEqualTo(new WindowPlacement(resized, false, false));
    }


    @Test
    void fullscreenStaysFullscreenAndKeepsTheNormalBoundsAndTheMaximizedStateBeforeIt()
    {
        WindowPlacement maximized = new WindowPlacement(NORMAL, true, false);

        WindowPlacement placement = WindowPlacement
                .of(maximized, new Rectangle2D(0, 0, 5120, 1440), false, true, false, SCREEN);

        assertThat(placement).isEqualTo(new WindowPlacement(NORMAL, true, true));
    }


    @Test
    void anIconifiedWindowKeepsItsPlacement()
    {
        WindowPlacement placement = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(-32000, -32000, 160, 28), false, false, true, SCREEN);

        assertThat(placement).isSameAs(LEFT_NORMAL);
    }


    /* Windows maximizes a window over its screen by the width of its invisible resize border. */
    @Test
    void aMaximizedWindowOverhangingItsScreenCountsAsMaximized()
    {
        List<Rectangle2D> screen = List.of(new Rectangle2D(0, 0, 1920, 1040));

        WindowPlacement placement = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(-8, -8, 1936, 1056), true, false, false, screen);

        assertThat(placement.maximized()).isTrue();
    }


    @Test
    void theToleranceIsEightLogicalPixels()
    {
        WindowPlacement within = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(0, 25, 5112, 1360), true, false, false, SCREEN);
        WindowPlacement beyond = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(0, 25, 5111, 1368), true, false, false, SCREEN);

        assertThat(within.maximized()).isTrue();
        assertThat(beyond.maximized()).isFalse();
    }


    /* A zoomed window dragged up at its bottom edge (JDK-8089765) keeps its full width. */
    @Test
    void theHeightToleranceIsEightLogicalPixelsToo()
    {
        WindowPlacement within = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(0, 25, 5120, 1360), true, false, false, SCREEN);
        WindowPlacement beyond = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(0, 25, 5120, 1359), true, false, false, SCREEN);

        assertThat(within.maximized()).isTrue();
        assertThat(beyond.maximized()).isFalse();
    }


    /*
     * A 1920 × 1040 screen left of a 2560 × 1415 one: the window belongs to the screen it overlaps most —
     * the left-sized window overlaps the left screen by 20 px, whose size it would fill.
     */
    @Test
    void theScreenOverlappedMostDecides()
    {
        List<Rectangle2D> screens = List
                .of(new Rectangle2D(0, 0, 1920, 1040), new Rectangle2D(1920, 25, 2560, 1415));

        WindowPlacement fillsRight = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(1910, 25, 2560, 1415), true, false, false, screens);
        WindowPlacement leftSizedOnRight = WindowPlacement
                .of(LEFT_NORMAL, new Rectangle2D(1900, 25, 1920, 1040), true, false, false, screens);

        assertThat(fillsRight.maximized()).isTrue();
        assertThat(leftSizedOnRight.maximized()).isFalse();
    }


    @Test
    void aWindowOnNoScreenCountsAsNormal()
    {
        Rectangle2D reported = new Rectangle2D(0, 25, 5120, 1368);

        WindowPlacement placement = WindowPlacement.of(LEFT_NORMAL, reported, true, false, false, List.of());

        assertThat(placement).isEqualTo(new WindowPlacement(reported, false, false));
    }


    @Test
    void aPlacementOnAScreenStaysAsItIs()
    {
        WindowPlacement maximized = new WindowPlacement(NORMAL, true, false);

        assertThat(maximized.onScreens(List.of(LAPTOP), LAPTOP)).isSameAs(maximized);
    }


    @Test
    void aPlacementOffAllScreensIsCenteredOnThePrimaryAndKeepsItsState()
    {
        WindowPlacement offScreen = new WindowPlacement(new Rectangle2D(3000, 100, 801, 600), true, false);

        WindowPlacement placement = offScreen.onScreens(List.of(LAPTOP), LAPTOP);

        assertThat(placement).isEqualTo(new WindowPlacement(new Rectangle2D(355, 191, 801, 600), true, false));
    }


    @Test
    void aPlacementLargerThanThePrimaryGoesToItsTopLeftCorner()
    {
        WindowPlacement offScreen = new WindowPlacement(new Rectangle2D(3000, 100, 1792, 1048), false, false);

        WindowPlacement placement = offScreen.onScreens(List.of(LAPTOP), LAPTOP);

        assertThat(placement.normal()).isEqualTo(new Rectangle2D(0, 0, 1792, 1048));
    }


    @Test
    void aTinyPlacementGrowsToTheMinimumSize()
    {
        WindowPlacement tiny = new WindowPlacement(new Rectangle2D(100, 100, 20, 20), false, false);

        WindowPlacement placement = tiny.onScreens(List.of(LAPTOP), LAPTOP);

        assertThat(placement.normal())
                .isEqualTo(new Rectangle2D(100, 100, WindowPlacement.MIN_WIDTH, WindowPlacement.MIN_HEIGHT));
    }
}
