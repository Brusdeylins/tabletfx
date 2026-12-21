/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public abstract class AbstractTablet
        implements
            Tablet
{

    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // Properties of the application
    TabletPane tabPane;
    Tab tab;
    LayoutStore appPropertyManager;
    String applicationType;
    String applicationId;
    String displayId;
    String windowId;

    /* createUI threw: the tab shows the error label and the app gets none of its later callbacks */
    private boolean uiFailed;

    /* the visibility last delivered to onTabShownChanged, null before the first delivery */
    private Boolean deliveredShown;

    /**
     * Initializes the application. This method is called when the application is created. It should
     * be used to initialize the application state and properties. This method is called internally
     * by the TabletPane when the application is added to the tab pane.
     *
     * <p>
     * A {@link RuntimeException} from {@link #createUI(Tab)} is logged and replaces the tab content by an error
     * label; the application then receives none of {@link #onInit()}, {@link #onDisplayChange()},
     * {@link #onTabShownChanged(boolean)} and {@link #onDeinit(boolean)}, so they may rely on a complete UI.
     *
     * @param tabPane            the TabletPane where the application is displayed
     * @param tab                the Tab where the application is displayed
     * @param appPropertyManager the configuration for the TabletPane
     * @param applicationType    the type of the application
     * @param applicationId      the ID of the application instance
     * @param windowId           the ID of the window where the application is running
     * @param displayId          the ID of the display where the application is running
     */
    public void init(
            TabletPane tabPane,
            Tab tab,
            LayoutStore appPropertyManager,
            String applicationType,
            String applicationId,
            String windowId,
            String displayId)
    {

        if (tabPane == null
                || tab == null
                || appPropertyManager == null
                || applicationType == null
                || applicationId == null
                || windowId == null
                || displayId == null) {
            throw new IllegalArgumentException("Parameters cannot be null");
        }

        this.tabPane = tabPane;
        this.tab = tab;
        this.appPropertyManager = appPropertyManager;
        this.applicationType = applicationType;
        this.applicationId = applicationId;
        this.windowId = windowId;
        this.displayId = displayId;

        // Always save app-type and title for restoration
        appPropertyManager.properties().setAppStringProperty(applicationId, "app-type", applicationType);
        if (tab.getText() != null && !tab.getText().trim().isEmpty()) {
            appPropertyManager.properties().setAppStringProperty(applicationId, "title", tab.getText());
        }

        /* timed apart: the UI build is what a lazy surface saves, the data path never is (StartupObserver) */
        StartupObserver observer = tabPane.environment().startupObserver();
        long started = System.nanoTime();
        try {
            this.createUI(tab);
        } catch (RuntimeException e) {
            /* a half-built UI must not register callbacks running on its null fields */
            log.error("Application {} of type {} failed to create its UI", applicationId, applicationType, e);
            uiFailed = true;
            tab.setContent(new Label(tabPane.text("error.fxml") + " " + e));
            return;
        }
        observer.section(applicationType + " " + applicationId + " createUI", started);
        started = System.nanoTime();
        this.onInit();
        observer.section(applicationType + " " + applicationId + " onInit", started);
        this.onDisplayChange();

        /*
         * Tab visibility, for apps that park heavy surfaces while hidden (see
         * onTabShownChanged). The initial state is delivered once, here, so a
         * tab restored behind the selected one starts parked; the pane adds
         * its window's minimise and restore (refreshTabShown).
         */
        tab.selectedProperty().addListener((obs, was, selected) -> this.refreshTabShown());
        this.refreshTabShown();
    }


    /**
     * Whether a tab is on display: selected in its pane, and its window not minimised.
     *
     * @param selected  whether the tab is the selected one of its tab pane
     * @param iconified whether the tab's window is minimised
     * @return {@code true} when the tab is the one on display
     * @since 0.5.5
     */
    static boolean tabShown(boolean selected, boolean iconified)
    {
        return selected && !iconified;
    }


    /**
     * Re-derives whether this application's tab is on display and delivers a change to
     * {@link #onTabShownChanged(boolean)}. Called on a tab selection and by the hosting
     * {@link TabletPane} when its window is minimised or restored.
     */
    void refreshTabShown()
    {
        if (uiFailed)
            return;
        TabPane pane = tab.getTabPane();
        Scene scene = pane == null ? null : pane.getScene();
        boolean iconified = scene != null && scene.getWindow() instanceof Stage stage && stage.isIconified();
        boolean shown = tabShown(tab.isSelected(), iconified);
        if (Boolean.valueOf(shown).equals(deliveredShown))
            return;
        deliveredShown = shown;
        this.onTabShownChanged(shown);
    }


    /**
     * Called when this application's tab becomes the shown one of its tab pane, or stops being
     * it — including the hop through a drag to another window and the minimise or restore of its
     * window (see {@link #tabShown(boolean, boolean)}). A hidden tab still renders: its
     * canvases keep their textures, so an app holding large surfaces should release them here and
     * rebuild on return. The default does nothing.
     *
     * @param shown {@code true} when the tab is the one on display
     * @since 0.5.5
     */
    protected void onTabShownChanged(boolean shown)
    {
    }


    /**
     * Deinitializes the application. This method is called when the application is closed. It
     * should be used to clean up resources and save the application state. This method is called
     * internally by the TabletPane when the application is removed from the tab pane.
     */
    public void deinit(boolean appGettingDestroyed)
    {
        if (!uiFailed) {
            this.onDeinit(appGettingDestroyed);
        }
        this.appPropertyManager.getPropertyManager().save();
    }


    /**
     * Returns the TabletPane where the application is displayed.
     *
     * @return the TabletPane
     */
    public TabletPane getTabPane()
    {
        return tabPane;
    }


    /**
     * Returns the Tab where the application UI is defined.
     *
     * @return the Tab
     */
    public Tab getTab()
    {
        return tab;
    }


    /**
     * Returns the application type.
     *
     * @return the application type
     */
    public String getApplicationType()
    {
        return applicationType;
    }


    /**
     * Returns the application instance ID.
     *
     * @return the application instance ID
     */
    public String getApplicationId()
    {
        return applicationId;
    }


    /**
     * Sets the display and window ID for the application. This method is called internally, so the
     * user should not call this method directly.
     *
     * @param displayId the display ID to set, this is used to identify the display where the
     *                      application is running.
     * @param windowId  the window ID to set, this is used to identify the window where the
     *                      application is running.
     */
    public void setDisplayAndWindowId(String displayId, String windowId)
    {
        if (displayId == null || windowId == null || displayId.isEmpty() || windowId.isEmpty()) {
            throw new IllegalArgumentException("Display ID and Window ID cannot be null or empty");
        }
        String oldDisplayId = this.displayId;
        this.displayId = displayId;
        this.windowId = windowId;

        // If the display ID has changed, we need to notify the application. Compare from the
        // guaranteed-non-null argument so a null pre-init this.displayId cannot NPE.
        if (!displayId.equals(oldDisplayId) && !uiFailed) {
            this.onDisplayChange();
        }
    }


    /**
     * Returns the display ID where the application is running.
     *
     * @return the display ID
     */
    public String getDisplayId()
    {
        return displayId;
    }


    /**
     * Returns the window ID where the application is running.
     *
     * @return the window ID
     */
    public String getWindowId()
    {
        return windowId;
    }


    /**
     * Returns the title of the application in the tab bar.
     *
     * @return the title of the application
     */
    public String getApplicationTitle()
    {
        return tab.getText();
    }


    /**
     * Sets the title of the application in the tab bar.
     *
     * @param title the title of the application to set
     */
    public void setApplicationTitle(String title)
    {
        if (title == null) {
            title = "";
        }
        tab.setText(title);

        // Keep the persisted title in sync with the live tab, mirroring init(), so a restored
        // application shows the current title rather than a stale one.
        if (!title.isEmpty()) {
            appPropertyManager.properties().setAppStringProperty(applicationId, "title", title);
        }
    }


    /**
     * Returns the icon for the application in the tab bar.
     *
     * @return the icon for the application
     */
    public Node getIcon()
    {
        return tab.getGraphic();
    }


    /**
     * Sets the icon for the application in the tab bar.
     *
     * @param icon the icon for the application to set, if null, the icon is removed
     */
    public void setIcon(Node icon)
    {
        tab.setGraphic(icon);
    }


    /**
     * Get a property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @return the value of the property
     * @throws ConfigNotFoundException if the property is not found
     */
    public String getStringProperty(Scope scope, String key)
            throws ConfigNotFoundException
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            return appPropertyManager.properties().getAppStringProperty(this.applicationId, key);
        } else if (scope == Scope.DISPLAY) {
            return appPropertyManager.properties().getAppDisplayStringProperty(
                    this.displayId, this.windowId, this.applicationId, key);
        } else if (scope == Scope.CLASS) {
            return appPropertyManager.properties().getAppClassStringProperty(this.applicationType, key);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Get a property value for the given scope and key.
     *
     * @param scope        the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property or the default value if not set
     */
    public String getStringProperty(Scope scope, String key, String defaultValue)
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            return appPropertyManager.properties().getAppStringProperty(this.applicationId, key, defaultValue);
        } else if (scope == Scope.DISPLAY) {
            return appPropertyManager.properties().getAppDisplayStringProperty(
                    this.displayId, this.windowId, this.applicationId, key, defaultValue);
        } else if (scope == Scope.CLASS) {
            return appPropertyManager.properties().getAppClassStringProperty(
                    this.applicationType, key, defaultValue);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Set a property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    public void setStringProperty(Scope scope, String key, String value)
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            appPropertyManager.properties().setAppStringProperty(this.applicationId, key, value);
        } else if (scope == Scope.DISPLAY) {
            appPropertyManager.properties().setAppDisplayStringProperty(
                    this.displayId, this.windowId, this.applicationId, key, value);
        } else if (scope == Scope.CLASS) {
            appPropertyManager.properties().setAppClassStringProperty(
                    this.applicationType, key, value);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Get a boolean property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @return the value of the property, or false if not set
     * @throws ConfigNotFoundException if the property is not found
     */
    public boolean getBooleanProperty(Scope scope, String key)
            throws ConfigNotFoundException
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            return appPropertyManager.properties().getAppBooleanProperty(this.applicationId, key);
        } else if (scope == Scope.DISPLAY) {
            return appPropertyManager.properties().getAppDisplayBooleanProperty(
                    this.displayId, this.windowId, this.applicationId, key);
        } else if (scope == Scope.CLASS) {
            return appPropertyManager.properties().getAppClassBooleanProperty(this.applicationType, key);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Get a boolean property value for the given scope and key.
     *
     * @param scope        the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property, or false if not set
     */
    public boolean getBooleanProperty(Scope scope, String key, boolean defaultValue)
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            return appPropertyManager.properties().getAppBooleanProperty(this.applicationId, key, defaultValue);
        } else if (scope == Scope.DISPLAY) {
            return appPropertyManager.properties().getAppDisplayBooleanProperty(
                    this.displayId, this.windowId, this.applicationId, key, defaultValue);
        } else if (scope == Scope.CLASS) {
            return appPropertyManager.properties().getAppClassBooleanProperty(this.applicationType, key, defaultValue);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Set a boolean property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    public void setBooleanProperty(Scope scope, String key, boolean value)
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            appPropertyManager.properties().setAppBooleanProperty(this.applicationId, key, value);
        } else if (scope == Scope.DISPLAY) {
            appPropertyManager.properties().setAppDisplayBooleanProperty(
                    this.displayId, this.windowId, this.applicationId, key, value);
        } else if (scope == Scope.CLASS) {
            appPropertyManager.properties().setAppClassBooleanProperty(this.applicationType, key, value);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Get an integer property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @return the value of the property, or 0 if not set
     * @throws ConfigNotFoundException
     */
    public int getIntProperty(Scope scope, String key) throws ConfigNotFoundException
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            return appPropertyManager.properties().getAppIntProperty(this.applicationId, key);
        } else if (scope == Scope.DISPLAY) {
            return appPropertyManager.properties().getAppDisplayIntProperty(
                    this.displayId, this.windowId, this.applicationId, key);
        } else if (scope == Scope.CLASS) {
            return appPropertyManager.properties().getAppClassIntProperty(this.applicationType, key);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Get an integer property value for the given scope and key.
     *
     * @param scope        the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property, or 0 if not set
     */
    public int getIntProperty(Scope scope, String key, int defaultValue)
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            return appPropertyManager.properties().getAppIntProperty(this.applicationId, key, defaultValue);
        } else if (scope == Scope.DISPLAY) {
            return appPropertyManager.properties().getAppDisplayIntProperty(
                    this.displayId, this.windowId, this.applicationId, key, defaultValue);
        } else if (scope == Scope.CLASS) {
            return appPropertyManager.properties().getAppClassIntProperty(this.applicationType, key, defaultValue);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Set an integer property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    public void setIntProperty(Scope scope, String key, int value)
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            appPropertyManager.properties().setAppIntProperty(this.applicationId, key, value);
        } else if (scope == Scope.DISPLAY) {
            appPropertyManager.properties().setAppDisplayIntProperty(
                    this.displayId, this.windowId, this.applicationId, key, value);
        } else if (scope == Scope.CLASS) {
            appPropertyManager.properties().setAppClassIntProperty(this.applicationType, key, value);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Remove a property for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property to remove
     */
    public void removeProperty(Scope scope, String key)
    {
        if (scope == null || key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        }

        if (scope == Scope.INSTANCE) {
            appPropertyManager.properties().removeAppProperty(this.applicationId, key);
        } else if (scope == Scope.DISPLAY) {
            appPropertyManager.properties().removeAppDisplayProperty(
                    this.displayId, this.windowId, this.applicationId, key);
        } else if (scope == Scope.CLASS) {
            appPropertyManager.properties().removeAppClassProperty(this.applicationType, key);
        } else {
            throw new IllegalArgumentException("Unknown property scope: " + scope);
        }
    }


    /**
     * Runs {@code work} inside one save batch of the calling thread: the whole-file saves of its property
     * writes become one write when it ends, also when it throws. Reentrant — it nests inside a batch the
     * thread holds already.
     *
     * @param work the property changes to save together
     * @throws IllegalStateException when another thread holds a save batch
     * @since 0.5.5
     */
    @Override
    public void inSaveBatch(Runnable work)
    {
        appPropertyManager.inSaveBatch(work);
    }


    /**
     * Load an FXML file and return the root node. This method provides a convenient way to load
     * FXML files for tab content.
     *
     * @param fxmlPath the path to the FXML file (relative to resources)
     * @return the root node from the FXML file
     * @throws IOException if the FXML file cannot be loaded
     */
    protected Node loadFXML(String fxmlPath) throws IOException
    {
        return loadFXML(fxmlPath, this);
    }


    /**
     * Load an FXML file without setting a controller. Use this when the FXML file already specifies
     * a controller.
     *
     * @param fxmlPath the path to the FXML file (relative to resources)
     * @return the root node from the FXML file
     * @throws IOException if the FXML file cannot be loaded
     */
    protected Node loadFXMLWithoutController(String fxmlPath) throws IOException
    {
        return loadFXML(fxmlPath, null);
    }


    /**
     * Load an FXML file with a custom controller and return the root node. This method provides a
     * way to load FXML files with a separate controller.
     *
     * @param fxmlPath   the path to the FXML file (relative to resources)
     * @param controller the controller instance to use for the FXML
     * @return the root node from the FXML file
     * @throws IOException if the FXML file cannot be loaded
     */
    protected Node loadFXML(String fxmlPath, Object controller) throws IOException
    {
        if (fxmlPath == null || fxmlPath.isEmpty()) {
            throw new IllegalArgumentException("FXML path cannot be null or empty");
        }

        FXMLLoader loader = new FXMLLoader();

        /* never the thread's context class loader: AWT re-attaches the macOS FX thread without one */
        loader.setClassLoader(getClass().getClassLoader());

        // Support both absolute and relative paths
        if (fxmlPath.startsWith("/")) {
            // Absolute path - use ClassLoader to load from root of classpath
            loader.setLocation(getClass().getClassLoader().getResource(fxmlPath.substring(1)));
        } else {
            // Relative path - use getClass().getResource() as before
            loader.setLocation(getClass().getResource(fxmlPath));
        }

        // Only set controller if provided and FXML doesn't already specify one
        if (controller != null) {
            loader.setController(controller);
        }

        return loader.load();
    }
}
