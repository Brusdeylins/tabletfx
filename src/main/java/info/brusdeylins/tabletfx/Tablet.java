/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import javafx.scene.Node;
import javafx.scene.control.Tab;

/**
 * The Tablet interface defines the methods for an application that can
 * be displayed in a tab of the TabletPane. It is used to create and manage the user interface
 * of the application.
 *
 * @author Matthias Brusdeylins
 */
public interface Tablet extends TabletConfig
{

    /**
     * Creates the user interface for the application.
     *
     * @param tab the Tab where the application will be displayed. Add the UI components to the
     *                content of this tab. The tab is already added to the TabletPane.
     */
    void createUI(Tab tab);


    /**
     * Returns the Tab where the application is displayed.
     *
     * @return the Tab where the application is displayed
     */
    Tab getTab();


    /**
     * Returns the title of the application in the tab bar.
     *
     * @return the title of the application
     */
    String getApplicationTitle();


    /**
     * Sets the title of the application in the tab bar.
     *
     * @param title the title of the application to set
     */
    void setApplicationTitle(String title);


    /**
     * Returns the icon for the application in the tab bar.
     *
     * @return the icon for the application
     */
    Node getIcon();


    /**
     * Sets the icon for the application in the tab bar.
     *
     * @param icon the icon for the application to set
     */
    void setIcon(Node icon);


    /**
     * Returns the application type.
     *
     * @return the application type
     */
    String getApplicationType();


    /**
     * Returns the application instance ID.
     *
     * @return the application instance ID
     */
    String getApplicationId();


    /**
     * Sets the display and window ID for the application. This method is called internally, so the
     * user should not call this method directly.
     *
     * @param displayId the display ID to set, this is used to identify the display where the
     *                      application is running.
     * @param windowId  the window ID to set, this is used to identify the window where the
     *                      application is running.
     */
    void setDisplayAndWindowId(String displayId, String windowId);


    /**
     * Returns the display ID where the application is running.
     *
     * @return the display ID where the application is running
     */
    String getDisplayId();


    /**
     * Returns the window ID where the application is running.
     *
     * @return the window ID where the application is running
     */
    String getWindowId();


    /**
     * Deinitializes the application. This method is called when the application is closed. It
     * should be used to clean up resources and save the application state. This method is called
     * internally by the TabletPane when the application is removed from the tab pane.
     */
    void deinit(boolean appGettingDestroyed);


    /**
     * Eventhandler Initializes the application. This method is called when the application is
     * created. It should be used to initialize the application state and properties.
     */
    void onInit();


    /**
     * Eventhandler Deinitializes the application. This method is called when the application is
     * closed. It should be used to clean up resources and save the application state.
     */
    void onDeinit(boolean appGettingDestroyed);


    /**
     * Called when the display changes. This method is called when the display is changed, e.g. when
     * a new display is connected or an existing display is disconnected. The Scope.DISPLAY
     * properties delivers now the properties for the new display setup.
     */
    void onDisplayChange();
}
