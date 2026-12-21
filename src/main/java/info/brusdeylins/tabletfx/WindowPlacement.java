/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.List;
import javafx.geometry.Rectangle2D;


/**
 * How a window is persisted: its normal bounds and, apart from them, its state. Maximized counts only
 * while the window also fills its screen — macOS keeps {@code Stage.isMaximized()} set after a zoomed
 * window was resized at its edge (JDK-8089765) — and a maximized or fullscreen window keeps its normal
 * bounds, so restoring it normal again brings back the size the user left.
 *
 * @param normal     the bounds the window takes when neither maximized nor fullscreen
 * @param maximized  whether the window is effectively maximized
 * @param fullscreen whether the window is fullscreen
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
record WindowPlacement(Rectangle2D normal, boolean maximized, boolean fullscreen) {

    /** How far a maximized window may fall short of its screen's visual bounds, in logical px. */
    static final double FILL_TOLERANCE = 8;

    /** The smallest normal width a restored window gets, in logical px — a narrower one is unusable. */
    static final double MIN_WIDTH = 100;

    /** The smallest normal height a restored window gets, in logical px — a lower one is unusable. */
    static final double MIN_HEIGHT = 50;


    /**
     * The placement after the window reported its state anew.
     *
     * @param previous     the placement so far, whose normal bounds an iconified, fullscreen or maximized
     *                         window keeps
     * @param reported     the bounds the window reports now
     * @param maximized    the maximized flag the window reports — on macOS possibly stale
     * @param fullscreen   the fullscreen flag the window reports
     * @param iconified    the iconified flag the window reports
     * @param visualBounds the visual bounds of the screens the reported bounds intersect
     * @return the effective placement
     */
    static WindowPlacement of(
            WindowPlacement previous,
            Rectangle2D reported,
            boolean maximized,
            boolean fullscreen,
            boolean iconified,
            List<Rectangle2D> visualBounds)
    {
        if (iconified)
            return previous;
        if (fullscreen)
            return new WindowPlacement(previous.normal(), previous.maximized(), true);
        if (maximized && fillsScreen(reported, visualBounds))
            return new WindowPlacement(previous.normal(), true, false);
        return new WindowPlacement(reported, false, false);
    }


    /**
     * This placement brought onto the screens connected now, so a persisted window never opens off-screen:
     * its normal bounds grow to at least {@link #MIN_WIDTH} × {@link #MIN_HEIGHT} and, if they then intersect
     * none of the screens, are centered on the primary screen — at its top left corner if larger. The state
     * stays.
     *
     * @param screenBounds the bounds of the screens connected now
     * @param primary      the bounds of the primary screen
     * @return the placement on the screens — this one if it is on them already
     */
    WindowPlacement onScreens(List<Rectangle2D> screenBounds, Rectangle2D primary)
    {
        double width = Math.max(normal.getWidth(), MIN_WIDTH);
        double height = Math.max(normal.getHeight(), MIN_HEIGHT);
        Rectangle2D bounds = new Rectangle2D(normal.getMinX(), normal.getMinY(), width, height);
        if (screenBounds.stream().noneMatch(bounds::intersects)) {
            double x = primary.getMinX() + Math.floor((primary.getWidth() - width) / 2);
            double y = primary.getMinY() + Math.floor((primary.getHeight() - height) / 2);
            bounds = new Rectangle2D(
                    Math.max(primary.getMinX(), Math.min(x, primary.getMaxX() - width)),
                    Math.max(primary.getMinY(), Math.min(y, primary.getMaxY() - height)),
                    width,
                    height);
        }
        return bounds.equals(normal) ? this : new WindowPlacement(bounds, maximized, fullscreen);
    }


    /** Whether {@code bounds} fills the screen it overlaps most, within {@link #FILL_TOLERANCE}. */
    private static boolean fillsScreen(Rectangle2D bounds, List<Rectangle2D> visualBounds)
    {
        Rectangle2D screen = null;
        double largest = 0;
        for (Rectangle2D visual : visualBounds) {
            double overlapWidth = Math.min(bounds.getMaxX(), visual.getMaxX())
                    - Math.max(bounds.getMinX(), visual.getMinX());
            double overlapHeight = Math.min(bounds.getMaxY(), visual.getMaxY())
                    - Math.max(bounds.getMinY(), visual.getMinY());
            double overlap = Math.max(0, overlapWidth) * Math.max(0, overlapHeight);
            if (overlap > largest) {
                largest = overlap;
                screen = visual;
            }
        }
        return screen != null
                && bounds.getWidth() >= screen.getWidth() - FILL_TOLERANCE
                && bounds.getHeight() >= screen.getHeight() - FILL_TOLERANCE;
    }
}
