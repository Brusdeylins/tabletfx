/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import javafx.scene.control.Tab;

/**
 * The package-private life of a tablet for the host's tests, which live outside the package: starts, moves and ends
 * one without the tab bar doing it. FX thread only.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
public final class TabletFixture
{

    private TabletFixture()
    {
    }


    /**
     * Starts {@code tablet} in {@code tab} as opening or restoring it does; the tab joins no pane.
     *
     * @param tablet    the tablet
     * @param pane      the pane the tablet belongs to
     * @param tab       the tab
     * @param store     the configuration the tablet reads and writes
     * @param type      the type of the tablet
     * @param id        the instance id, e.g. "app1"
     * @param windowId  the window id, e.g. "win1"
     * @param displayId the display setup id, e.g. "set1"
     */
    public static void start(AbstractTablet tablet, TabletPane pane, Tab tab, ConfigStore store, String type,
            String id, String windowId, String displayId)
    {
        tablet.init(pane, tab, new LayoutStore(store), type, id, windowId, displayId);
    }


    /**
     * Tells {@code tablet} its window and display setup, as a moved tab or a display change does.
     *
     * @param tablet    the tablet
     * @param displayId the display setup id
     * @param windowId  the window id
     */
    public static void moveTo(AbstractTablet tablet, String displayId, String windowId)
    {
        tablet.setDisplayAndWindowId(displayId, windowId);
    }


    /**
     * Ends {@code tablet}, as closing its tab or window does.
     *
     * @param tablet        the tablet
     * @param closedForGood whether it is closed for good; false when it is back on the next start
     */
    public static void end(AbstractTablet tablet, boolean closedForGood)
    {
        tablet.deinit(closedForGood);
    }
}
