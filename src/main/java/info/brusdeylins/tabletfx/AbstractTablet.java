/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.URL;
import java.util.Set;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;

/**
 * The base class of every tablet: subclass it, build the UI in {@link #createUI(Tab)}, and override the callbacks
 * needed.
 *
 * @author Matthias Brusdeylins
 */
public abstract non-sealed class AbstractTablet
        implements
            Tablet
{

    private static final Logger log = System.getLogger(AbstractTablet.class.getName());

    /* The INSTANCE keys the framework itself keeps for a tablet */
    private static final Set<String> RESERVED_KEYS = Set.of("title", "app-type");

    // Properties of the tablet
    TabletPane tabPane;
    Tab tab;
    LayoutStore layoutStore;
    String type;
    String tabletId;
    String displayId;
    String windowId;

    /* createUI or onInit threw: the tab shows the error label and the tablet gets none of its later callbacks */
    private boolean uiFailed;

    /* the tab was closed and its configuration removed: a late write must not register the tablet again */
    private boolean closed;

    /* deinit() ran: the tablet hears it once */
    private boolean deinitialized;

    /* the visibility last delivered to onTabShownChanged, null before the first delivery */
    private Boolean deliveredShown;

    /**
     * Initializes the tablet. This method is called when the tablet is created. It should
     * be used to initialize the tablet state and properties. This method is called internally
     * by the TabletPane when the tablet is added to the tab pane.
     *
     * <p>
     * A {@link RuntimeException} or {@link LinkageError} from {@link #createUI(Tab)} or {@link #onInit()} is logged
     * and replaces the tab content by an error label; the tablet then receives none of its later callbacks, so
     * they may rely on a complete UI — what it started before it threw, it has to end itself. Thrown by a later
     * callback, it is logged and harms no other tablet.
     *
     * @param tabPane     the TabletPane where the tablet is displayed
     * @param tab         the Tab where the tablet is displayed
     * @param layoutStore the configuration for the TabletPane
     * @param type        the type of the tablet
     * @param tabletId    the ID of the tablet instance
     * @param windowId    the ID of the window where the tablet is running
     * @param displayId   the ID of the display where the tablet is running
     */
    void init(
            TabletPane tabPane,
            Tab tab,
            LayoutStore layoutStore,
            String type,
            String tabletId,
            String windowId,
            String displayId)
    {

        if (tabPane == null
                || tab == null
                || layoutStore == null
                || type == null
                || tabletId == null
                || windowId == null
                || displayId == null) {
            throw new IllegalArgumentException("Parameters cannot be null");
        }

        this.tabPane = tabPane;
        this.tab = tab;
        this.layoutStore = layoutStore;
        this.type = type;
        this.tabletId = tabletId;
        this.windowId = windowId;
        this.displayId = displayId;

        // Always save app-type and title for restoration
        layoutStore.properties().ofTablet(tabletId).setString("app-type", type);
        if (tab.getText() != null && !tab.getText().trim().isEmpty()) {
            layoutStore.properties().ofTablet(tabletId).setString("title", tab.getText());
        }

        /* timed apart: the UI build is what a lazy surface saves, the data path never is (StartupObserver) */
        TabletEnvironment environment = tabPane.environment();
        try {
            long uiStarted = System.nanoTime();
            this.createUI(tab);
            environment.observe((observer) -> observer.section(type + " " + tabletId + " createUI", uiStarted));
            long initStarted = System.nanoTime();
            this.onInit();
            environment.observe((observer) -> observer.section(type + " " + tabletId + " onInit", initStarted));
        } catch (RuntimeException | LinkageError e) {
            /* a half-built UI must not register callbacks running on its null fields */
            log.log(Level.ERROR, "Tablet " + tabletId + " of type " + type + " failed to start", e);
            uiFailed = true;
            tab.setContent(new Label(tabPane.text("error.fxml") + " " + e));
            return;
        }
        this.guarded("onDisplayChange", this::onDisplayChange);

        /*
         * Tab visibility, for tablets that park heavy surfaces while hidden (see
         * onTabShownChanged). The initial state is delivered once, here, so a
         * tab restored behind the selected one starts parked; the pane adds
         * its window's minimise and restore (refreshTabShown).
         */
        tab.selectedProperty().addListener((obs, was, selected) -> this.refreshTabShown());
        this.refreshTabShown();
    }


    /* Runs a callback of the tablet: what it throws is logged and stops neither its caller nor the other tabs. */
    private void guarded(String callback, Runnable body)
    {
        try {
            body.run();
        } catch (RuntimeException | LinkageError e) {
            log.log(Level.ERROR, "Tablet " + tabletId + " of type " + type + " failed in " + callback, e);
        }
    }


    /* Whether a write to this scope is dropped: a closed tablet has CLASS values only. */
    private boolean droppedAfterClose(Scope scope, String key)
    {
        if (!closed || scope == Scope.CLASS)
            return false;
        log.log(Level.DEBUG, "Tablet " + tabletId + " is closed, " + scope + " property " + key + " not written");
        return true;
    }


    /**
     * Whether a tab is on display: selected in its pane, and its window not minimised.
     *
     * @param selected  whether the tab is the selected one of its tab pane
     * @param iconified whether the tab's window is minimised
     * @return {@code true} when the tab is the one on display
     * @since 0.1.0
     */
    static boolean tabShown(boolean selected, boolean iconified)
    {
        return selected && !iconified;
    }


    /**
     * Re-derives whether this tablet's tab is on display and delivers a change to
     * {@link #onTabShownChanged(boolean)}. Called on a tab selection and by the hosting
     * {@link TabletPane} when its window is minimised or restored.
     */
    void refreshTabShown()
    {
        if (uiFailed || deinitialized)
            return;
        TabPane pane = tab.getTabPane();
        Scene scene = pane == null ? null : pane.getScene();
        boolean iconified = scene != null && scene.getWindow() instanceof Stage stage && stage.isIconified();
        boolean shown = tabShown(tab.isSelected(), iconified);
        if (Boolean.valueOf(shown).equals(deliveredShown))
            return;
        deliveredShown = shown;
        this.guarded("onTabShownChanged", () -> this.onTabShownChanged(shown));
    }


    /**
     * Called when this tablet's tab becomes the shown one of its tab pane, or stops being
     * it — including the hop through a drag to another window and the minimise or restore of its
     * window (see {@link #tabShown(boolean, boolean)}). A hidden tab still renders: its
     * canvases keep their textures, so a tablet holding large surfaces should release them here and
     * rebuild on return. The default does nothing.
     *
     * @param shown {@code true} when the tab is the one on display
     * @since 0.1.0
     */
    protected void onTabShownChanged(boolean shown)
    {
    }


    /**
     * Ends the tablet, once: calls {@link #onDeinit(boolean)} and saves its state. Called by the TabletPane when the
     * tab or its window is closed.
     *
     * @param closedForGood whether the tab is closed for good: its later INSTANCE and DISPLAY writes are dropped
     */
    void deinit(boolean closedForGood)
    {
        // once: a tablet may close others, which their closing window closes, too
        if (deinitialized)
            return;
        deinitialized = true;
        if (!uiFailed) {
            this.guarded("onDeinit", () -> this.onDeinit(closedForGood));
        }
        closed = closedForGood;
        this.guarded("the save of its state", this.layoutStore.getConfigStore()::save);
    }


    /* Whether the tablet was closed, with its tab or its window. */
    boolean isEnded()
    {
        return deinitialized || tab.getTabPane() == null;
    }


    /**
     * Returns the TabletPane where the tablet is displayed.
     *
     * @return the TabletPane
     */
    public TabletPane getTabPane()
    {
        return tabPane;
    }


    /**
     * Returns the Tab where the tablet UI is defined.
     *
     * @return the Tab
     */
    @Override
    public Tab getTab()
    {
        return tab;
    }


    /**
     * Returns the tablet type.
     *
     * @return the tablet type
     */
    @Override
    public String getType()
    {
        return type;
    }


    /**
     * Returns the tablet instance ID.
     *
     * @return the tablet instance ID
     */
    @Override
    public String getId()
    {
        return tabletId;
    }


    /**
     * Sets the display and window ID for the tablet. The window group calls it when the tab
     * moves or the display setup changes.
     *
     * @param displayId the display ID to set, this is used to identify the display where the
     *                      tablet is running.
     * @param windowId  the window ID to set, this is used to identify the window where the
     *                      tablet is running.
     */
    void setDisplayAndWindowId(String displayId, String windowId)
    {
        if (displayId == null || windowId == null || displayId.isEmpty() || windowId.isEmpty()) {
            throw new IllegalArgumentException("Display ID and Window ID cannot be null or empty");
        }
        String oldDisplayId = this.displayId;
        this.displayId = displayId;
        this.windowId = windowId;

        // If the display ID has changed, we need to notify the tablet. Compare from the
        // guaranteed-non-null argument so a null pre-init this.displayId cannot NPE.
        if (!displayId.equals(oldDisplayId) && !uiFailed && !deinitialized) {
            this.guarded("onDisplayChange", this::onDisplayChange);
        }
    }


    /**
     * Returns the display ID where the tablet is running.
     *
     * @return the display ID
     */
    @Override
    public String getDisplayId()
    {
        return displayId;
    }


    /**
     * Returns the window ID where the tablet is running.
     *
     * @return the window ID
     */
    @Override
    public String getWindowId()
    {
        return windowId;
    }


    /**
     * Returns the title of the tablet in the tab bar.
     *
     * @return the title of the tablet
     */
    @Override
    public String getTitle()
    {
        return tab.getText();
    }


    /**
     * Sets the title of the tablet in the tab bar.
     *
     * @param title the title of the tablet to set, null for none
     */
    @Override
    public void setTitle(String title)
    {
        if (title == null) {
            title = "";
        }
        tab.setText(title);

        // Keep the persisted title in sync with the live tab, mirroring init(), so a restored
        // tablet shows the current title rather than a stale one.
        if (!closed) {
            layoutStore.properties().ofTablet(tabletId).setString("title", title);
        }
    }


    /**
     * Returns the icon for the tablet in the tab bar.
     *
     * @return the icon for the tablet
     */
    @Override
    public Node getIcon()
    {
        return tab.getGraphic();
    }


    /**
     * Sets the icon for the tablet in the tab bar.
     *
     * @param icon the icon for the tablet to set, if null, the icon is removed
     */
    @Override
    public void setIcon(Node icon)
    {
        tab.setGraphic(icon);
    }


    /* The properties of this tablet in {@code scope}, for an access to {@code key}. */
    private LayoutProperties.Section section(Scope scope, String key)
    {
        if (scope == null || key == null || key.isEmpty())
            throw new IllegalArgumentException("Scope and key cannot be null or empty");
        if (scope == Scope.INSTANCE && RESERVED_KEYS.contains(key.trim()))
            throw new IllegalArgumentException("The INSTANCE key " + key + " is reserved, see TabletConfig.Scope");
        return switch (scope) {
            case INSTANCE -> layoutStore.properties().ofTablet(tabletId);
            case DISPLAY -> layoutStore.properties().ofDisplay(displayId, windowId, tabletId);
            case CLASS -> layoutStore.properties().ofType(type);
        };
    }


    /**
     * Get a property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @return the value of the property
     * @throws ConfigNotFoundException if the property is not found
     */
    @Override
    public String getStringProperty(Scope scope, String key)
            throws ConfigNotFoundException
    {
        return section(scope, key).getString(key);
    }


    /**
     * Get a property value for the given scope and key.
     *
     * @param scope        the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property or the default value if not set
     */
    @Override
    public String getStringProperty(Scope scope, String key, String defaultValue)
    {
        return section(scope, key).getString(key, defaultValue);
    }


    /**
     * Set a property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    @Override
    public void setStringProperty(Scope scope, String key, String value)
    {
        LayoutProperties.Section section = section(scope, key);
        if (!droppedAfterClose(scope, key))
            section.setString(key, value);
    }


    /**
     * Get a boolean property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @return the value of the property
     * @throws ConfigNotFoundException if the property is not found
     */
    @Override
    public boolean getBooleanProperty(Scope scope, String key)
            throws ConfigNotFoundException
    {
        return section(scope, key).getBoolean(key);
    }


    /**
     * Get a boolean property value for the given scope and key.
     *
     * @param scope        the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property or the default value if not set
     */
    @Override
    public boolean getBooleanProperty(Scope scope, String key, boolean defaultValue)
    {
        return section(scope, key).getBoolean(key, defaultValue);
    }


    /**
     * Set a boolean property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    @Override
    public void setBooleanProperty(Scope scope, String key, boolean value)
    {
        LayoutProperties.Section section = section(scope, key);
        if (!droppedAfterClose(scope, key))
            section.setBoolean(key, value);
    }


    /**
     * Get an integer property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @return the value of the property
     * @throws ConfigNotFoundException if the property is not found
     */
    @Override
    public int getIntProperty(Scope scope, String key) throws ConfigNotFoundException
    {
        return section(scope, key).getInt(key);
    }


    /**
     * Get an integer property value for the given scope and key.
     *
     * @param scope        the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property or the default value if not set
     */
    @Override
    public int getIntProperty(Scope scope, String key, int defaultValue)
    {
        return section(scope, key).getInt(key, defaultValue);
    }


    /**
     * Set an integer property value for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    @Override
    public void setIntProperty(Scope scope, String key, int value)
    {
        LayoutProperties.Section section = section(scope, key);
        if (!droppedAfterClose(scope, key))
            section.setInt(key, value);
    }


    /**
     * Remove a property for the given scope and key.
     *
     * @param scope the scope of the property (INSTANCE, DISPLAY, or CLASS)
     * @param key   the key of the property to remove
     */
    @Override
    public void removeProperty(Scope scope, String key)
    {
        section(scope, key).remove(key);
    }


    /**
     * Runs {@code work} inside one save batch of the calling thread: the whole-file saves of its property
     * writes become one write when it ends, also when it throws. Reentrant — it nests inside a batch the
     * thread holds already.
     *
     * @param work the property changes to save together
     * @since 0.1.0
     */
    @Override
    public void inSaveBatch(Runnable work)
    {
        layoutStore.inSaveBatch(work);
    }


    /**
     * Load an FXML file with this tablet as its controller and return the root node. A file naming its own
     * controller ({@code fx:controller}) is loaded by {@link #loadFXML(String, Object) loadFXML(path, null)}.
     *
     * @param fxmlPath the path to the FXML file, relative to the class of the tablet or absolute with a leading "/"
     * @return the root node from the FXML file
     * @throws IOException if the FXML file cannot be loaded
     */
    protected Node loadFXML(String fxmlPath) throws IOException
    {
        return loadFXML(fxmlPath, this);
    }


    /**
     * Load an FXML file with a custom controller and return the root node. This method provides a
     * way to load FXML files with a separate controller.
     *
     * @param fxmlPath   the path to the FXML file, relative to the class of the tablet or absolute with a leading "/"
     * @param controller the controller instance to use for the FXML, null when the file names its own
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

        URL location = getClass().getResource(fxmlPath);
        if (location == null)
            throw new FileNotFoundException("No FXML file " + fxmlPath + " for " + getClass().getName());
        loader.setLocation(location);
        if (controller != null) {
            loader.setController(controller);
        }

        return loader.load();
    }
}
