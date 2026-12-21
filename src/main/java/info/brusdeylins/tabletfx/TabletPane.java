/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

// Imports
import java.lang.invoke.MethodHandles;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.collections.ListChangeListener;
import javafx.event.EventHandler;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Skin;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import javafx.util.Duration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The TabletPane extends the JavaFX TabPane and adds the following features:
 *
 * <ul>
 * <li>Flag, whether this TabPane belongs to the main window.
 * <li>Automatically closes the associated window if no tabs are present and it is not the main
 * window.
 * <li>Traggable Tabs to reorder the tabs.
 * <li>Traggable Tabs outside the window to create a new window with the dragged tab.
 * </ul>
 *
 * <p>
 * The window work beyond the tabs lives in package-private collaborators: {@code WindowPlacementTracker}
 * (one per window) restores and persists the window's placement, {@code DisplayChangeRestorer} (the primary
 * window's only) restores the group after a display change, {@code SecondaryWindowOpener} opens every
 * secondary window and {@code TabTearOff} tears a dragged tab off into a window of its own. The state of the
 * window group — its windows, the configuration freeze and the display change grace — lives in the group's
 * {@link DisplaySupport}, never in a static field.
 *
 * @see TabPane
 * @author Matthias Brusdeylins
 */
public class TabletPane extends TabPane
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // This Flag indicates whether this TabletPane belongs to the main window.
    private boolean primaryWindow = false;

    // What the host handed over: title, drag color, store, factory, plus menu, startup observer, scene fill
    private final TabletEnvironment environment;

    // The language of the framework's own texts, the same in every window of the group (setLocale)
    private Locale locale;

    // The Support for the dragging of tabs.
    private DisplaySupport support = null;

    // the LayoutStore
    private LayoutStore appPropertyManager;

    // the window ID
    private String windowId = "undefined";

    // is closing events running - thread-safe
    private final AtomicBoolean closingEventsRunning = new AtomicBoolean(false);

    // the staggered restore of the primary window, while it may still be running
    private LayoutRestorer.RestoreRun restoreRun;

    // The restorer of the group after a display change — the primary window's only, null otherwise
    private final DisplayChangeRestorer displayChangeRestorer;

    // Flag to temporarily disable automatic window closing during restoration
    private volatile boolean temporarilyDisableAutoClose = false;

    // The placement of this window
    private final WindowPlacementTracker placement;

    /**
     * Defines the default skin implementation for this control, which supports the extended
     * functionality.
     */
    @Override
    protected Skin<?> createDefaultSkin()
    {
        return new TabletPaneSkin(this);
    }


    /**
     * Constructs a new primary TabletPane.
     *
     * @param environment what the host hands over: window title, drag color, configuration store, tablet
     *                        factory, plus menu, startup observer, scene fill and language
     * @since 0.1.0
     */
    public TabletPane(TabletEnvironment environment)
    {
        super();

        if (environment == null) {
            throw new IllegalArgumentException("Environment must not be NULL.");
        }

        this.environment = environment;
        this.locale = environment.locale();
        this.windowId = "win1"; // window ID of the main window is always "win1"
        this.appPropertyManager = new LayoutStore(environment.configStore());
        this.closingEventsRunning.set(false);
        this.setPrimaryWindow(true);

        // Ensure current display hash is linked to display setup on first start
        this.ensureDisplayHashIsLinked();

        // The window group's persistence manager is owned and ended by its DisplaySupport
        this.placement = new WindowPlacementTracker(windowId, appPropertyManager, getSupport(),
                getSupport().persistence());
        this.initListeners();

        // The primary window alone restores the group after a display change
        this.displayChangeRestorer = new DisplayChangeRestorer(this);
        getSupport().addDisplayChangeListener(displayChangeRestorer);
    }


    /**
     * Constructs a new non-primary TabletPane with the given support. Normaly called by the
     * TabletPane itself.
     *
     * @param environment        The environment of the primary window, inherited.
     * @param locale             The current language of the group's framework texts.
     * @param appPropertyManager The PropertyManager to manage the properties of the application in
     *                               the tabs.
     * @param support            The support for the dragging of tabs, which groups multiple TabPans together.
     */
    private TabletPane(
            TabletEnvironment environment,
            Locale locale,
            String windowID,
            LayoutStore appPropertyManager,
            DisplaySupport support)
    {
        super();

        if (appPropertyManager == null) {
            throw new IllegalArgumentException("LayoutStore must not be NULL.");
        }

        if (support == null) {
            throw new IllegalArgumentException("DisplaySupport must not be NULL.");
        }

        this.environment = environment;
        this.locale = locale;
        this.windowId = windowID;
        this.appPropertyManager = appPropertyManager;
        this.support = support;
        this.closingEventsRunning.set(false);
        this.setPrimaryWindow(false);
        this.placement = new WindowPlacementTracker(windowId, appPropertyManager, support, support.persistence());
        this.displayChangeRestorer = null;
        this.initListeners();

        // Join the window group of the support
        support.addWindow(this);
    }


    /**
     * Returns the window ID of this TabletPane.
     *
     * @return the windowID
     */
    public String getWindowId()
    {
        return this.windowId;
    }


    /**
     * Package-private getter for the app property manager. Only accessible within
     * the package.
     *
     * @return the appPropertyManager
     */
    LayoutStore getAppPropertyManager()
    {
        return this.appPropertyManager;
    }


    /**
     * Package-private getter for the window title: the host's, else the framework's default.
     *
     * @return the windowTitle
     */
    String getWindowTitle()
    {
        return environment.windowTitle() != null ? environment.windowTitle() : text("window.title");
    }


    /**
     * The environment the host handed over, inherited by every window of the group.
     *
     * @return the environment
     * @since 0.1.0
     */
    TabletEnvironment environment()
    {
        return this.environment;
    }


    /**
     * Switches the language of the framework's own texts in every window of this window's group. The host's
     * texts — the plus menu titles and the window title — stay the host's.
     *
     * @param locale the language, null for English
     * @since 0.1.0
     */
    public void setLocale(Locale locale)
    {
        Locale language = locale != null ? locale : Locale.ENGLISH;
        windows().forEach((pane) -> pane.locale = language);
    }


    /**
     * The framework's own text of {@code key} in the group's language, English where no translation exists.
     *
     * @param key the key in the bundle {@code info/brusdeylins/tabletfx/i18n/tabletfx.properties}
     * @return the text
     * @since 0.1.0
     */
    String text(String key)
    {
        return ResourceBundle.getBundle("info.brusdeylins.tabletfx.i18n.tabletfx", locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES))
                .getString(key);
    }


    /**
     * The placement of this window.
     *
     * @return the placement tracker
     * @since 0.5.5
     */
    WindowPlacementTracker placement()
    {
        return this.placement;
    }


    /**
     * Blocks or releases the automatic closing of this window when it runs empty — a display change moves
     * tabs between the windows meanwhile.
     *
     * @param suspend whether the automatic closing is blocked
     * @return whether it was blocked before
     * @since 0.5.5
     */
    boolean suspendAutoClose(boolean suspend)
    {
        boolean before = this.temporarilyDisableAutoClose;
        this.temporarilyDisableAutoClose = suspend;
        return before;
    }


    /**
     * Moves the given tab to a new TabletPane.
     *
     * <p>
     * This method removes the tab from the current TabPane and adds it to the target TabPane.
     * The application instance in the tab's user data is updated to reflect the new window ID.
     *
     * @param tab           The tab to move.
     * @param targetTabPane The target TabPane to move the tab to.
     */
    void moveTabConfigFromPane(Tab tab, TabletPane sourceTabPane)
    {

        if (tab == null || sourceTabPane == null) {
            log.error("moveTabToNewPane: Tab or target TabPane is NULL, cannot move tab.");
            return;
        }

        // Update the application instance in the tab's user data
        Tablet app = this.getApplicationFromTab(tab);
        if (app != null) {
            // the move and the new order: one write of the properties file
            appPropertyManager.inSaveBatch(() -> {
                appPropertyManager.moveApplicationID(
                        app.getDisplayId(),
                        sourceTabPane.getWindowId(),
                        this.getWindowId(),
                        app.getApplicationId());
                app.setDisplayAndWindowId(app.getDisplayId(), this.getWindowId());

                // get the application ids in the order of the tabs
                String[] appIds = this.getTabs().stream()
                        .map(
                                t -> {
                                    Tablet a = this.getApplicationFromTab(t);
                                    return a != null ? a.getApplicationId() : null;
                                })
                        .filter(id -> id != null)
                        .toArray(String[]::new);

                // update the application order in the configuration
                appPropertyManager.setApplicationIDsForWindow(
                        app.getDisplayId(), this.getWindowId(), appIds);
            });
        } else {
            log.error("moveTabToNewPane: Application from tab is NULL, cannot move tab.");
            return;
        }
    }


    /**
     * Initializes the Stage listeners for the given Stage. This is called when the Scene is set and
     * the Stage is available.
     */
    private void initListeners()
    {

        // Get the Scene property and add a listener to it
        // This is necessary to initialize the Stage listeners
        // when the Scene is set, so we can add listeners to the Stage
        this.sceneProperty()
                .addListener(
                        (obsScene, oldScene, newScene) -> {
                            if (newScene != null) {
                                // as soon as the Scene exists, we get the window (Window) and cast
                                // it to Stage
                                newScene.windowProperty()
                                        .addListener(
                                                (obsWindow, oldWindow, newWindow) -> {
                                                    if (newWindow instanceof Stage) {
                                                        registerStageListeners((Stage) newWindow);
                                                        registerTabPaneListeners();
                                                    }
                                                });

                                // if the window is already there (e.g. if already in a Scene)
                                Window w = newScene.getWindow();
                                if (w instanceof Stage) {
                                    registerStageListeners((Stage) w);
                                    registerTabPaneListeners();
                                }
                            }
                        });
    }


    /**
     * Initializes the Stage listeners for the given Stage. This method is called when the Scene is
     * set and the Stage is available.
     *
     * @param stage The Stage to add the listeners to.
     */
    private void registerStageListeners(Stage stage)
    {

        // ensure that the Stage listeners are only registered once
        if (stage == null) {
            log.error("Stage is NULL, cannot register listeners.");
            return;
        }
        if (stage.getProperties().containsKey("TabletPaneListenersInstalled")) {
            return;
        }
        stage.getProperties().put("TabletPaneListenersInstalled", true);

        // restore the window properties from the configuration
        placement.restore(stage,
                "set" + appPropertyManager.getDisplayIdForHash(getSupport().getLastDisplaySetupHash()));

        // Add window state change listeners for real-time persistence
        placement.attach(stage);

        // a minimised window shows none of its tabs: its apps hear it as their tab hiding
        stage.iconifiedProperty().addListener(
                (obs, was, iconified) -> {
                    for (Tab tab : this.getTabs()) {
                        if (this.getApplicationFromTab(tab) instanceof AbstractTablet app) {
                            app.refreshTabShown();
                        }
                    }
                });

        // closing events
        stage.addEventHandler(
                WindowEvent.WINDOW_HIDING,
                event -> {
                    if (this.closingEventsRunning.get())
                        return; // prevent recursive calls
                    this.closingEventsRunning.set(true);
                    this.fireWindowClosingEvents(
                            !this.isPrimaryWindow()); // fire the closing events
                });

        stage.addEventHandler(
                WindowEvent.WINDOW_HIDDEN,
                event -> {
                    if (this.closingEventsRunning.get())
                        return; // prevent recursive calls
                    this.closingEventsRunning.set(true);
                    this.fireWindowClosingEvents(
                            !this.isPrimaryWindow()); // fire the closing events
                });

        // a secondary window asked to close while the group exits (Cmd+Q) keeps its layout, as on the exit
        stage.addEventHandler(
                WindowEvent.WINDOW_CLOSE_REQUEST,
                event -> {
                    if (this.closingEventsRunning.get())
                        return; // prevent recursive calls
                    this.closingEventsRunning.set(true);
                    this.fireWindowClosingEvents(
                            !this.isPrimaryWindow() && !getSupport().isExiting()); // fire the closing events
                });

        // The primary window restores its group once per stage, behind its first show
        if (this.isPrimaryWindow())
            restoreOnceShown(stage);
    }


    /**
     * Starts the restore behind the first show of {@code stage}, never against a hidden one: show() runs CSS and
     * layout over the whole scene graph at once and a hidden stage gets no pulse, so every application restored before
     * would load that single pass.
     */
    private void restoreOnceShown(Stage stage)
    {
        if (stage.isShowing()) {
            javafx.application.Platform.runLater(this::autoRestore);
        } else {
            stage.addEventHandler(WindowEvent.WINDOW_SHOWN, new EventHandler<WindowEvent>() {
                @Override
                public void handle(WindowEvent event)
                {
                    stage.removeEventHandler(WindowEvent.WINDOW_SHOWN, this);
                    windows().forEach((pane) -> pane.getTabs().stream()
                            .filter((tab) -> tab.getUserData() instanceof Tablet)
                            .forEach((tab) -> environment.startupObserver().tabletAtShow()));

                    // WINDOW_SHOWN fires after the CSS and layout pass of show(): the restore queues behind it
                    javafx.application.Platform.runLater(TabletPane.this::autoRestore);
                }
            });
        }
    }


    /* the restore started by the window itself: a failure must not reach the FX thread's handler */
    private void autoRestore()
    {
        try {
            restoreFromConfiguration();
        } catch (Exception e) {
            log.error("Error during auto-restore", e);
        }
    }


    /**
     * Registers the listeners for the TabPane.
     *
     * <p>
     * This method registers the listeners for the TabPane, e.g. for closing tabs
     */
    private void registerTabPaneListeners()
    {
        getTabs()
                .addListener(
                        (ListChangeListener<Tab>) change -> {
                            while (change.next()) {
                                // neu hinzugefügte Tabs
                                for (Tab added : change.getAddedSubList()) {
                                    // nur hier schließt der User
                                    added.setOnCloseRequest(
                                            evt -> {
                                                // notify application in the tab about the
                                                // closing event
                                                Tablet app = this
                                                        .getApplicationFromTab(added);
                                                if (app != null) {
                                                    // Notify the application about the
                                                    // closing event
                                                    app.deinit(true);
                                                    appPropertyManager.removeApplicationID(
                                                            app.getApplicationId());
                                                }
                                            });
                                }

                                change.getRemoved().forEach((removed) -> checkEmptyAndClose());

                                // Trigger configuration save when tabs are reordered
                                if (change.wasPermutated()
                                        || change.wasAdded()
                                        || change.wasRemoved()) {
                                    placement.saveSoon();
                                }

                                // the tab order of this window — a restore places the tabs itself
                                if ((change.wasPermutated() || change.wasAdded()) && !layoutRestoring())
                                    persistTabOrder();
                            }
                        });
    }


    /* Whether the group's startup restore or display change restore runs — both own the tab order meanwhile */
    private boolean layoutRestoring()
    {
        LayoutRestorer.RestoreRun run = windows().getFirst().restoreRun;
        return getSupport().isConfigurationFrozen() || run != null && !run.isFinished();
    }


    /* Writes the order of this window's tabs into its list of the current display setup, when it differs */
    private void persistTabOrder()
    {
        List<String> appIds = getTabs().stream()
                .map(this::getApplicationFromTab)
                .filter((app) -> app != null && windowId.equals(app.getWindowId()))
                .map(Tablet::getApplicationId)
                .toList();
        String displayId = "set" + appPropertyManager.getDisplayIdForHash(getSupport().getLastDisplaySetupHash());
        List<String> listed = Arrays.stream(appPropertyManager.getApplicationIDs(displayId, windowId))
                .map((id) -> id.trim().toLowerCase())
                .filter(appIds::contains)
                .toList();
        if (!appIds.isEmpty() && !appIds.equals(listed))
            appPropertyManager.setApplicationIDsForWindow(displayId, windowId, appIds.toArray(String[]::new));
    }


    /**
     * Prepares the exit of the application: marks the window group as exiting — every window then persists the
     * placement it had before the exit — and takes every stage out of macOS native fullscreen, as the toolkit
     * exit hangs behind a fullscreen stage (JDK-8176813, fixed in JavaFX 25). Closes no window. {@code onReady}
     * hears once: {@code true} when the toolkit can exit, {@code false} when a fullscreen exit did not return
     * within 2 s — the host then skips the toolkit exit. Primary window and FX thread only.
     *
     * @param onReady receives whether the toolkit can exit
     * @throws IllegalStateException on a secondary window
     * @since 0.1.0
     */
    public void prepareExit(Consumer<Boolean> onReady)
    {
        if (!isPrimaryWindow())
            throw new IllegalStateException("prepareExit() is for the primary window only");
        getSupport().markExiting();

        // the cap runs on in the nested event loop of an exit transition that never ends
        AtomicBoolean reported = new AtomicBoolean(false);
        PauseTransition cap = new PauseTransition(Duration.seconds(2));
        cap.setOnFinished((event) -> {
            if (reported.compareAndSet(false, true))
                onReady.accept(false);
        });
        cap.play();

        // the property flips before the transition, but on macOS the call returns only once it ended;
        // each exit restarts the cap, as several windows can be in native fullscreen at once
        for (Window window : List.copyOf(Window.getWindows())) {
            if (window instanceof Stage stage && stage.isFullScreen()) {
                cap.playFromStart();
                stage.setFullScreen(false);
            }
        }
        javafx.application.Platform.runLater(() -> {
            if (reported.compareAndSet(false, true)) {
                cap.stop();
                onReady.accept(true);
            }
        });
    }


    /** The closing events of this window, as closing it fires them — package-private test seam. */
    void fireWindowClosingEventsForTest(boolean appsGettingDestroyed)
    {
        fireWindowClosingEvents(appsGettingDestroyed);
    }


    /**
     * Fires the closing events for this window.
     *
     * <p>
     * This method is called when the TabPane is closed, e.g. when the window is closed.
     *
     * @param appsGettingDestroyed Flag, whether the applications are getting destroyed or will be
     *                                 restored if the application restarted.
     */
    private void fireWindowClosingEvents(boolean appsGettingDestroyed)
    {

        // Closing the primary window exits the group: every window takes its exit snapshot before a settle stops
        if (this.isPrimaryWindow())
            getSupport().markExiting();

        // A restore still running ends here: its held-back property write must land before the closing one
        if (this.restoreRun != null)
            this.restoreRun.cancel();

        // A settle still running would save the closed window's placement again later
        placement.stop();

        // save the window size, poisition and state
        if (this.getScene() != null
                && this.getScene().getWindow() instanceof Stage
                && !appsGettingDestroyed) {
            Stage stage = (Stage) this.getScene().getWindow();

            // save the window placement at once — a failure must not skip the closing work below
            try {
                placement.persistNow(stage);
            } catch (Exception e) {
                log.error("Error saving the window configuration of closing window " + this.windowId, e);
            }
        }

        // call all sub instances of TabletPane
        if (this.isPrimaryWindow()) {
            // Close all secondary windows immediately to avoid delay
            for (TabletPane tabPane : support.windows()) {
                if (!tabPane.isPrimaryWindow()
                        && tabPane.getScene() != null
                        && tabPane.getScene().getWindow() instanceof Stage) {
                    Stage subStage = (Stage) tabPane.getScene().getWindow();
                    // Close secondary windows immediately without event processing delay
                    javafx.application.Platform.runLater(
                            () -> {
                                // Set flag to prevent double window closing events — a Cmd+Q closed it already
                                if (!tabPane.closingEventsRunning.getAndSet(true))
                                    tabPane.fireWindowClosingEvents(false);
                                subStage.close();
                            });
                }
            }

            // Cleanup services when primary window is closing. Defer via runLater so it runs AFTER
            // the secondary-window close tasks queued above (FIFO) — otherwise those deferred closes
            // would hit an already shut-down persistence/support (rejected saves, lost secondary-
            // window persistence).
            if (appsGettingDestroyed) {
                javafx.application.Platform.runLater(
                        () -> {
                            try {
                                // Flush pending configurations before shutdown
                                support.persistence().flushPendingConfigurations(appPropertyManager);

                                // Remove display change listener
                                support.removeDisplayChangeListener(displayChangeRestorer);

                                // Shutdown services if this is the main window being destroyed — the support
                                // ends the group's persistence manager, too
                                support.shutdown();
                            } catch (Exception e) {
                                log.error("Error during service cleanup", e);
                            }
                        });
            }
        } else {
            // leave the window group
            support.removeWindow(this);
        }

        // notify all applications in the tabs about the closing event
        for (Tab tab : this.getTabs()) {
            Tablet app = this.getApplicationFromTab(tab);
            if (app != null) {
                // Notify the application about the closing event
                app.deinit(appsGettingDestroyed);
            }
        }

        // if we getting destroyed, we remove the configuration of this window id — in one write
        if (appsGettingDestroyed) {
            appPropertyManager.inSaveBatch(() -> {
                // remove the configuration for all applications of this window
                for (Tab tab : this.getTabs()) {
                    Tablet app = this.getApplicationFromTab(tab);
                    if (app != null) {
                        // remove the application configuration
                        appPropertyManager.removeApplicationID(app.getApplicationId());
                    }
                }
            });
        }
    }


    /**
     * Returns the support of this window group: the dragging of tabs, the display setup and its configuration freeze.
     * Package-private: its lifecycle ({@link DisplaySupport#shutdown()}) belongs to the primary window, its freeze to
     * the display restoration — a host never steers either.
     *
     * @return The support of this window group.
     */
    DisplaySupport getSupport()
    {
        if (support == null) {
            support = new DisplaySupport();
            support.addWindow(this);
        }
        return support;
    }


    /** Returns whether this TabPane belongs to the main window. */
    public boolean isPrimaryWindow()
    {
        return primaryWindow;
    }


    /**
     * Sets whether this TabPane belongs to the main window.
     *
     * @param primaryWindow Flag, whether this TabPane belongs to the main window and can not be
     *                          closed.
     */
    private void setPrimaryWindow(boolean primaryWindow)
    {
        this.primaryWindow = primaryWindow;
    }


    /**
     * Gets the color of the drag shadow.
     *
     * @return The color of the drag shadow.
     */
    public Color getDragColor()
    {
        return environment.dragColor();
    }


    /**
     * Is called internally by the Skin to get the ContextMenu for the plus tab.
     *
     * @return The ContextMenu for the plus tab.
     */
    public ContextMenu getPlusTabContextMenu()
    {
        if (!environment.plusMenuEntries().isEmpty()) {

            // Create menu items based on the plus menu entries
            ContextMenu contextMenu = new ContextMenu();
            for (PlusMenuEntry entry : environment.plusMenuEntries()) {
                MenuItem item = new MenuItem(entry.getTitle());
                item.setGraphic(environment.factory().createApplicationIcon(entry.getAppType()));
                if (!environment.factory().isAvailable(entry.getAppType()))
                    item.setDisable(true);
                item.setOnAction(e -> openApplication(entry.getAppType(), entry.getTitle()));
                contextMenu.getItems().add(item);
            }

            return contextMenu;
        } else {
            ContextMenu contextMenu = new ContextMenu();
            contextMenu.getItems().add(new MenuItem(text("plus.menu.empty")));
            return contextMenu;
        }
    }


    /**
     * Creates, initialises and adds a new application tab of {@code appType} — the same path the
     * "+" menu uses — and returns the application instance (or {@code null} when the factory yields
     * none the tab bar can host, see {@link TabletFactory#createApplicationInstance}).
     * Lets callers open an app programmatically instead of hand-building a tab.
     */
    public Tablet openApplication(String appType, String title)
    {
        if (!(environment.factory().createApplicationInstance(appType) instanceof AbstractTablet app)) {
            log.error("No application instance the tab bar can host for type: " + appType);
            return null;
        }
        Tab newTab = new Tab(title);
        newTab.setGraphic(environment.factory().createApplicationIcon(appType));
        newTab.setUserData(app);

        // the new application's ids and properties: one write of the properties file
        appPropertyManager.inSaveBatch(() -> {
            String displayId = "set"
                    + appPropertyManager.getDisplayIdForHash(this.getSupport().getLastDisplaySetupHash());
            String applicationId = "app" + appPropertyManager.getNextApplicationID();

            // listed in this window of the current display setup only, behind its tabs
            appPropertyManager.addApplicationID(displayId, this.getWindowId(), applicationId);

            app.init(this, newTab, appPropertyManager, appType, applicationId, this.getWindowId(), displayId);
            appPropertyManager.properties().setAppStringProperty(applicationId, "app-type", appType);
            appPropertyManager.properties().setAppStringProperty(applicationId, "title", title);
        });

        this.getTabs().add(newTab);
        this.getSelectionModel().select(newTab);
        return app;
    }


    /**
     * Checks if this TabPane is empty and closes the associated window if it is not the main
     * window.
     */
    public void checkEmptyAndClose()
    {

        // Skip automatic closing if disabled during restoration
        if (temporarilyDisableAutoClose) {
            return;
        }

        // Count actual content tabs (exclude plus tab from TabletPaneSkin)
        long contentTabCount = getTabs().stream().filter(tab -> !tab.getStyleClass().contains("plus-tab")).count();

        // If this is the primary window, we do not close it
        // Only close if there are NO content tabs (plus tab doesn't count)
        if (contentTabCount == 0 && !isPrimaryWindow() && getScene() != null
                && getScene().getWindow() instanceof Stage stage) {

            // Remove this window from all display configurations where it has no tabs
            cleanupWindowFromAllDisplayConfigurations();

            stage.close();
        }
    }


    /**
     * The tab panes of this window's group: the primary window first, then every secondary one still
     * open.
     *
     * @return a snapshot of the group's tab panes
     * @since 0.5.5
     */
    public List<TabletPane> windows()
    {
        return getSupport().windows();
    }


    /**
     * The application behind {@code tab}, or {@code null} — the public face of
     * the tab's user data, so a caller can look for an app without knowing how
     * a tab stores one.
     *
     * @since 0.5.5
     */
    public Tablet applicationOf(Tab tab)
    {
        return getApplicationFromTab(tab);
    }


    /**
     * Returns the application from the given tab.
     *
     * @param tab The tab to get the application from.
     * @return The application of the tab, or null if the tab is null or does not have a valid user
     *         data.
     */
    private Tablet getApplicationFromTab(Tab tab)
    {
        if (tab == null) {
            log.error("getApplicationFromTab: Tab is NULL, cannot get application.");
            return null;
        }
        Object userData = tab.getUserData();
        if (userData != null && userData instanceof Tablet) {
            return (Tablet) userData;
        } else {
            return null;
        }
    }


    /**
     * Restore all windows and applications from saved configuration. This method should be called
     * on the primary TabPane (win1) after it has been created and shown. The restore is staggered
     * over the following FX pulses; closing this window ends it early.
     */
    private void restoreFromConfiguration()
    {
        if (!this.isPrimaryWindow()) {
            log.warn("restoreFromConfiguration() should only be called on the primary window");
            return;
        }

        // A second run would orphan the first: closing cancels only the run held here, so the
        // orphan's open save batch would hold back the closing save past the exit
        if (this.restoreRun != null && !this.restoreRun.isFinished()) {
            log.warn("restoreFromConfiguration() called while a restore is still running — ignored");
            return;
        }

        this.restoreRun = LayoutRestorer.restoreWindowsAndApplications(this, environment.factory());
    }


    /**
     * Ensure that the current display hash is linked to the display setup. This is called during
     * primary TabPane initialization to create the hash-to-ID mapping in the configuration.
     */
    private void ensureDisplayHashIsLinked()
    {
        try {
            if (this.getSupport() != null) {
                String currentDisplayHash = this.getSupport().getLastDisplaySetupHash();
                if (currentDisplayHash != null && !currentDisplayHash.trim().isEmpty()) {
                    // Creates the hash-to-ID mapping and writes it when it is new; a known one is on disk
                    // already, so a start that changes nothing writes nothing here (StartupObserver)
                    appPropertyManager.getDisplayIdForHash(currentDisplayHash);
                }
            }
        } catch (Exception e) {
            log.error("Error ensuring display hash is linked", e);
        }
    }


    /**
     * Creates the tab pane of a new secondary window of this window's group — with this window's environment
     * and language.
     *
     * @param windowID The ID of the new window
     * @return A new TabletPane instance
     * @since 0.5.5
     */
    TabletPane newSecondaryPane(String windowID)
    {
        return new TabletPane(
                environment,
                locale,
                windowID,
                appPropertyManager,
                getSupport());
    }


    /**
     * Clean up this window from all display configurations where it has no tabs. This prevents
     * orphaned window references in configurations.
     */
    void cleanupWindowFromAllDisplayConfigurations()
    {
        try {
            // the removals and the final save: one write of the properties file
            appPropertyManager.inSaveBatch(() -> {
                String[] allDisplays = appPropertyManager.getDisplaySetupIDs();

                for (String displayId : allDisplays) {
                    String[] appsInWindow = appPropertyManager.getApplicationIDs(displayId, this.windowId);

                    // If this window has no apps in this display setup, remove it
                    if (appsInWindow.length == 0) {
                        appPropertyManager.removeWindowID(displayId, this.windowId);
                    }
                }

                // Save changes
                appPropertyManager.getPropertyManager().save();
            });

        } catch (Exception e) {
            log.error(
                    "Error cleaning up window " + this.windowId + " from display configurations",
                    e);
        }
    }
}
