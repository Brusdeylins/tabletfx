/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import javafx.scene.Node;
import javafx.scene.control.Tab;

/**
 * A small application that lives in a tab of a {@link TabletPane}, with a lifecycle and a configuration of its own.
 * Every tablet extends {@link AbstractTablet}, which wires it to the tab bar.
 *
 * @author Matthias Brusdeylins
 */
public sealed interface Tablet extends TabletConfig permits AbstractTablet
{

    /**
     * Creates the user interface for the tablet.
     *
     * @param tab the Tab where the tablet will be displayed. Add the UI components to the
     *                content of this tab. The tab joins the TabletPane after {@link #onInit()}: until then,
     *                {@code tab.getTabPane()} is null.
     */
    void createUI(Tab tab);


    /**
     * Returns the Tab where the tablet is displayed.
     *
     * @return the Tab where the tablet is displayed
     */
    Tab getTab();


    /**
     * Returns the title of the tablet in the tab bar.
     *
     * @return the title of the tablet
     */
    String getTitle();


    /**
     * Sets the title of the tablet in the tab bar.
     *
     * @param title the title of the tablet to set
     */
    void setTitle(String title);


    /**
     * Returns the icon for the tablet in the tab bar.
     *
     * @return the icon for the tablet
     */
    Node getIcon();


    /**
     * Sets the icon for the tablet in the tab bar.
     *
     * @param icon the icon for the tablet to set
     */
    void setIcon(Node icon);


    /**
     * Returns the tablet type.
     *
     * @return the tablet type
     */
    String getType();


    /**
     * Returns the tablet instance ID.
     *
     * @return the tablet instance ID
     */
    String getId();


    /**
     * Returns the ID of the display setup the tablet is in, e.g. "set1".
     *
     * @return the display setup ID
     */
    String getDisplayId();


    /**
     * Returns the ID of the window the tablet is in, e.g. "win1".
     *
     * @return the window ID
     */
    String getWindowId();


    /**
     * Called once after {@link #createUI(Tab)}, to start the tablet. Does nothing by default.
     */
    default void onInit()
    {
    }


    /**
     * Called once when the tablet is closed, to clean up its resources and save its state. A tab the user closed
     * has left its tab pane by then. Does nothing by default.
     *
     * @param closedForGood whether the tab is closed for good; false when it is back on the next start
     */
    default void onDeinit(boolean closedForGood)
    {
    }


    /**
     * Called when a display was connected or disconnected, and once at the start: the {@link Scope#DISPLAY} properties
     * are those of the current display setup now. Does nothing by default.
     */
    default void onDisplayChange()
    {
    }
}
