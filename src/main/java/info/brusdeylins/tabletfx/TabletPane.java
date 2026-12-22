/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

// Imports
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.ResourceBundle;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.event.Event;
import javafx.event.EventDispatcher;
import javafx.event.EventHandler;
import javafx.scene.Scene;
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

/**
 * The TabletPane extends the JavaFX TabPane and adds the following features:
 *
 * <ul>
 * <li>Flag, whether this TabPane belongs to the main window.
 * <li>Automatically closes the associated window if no tabs are present and it is not the main
 * window.
 * <li>Draggable Tabs to reorder the tabs.
 * <li>Draggable Tabs outside the window to create a new window with the dragged tab.
 * </ul>
 *
 * <p>
 * The window work beyond the tabs lives in package-private collaborators: {@code WindowPlacementTracker}
 * (one per window) restores and persists the window's placement, {@code DisplayChangeRestorer} (the primary
 * window's only) restores the group after a display change, {@code SecondaryWindowOpener} opens every
 * secondary window and {@code TabTearOff} tears a dragged tab off into a window of its own. The state of the
 * window group — its windows, the configuration freeze and the display change grace — lives in the group's
 * {@code DisplaySupport}, never in a static field.
 *
 * <p>
 * Hiding the primary window closes the group for good: it cannot be shown again. A host that only wants it out of the
 * way minimizes it.
 *
 * @see TabPane
 * @author Matthias Brusdeylins
 */
public class TabletPane extends TabPane
{

    // Logger
    private static final Logger log = System.getLogger(TabletPane.class.getName());

    // The bundle of the framework's own texts
    private static final String TEXTS = "info.brusdeylins.tabletfx.i18n.tabletfx";

    // This Flag indicates whether this TabletPane belongs to the main window.
    private final boolean primaryWindow;

    // What the host handed over: title, drag color, store, factory, plus menu, startup observer, scene fill
    private final TabletEnvironment environment;

    // The language of the framework's own texts, the same in every window of the group (setLocale)
    private Locale locale;

    // The Support for the dragging of tabs.
    private DisplaySupport support = null;

    // the LayoutStore
    private final LayoutStore layoutStore;

    // the window ID
    private final String windowId;

    // is closing events running - thread-safe
    private final AtomicBoolean closingEventsRunning = new AtomicBoolean(false);

    // the group was restored already, or is right now
    private boolean restoreStarted;

    // the staggered restore of the primary window, while it may still be running
    private LayoutRestorer.RestoreRun restoreRun;

    // The restorer of the group after a display change — the primary window's only, null otherwise
    private final DisplayChangeRestorer displayChangeRestorer;

    // Flag to temporarily disable automatic window closing during restoration
    private volatile boolean temporarilyDisableAutoClose = false;

    // Keeps the close request with its tab: an added handler, so the host's Tab.setOnCloseRequest replaces nothing
    private final EventHandler<Event> closeRequestListener = (event) -> ((Tab) event.getSource())
            .getProperties().put(Tab.TAB_CLOSE_REQUEST_EVENT, event);

    // The tablets of closed tabs whose closing work is still to do — see closeIfRequested()
    private final Deque<AbstractTablet> closing = new ArrayDeque<>();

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


    /** The framework's own look, below every stylesheet of the application. */
    @Override
    public String getUserAgentStylesheet()
    {
        return TabletPane.class.getResource("tabletfx.css").toExternalForm();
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
        this.layoutStore = new LayoutStore(environment.configStore());
        this.primaryWindow = true;

        // Ensure current display hash is linked to display setup on first start
        this.ensureDisplayHashIsLinked();

        // The window group's persistence manager is owned and ended by its DisplaySupport
        this.placement = new WindowPlacementTracker(windowId, layoutStore, getSupport(),
                getSupport().persistence());
        this.initListeners();

        // The primary window alone restores the group after a display change
        this.displayChangeRestorer = new DisplayChangeRestorer(this);
        getSupport().addDisplayChangeListener(displayChangeRestorer);
        getSupport().setReturnWindows(displayChangeRestorer::returnWindows);
    }


    /**
     * Constructs a new non-primary TabletPane with the given support. Normally called by the
     * TabletPane itself.
     *
     * @param environment The environment of the primary window, inherited.
     * @param locale      The current language of the group's framework texts.
     * @param windowID    The ID of the new window.
     * @param layoutStore The LayoutStore of the window group.
     * @param support     The support for the dragging of tabs, which groups multiple TabletPanes together.
     */
    private TabletPane(
            TabletEnvironment environment,
            Locale locale,
            String windowID,
            LayoutStore layoutStore,
            DisplaySupport support)
    {
        super();

        if (layoutStore == null) {
            throw new IllegalArgumentException("LayoutStore must not be NULL.");
        }

        if (support == null) {
            throw new IllegalArgumentException("DisplaySupport must not be NULL.");
        }

        this.environment = environment;
        this.locale = locale;
        this.windowId = windowID;
        this.layoutStore = layoutStore;
        this.support = support;
        this.primaryWindow = false;
        this.placement = new WindowPlacementTracker(windowId, layoutStore, support, support.persistence());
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
     * Package-private getter for the layout store. Only accessible within
     * the package.
     *
     * @return the layoutStore
     */
    LayoutStore getLayoutStore()
    {
        return this.layoutStore;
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
        windows().forEach((pane) -> {
            pane.locale = language;

            // a secondary window carries the framework's title unless the host has one
            if (!pane.isPrimaryWindow() && environment.windowTitle() == null && pane.getScene() != null
                    && pane.getScene().getWindow() instanceof Stage stage)
                stage.setTitle(pane.getWindowTitle());
        });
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
        ResourceBundle bundle = ResourceBundle.getBundle(TEXTS, locale);

        // Without a translation, Java takes the one of the system language; a Control against it fails in a module
        if (!bundle.getLocale().getLanguage().equals(locale.getLanguage()))
            bundle = ResourceBundle.getBundle(TEXTS, Locale.ROOT);
        return bundle.getString(key);
    }


    /**
     * The placement of this window.
     *
     * @return the placement tracker
     * @since 0.1.0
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
     * @since 0.1.0
     */
    boolean suspendAutoClose(boolean suspend)
    {
        boolean before = this.temporarilyDisableAutoClose;
        this.temporarilyDisableAutoClose = suspend;
        return before;
    }


    /**
     * Moves the configuration of a tab that has arrived in this pane: its tablet belongs to this window from now on,
     * in the order of the tabs. The caller has moved the tab itself already.
     *
     * @param tab           The moved tab, in this pane already.
     * @param sourceTabPane The pane the tab came from.
     */
    void moveTabConfigFromPane(Tab tab, TabletPane sourceTabPane)
    {

        if (tab == null || sourceTabPane == null) {
            log.log(Level.ERROR,
                    "moveTabConfigFromPane: Tab or source TabPane is NULL, cannot move the configuration.");
            return;
        }

        // Update the tablet instance in the tab's user data
        AbstractTablet tablet = this.getTabletFromTab(tab);
        if (tablet != null) {
            tablet.tabPane = this;

            // the move and the new order: one write of the properties file
            layoutStore.inSaveBatch(() -> {
                // amid a display change the new setup may list it in another window than the one it sits in
                for (String listing : layoutStore.getWindowIDs(tablet.getDisplayId()))
                    if (!listing.equals(this.getWindowId()) && Arrays.asList(layoutStore
                            .getTabletIDs(tablet.getDisplayId(), listing)).contains(tablet.getId()))
                        layoutStore.moveTabletID(
                                tablet.getDisplayId(), listing, this.getWindowId(), tablet.getId());

                layoutStore.moveTabletID(
                        tablet.getDisplayId(),
                        sourceTabPane.getWindowId(),
                        this.getWindowId(),
                        tablet.getId());
                tablet.setDisplayAndWindowId(tablet.getDisplayId(), this.getWindowId());

                // get the tablet ids in the order of the tabs
                String[] tabletIds = this.getTabs().stream().map(this::getTabletFromTab).filter(Objects::nonNull)
                        .map(Tablet::getId).toArray(String[]::new);

                // update the tablet order in the configuration
                layoutStore.setTabletIDsForWindow(
                        tablet.getDisplayId(), this.getWindowId(), tabletIds);
            });
        } else {
            log.log(Level.ERROR, "moveTabConfigFromPane: Tablet from tab is NULL, cannot move the configuration.");
        }
    }


    /**
     * Registers the listeners of the tab list, and those of the Stage as soon as this pane is in one. Called once by
     * the constructor.
     */
    private void initListeners()
    {
        // Independent of the window: a tab opened before the pane has one is closed as every other tab
        registerTabPaneListeners();

        // The window of the current scene only — a scene the pane has left counts no more
        this.sceneProperty().flatMap(Scene::windowProperty).addListener((obs, oldWindow, newWindow) -> {
            if (newWindow instanceof Stage stage)
                registerStageListeners(stage);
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
            log.log(Level.ERROR, "Stage is NULL, cannot register listeners.");
            return;
        }
        if (stage.getProperties().containsKey(this)) {
            return;
        }
        stage.getProperties().put(this, "TabletPaneListenersInstalled");

        // restore the window properties from the configuration
        placement.restore(stage,
                "set" + layoutStore.getDisplayIdForHash(getSupport().getLastDisplaySetupHash()));

        // Add window state change listeners for real-time persistence
        placement.attach(stage);

        // a minimised window shows none of its tabs: its tablets hear it as their tab hiding
        stage.iconifiedProperty().addListener(
                (obs, was, iconified) -> {
                    for (Tab tab : this.getTabs()) {
                        if (this.getTabletFromTab(tab) instanceof AbstractTablet tablet) {
                            tablet.refreshTabShown();
                        }
                    }
                });

        // closing events — a close request alone closes nothing, the host may still consume it
        EventHandler<WindowEvent> closed = (event) -> {
            // a host may have moved the pane to another stage meanwhile
            if (!(getScene() != null && getScene().getWindow() instanceof Stage current) || current == stage)
                closeOnce(isClosedForGood());
        };
        stage.addEventHandler(WindowEvent.WINDOW_HIDING, closed);

        // behind the closing work, which saves the state: on macOS the toolkit can block the FX thread for good while
        // it closes a window in native fullscreen
        stage.addEventHandler(WindowEvent.WINDOW_HIDING, (event) -> stage.setFullScreen(false));
        stage.addEventHandler(WindowEvent.WINDOW_HIDDEN, closed);
        if (this.isPrimaryWindow()) {
            holdGroupOnVeto(stage);
            stage.addEventHandler(WindowEvent.WINDOW_SHOWN, (event) -> {
                if (closingEventsRunning.get())
                    log.log(Level.ERROR,
                            "The primary window is shown again, but hiding it closed the window group for good");
            });
        } else
            stage.addEventHandler(WindowEvent.WINDOW_CLOSE_REQUEST, (event) -> {
                if (getSupport().isCloseVetoed())
                    event.consume();
            });

        // The primary window restores its group once per stage, behind its first show
        if (this.isPrimaryWindow())
            restoreOnceShown(stage);
    }


    /* A secondary window closed by the user takes its tablets along; the exit of the group keeps them. */
    private boolean isClosedForGood()
    {
        return !isPrimaryWindow() && !getSupport().isExiting();
    }


    /* Does the closing work of this window, unless it is done already. */
    private void closeOnce(boolean closedForGood)
    {
        if (!closingEventsRunning.getAndSet(true))
            fireWindowClosingEvents(closedForGood);
    }


    /**
     * Keeps the secondary windows open, too, when the host consumes a close request of the primary {@code stage}:
     * Cmd+Q asks every window in one event, and a secondary window closed alone loses its tablets for good.
     */
    private void holdGroupOnVeto(Stage stage)
    {
        EventDispatcher dispatcher = stage.getEventDispatcher();
        stage.setEventDispatcher((event, tail) -> {
            if (event.getEventType() == WindowEvent.WINDOW_CLOSE_REQUEST)
                windows().forEach((pane) -> pane.placement.beforeClose());
            Event result = dispatcher.dispatchEvent(event, tail);
            if (event.getEventType() == WindowEvent.WINDOW_CLOSE_REQUEST && (result == null || result.isConsumed()))
                getSupport().vetoClose();
            return result;
        });
    }


    /**
     * Starts the restore behind the first show of {@code stage}, never against a hidden one: show() runs CSS and
     * layout over the whole scene graph at once and a hidden stage gets no pulse, so every tablet restored before
     * would load that single pass.
     */
    private void restoreOnceShown(Stage stage)
    {
        if (stage.isShowing()) {
            Platform.runLater(this::autoRestore);
        } else {
            stage.addEventHandler(WindowEvent.WINDOW_SHOWN, new EventHandler<WindowEvent>() {
                @Override
                public void handle(WindowEvent event)
                {
                    stage.removeEventHandler(WindowEvent.WINDOW_SHOWN, this);
                    windows().forEach((pane) -> pane.getTabs().stream()
                            .filter((tab) -> tab.getUserData() instanceof Tablet)
                            .forEach((tab) -> environment.observe(StartupObserver::tabletAtShow)));

                    // WINDOW_SHOWN fires after the CSS and layout pass of show(): the restore queues behind it
                    Platform.runLater(TabletPane.this::autoRestore);
                }
            });
        }
    }


    /* the restore started by the window itself: a failure must not reach the FX thread's handler */
    private void autoRestore()
    {
        // shown and hidden at once: nothing may open behind the closed group; nor twice for a pane moved to
        // another stage
        if (closingEventsRunning.get() || restoreStarted)
            return;
        restoreStarted = true;
        try {
            restoreFromConfiguration();
        } catch (Exception e) {
            log.log(Level.ERROR, "Error during auto-restore", e);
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
                                // removed before added: a replaced list holds a tab that stays in both
                                change.getRemoved().forEach((removed) -> {
                                    removed.removeEventHandler(Tab.TAB_CLOSE_REQUEST_EVENT, closeRequestListener);
                                    closeIfRequested(removed);
                                    checkEmptyAndClose();
                                });

                                change.getAddedSubList().forEach((added) -> added.addEventHandler(
                                        Tab.TAB_CLOSE_REQUEST_EVENT, closeRequestListener));

                                // Trigger configuration save when tabs are reordered
                                if (change.wasPermutated()
                                        || change.wasAdded()
                                        || change.wasRemoved()) {
                                    placement.saveSoon();
                                }

                                // the tab order of this window — a restore places the tabs itself
                                if (change.wasPermutated() || change.wasAdded())
                                    saveTabOrder();
                            }
                        });
    }


    /*
     * Closes the tablet of a removed tab for good, when the user closed the tab: the removal follows its close
     * request, unless a handler of the host consumed that one. Every other removal only moves the tab. The work itself
     * waits until the tab list has told its change: a tablet closing a tab beside its own from onDeinit would
     * break the list for good.
     */
    private void closeIfRequested(Tab removed)
    {
        if (!(removed.getProperties().remove(Tab.TAB_CLOSE_REQUEST_EVENT) instanceof Event request)
                || request.isConsumed())
            return;
        AbstractTablet tablet = this.getTabletFromTab(removed);
        if (tablet != null) {
            closing.add(tablet);
            Platform.runLater(this::finishCloses);
        }
    }


    /* Ends the tablets of the closed tabs — at the latest when their window closes. */
    private void finishCloses()
    {
        for (AbstractTablet tablet = closing.poll(); tablet != null; tablet = closing.poll()) {
            tablet.deinit(true);
            try {
                layoutStore.removeTabletID(tablet.getId());
            } catch (RuntimeException e) {
                log.log(Level.ERROR, "Error removing the configuration of tablet " + tablet.getId(), e);
            }
        }
    }


    /** Takes a tab off this window to move it — no close, even while a handler still asks the user about one. */
    void takeOff(Tab tab)
    {
        tab.getProperties().remove(Tab.TAB_CLOSE_REQUEST_EVENT);
        this.getTabs().remove(tab);
    }


    /**
     * Runs {@code action} behind the staggered restore of this primary window — at once when none runs, never when
     * the window closes while it runs.
     *
     * @param action the action
     * @since 0.9.0
     */
    void whenRestored(Runnable action)
    {
        if (restoreRun == null)
            action.run();
        else
            restoreRun.whenFinished(action);
    }


    /* Whether the group's startup restore or display change restore runs — both own the tab order meanwhile */
    private boolean layoutRestoring()
    {
        LayoutRestorer.RestoreRun run = windows().getFirst().restoreRun;
        return getSupport().isConfigurationFrozen() || run != null && !run.isFinished();
    }


    /**
     * Writes the order of this window's tabs into its list of the current display setup, when it differs — not while a
     * restore runs, which calls it at its end.
     */
    void saveTabOrder()
    {
        if (layoutRestoring())
            return;
        List<String> tabletIds = getTabs().stream()
                .map(this::getTabletFromTab)
                .filter((tablet) -> tablet != null && windowId.equals(tablet.getWindowId()))
                .map(Tablet::getId)
                .toList();
        String displayId = "set" + layoutStore.getDisplayIdForHash(getSupport().getLastDisplaySetupHash());
        List<String> listed = Arrays.stream(layoutStore.getTabletIDs(displayId, windowId))
                .map((id) -> id.trim().toLowerCase(Locale.ROOT))
                .filter(tabletIds::contains)
                .toList();
        if (!tabletIds.isEmpty() && !tabletIds.equals(listed))
            layoutStore.setTabletIDsForWindow(displayId, windowId, tabletIds.toArray(String[]::new));
    }


    /**
     * Prepares the exit of the application: marks the window group as exiting — every window then persists the
     * placement it had before the exit — and takes every stage out of macOS native fullscreen, as the toolkit
     * exit hangs behind a fullscreen stage (JDK-8176813, fixed in JavaFX 25). Then every window does its closing
     * work: its placement is persisted and its tablets are deinitialized, as {@code Platform.exit()} closes no
     * window. The secondary windows close, the primary one stays on screen until the host exits, but is of no use
     * any more. {@code onReady} hears once, behind the closing work: {@code true} when the toolkit can exit,
     * {@code false} when a fullscreen exit did not return within 2 s — the host then skips the toolkit exit. Primary
     * window and FX thread only.
     *
     * <p>
     * A host with several window groups prepares them all before one of them waits: the fullscreen exit takes the
     * windows of every group along.
     *
     * <p>
     * A host that consumes the close request of the primary window, to ask the user first for example, ends the
     * application through this method.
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
                closeGroup(() -> onReady.accept(false));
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
        Platform.runLater(() -> {
            if (reported.compareAndSet(false, true)) {
                cap.stop();
                closeGroup(() -> onReady.accept(true));
            }
        });
    }


    /*
     * The closing work of every window of the exiting group, then {@code done}. The primary window goes first: it
     * closes the stages of the secondary ones behind this, in case the host goes on without a toolkit exit.
     */
    private void closeGroup(Runnable done)
    {
        for (TabletPane pane : windows()) {
            try {
                pane.closeOnce(false);
            } catch (RuntimeException e) {
                log.log(Level.ERROR, "Error closing window " + pane.getWindowId(), e);
            }
        }
        done.run();
    }


    /** The closing events of this window, as closing it fires them — package-private test seam. */
    void fireWindowClosingEventsForTest(boolean closedForGood)
    {
        fireWindowClosingEvents(closedForGood);
    }


    /**
     * Fires the closing events for this window.
     *
     * <p>
     * This method is called when the TabPane is closed, e.g. when the window is closed.
     *
     * @param closedForGood Flag, whether the tablets are closed for good; false when they are restored on the
     *                          next start.
     */
    private void fireWindowClosingEvents(boolean closedForGood)
    {
        finishCloses();

        // Closing the primary window exits the group: every window takes its exit snapshot before a settle stops
        if (this.isPrimaryWindow())
            getSupport().markExiting();

        // A restore still running ends here: its held-back property write must land before the closing one
        if (this.restoreRun != null)
            this.restoreRun.cancel();

        // A settle still running would save the closed window's placement again later
        placement.stop();
        if (closedForGood)
            placement.discardPending();

        // save the window size, position and state
        if (!closedForGood && this.getScene() != null && this.getScene().getWindow() instanceof Stage stage) {
            // save the window placement at once — a failure must not skip the closing work below
            try {
                placement.persistNow(stage);
            } catch (Exception e) {
                log.log(Level.ERROR, "Error saving the window configuration of closing window " + this.windowId, e);
            }
        }

        // call all sub instances of TabletPane
        if (this.isPrimaryWindow()) {
            // The closing work of the secondary windows is done here: a host may exit the toolkit as soon as the
            // primary window is hidden, and that drops every queued task. Only their stages close behind it
            for (TabletPane tabPane : support.windows()) {
                if (tabPane.isPrimaryWindow())
                    continue;
                try {
                    tabPane.closeOnce(false);
                } catch (RuntimeException e) {
                    log.log(Level.ERROR, "Error closing window " + tabPane.getWindowId(), e);
                }
                if (tabPane.getScene() != null && tabPane.getScene().getWindow() instanceof Stage subStage)
                    Platform.runLater(subStage::close);
            }
            support.persistence().flushPendingConfigurations(layoutStore);

            // Cleanup services when primary window is closing, behind the stages closed above
            Platform.runLater(
                    () -> {
                        try {
                            // Remove display change listener
                            support.removeDisplayChangeListener(displayChangeRestorer);

                            // Shutdown services as the main window is gone — the support ends the
                            // group's persistence manager, too
                            support.shutdown();
                        } catch (Exception e) {
                            log.log(Level.ERROR, "Error during service cleanup", e);
                        }
                    });
        } else {
            // leave the window group
            support.removeWindow(this);
        }

        // notify all tablets in the tabs about the closing event — a copy, as they may open or close tabs
        List<AbstractTablet> tablets = this.getTabs().stream().map(this::getTabletFromTab).filter(Objects::nonNull)
                .toList();
        tablets.forEach((tablet) -> tablet.deinit(closedForGood));

        // closed for good: remove the configuration of its tablets — in one write
        if (closedForGood) {
            layoutStore.inSaveBatch(() -> {
                // remove the configuration for all tablets of this window
                tablets.forEach((tablet) -> layoutStore.removeTabletID(tablet.getId()));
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
     * Gets the color of the drag shadow.
     *
     * @return The color of the drag shadow.
     */
    Color getDragColor()
    {
        return environment.dragColor();
    }


    /**
     * Is called internally by the Skin to get the ContextMenu for the plus tab.
     *
     * @return The ContextMenu for the plus tab.
     */
    ContextMenu getPlusTabContextMenu()
    {
        // Create menu items based on the plus menu entries
        ContextMenu contextMenu = new ContextMenu();
        for (PlusMenuEntry entry : environment.plusMenuEntries()) {
            MenuItem item = new MenuItem(entry.title());
            item.setGraphic(environment.factory().createIcon(entry.type()));
            item.setDisable(!environment.factory().isAvailable(entry.type()));
            item.setOnAction(e -> openTablet(entry.type(), entry.title()));
            contextMenu.getItems().add(item);
        }

        if (contextMenu.getItems().isEmpty())
            contextMenu.getItems().add(new MenuItem(text("plus.menu.empty")));
        return contextMenu;
    }


    /**
     * Creates, initialises and adds a new tab with a tablet of {@code type} — the same path the
     * "+" menu uses — and returns the tablet instance (or {@code null} when the factory yields
     * none the tab bar can host, see {@link TabletFactory#createTablet}).
     * Lets callers open a tablet programmatically instead of hand-building a tab.
     *
     * @param type  the type of the tablet
     * @param title the title of its tab
     * @return the tablet, or {@code null} for none
     */
    public Tablet openTablet(String type, String title)
    {
        if (!(environment.factory().createTablet(type) instanceof AbstractTablet tablet)) {
            log.log(Level.ERROR, "No tablet instance the tab bar can host for type: " + type);
            return null;
        }
        Tab newTab = new Tab(title);
        newTab.setGraphic(environment.factory().createIcon(type));
        newTab.setUserData(tablet);

        // the new tablet's ids and properties: one write of the properties file
        layoutStore.inSaveBatch(() -> {
            String displayId = "set"
                    + layoutStore.getDisplayIdForHash(this.getSupport().getLastDisplaySetupHash());
            String tabletId = "app" + layoutStore.getNextTabletID();

            // listed in this window of the current display setup only, behind its tabs
            layoutStore.addTabletID(displayId, this.getWindowId(), tabletId);

            tablet.init(this, newTab, layoutStore, type, tabletId, this.getWindowId(), displayId);
        });

        this.getTabs().add(newTab);
        this.getSelectionModel().select(newTab);
        return tablet;
    }


    /**
     * Closes the tab of {@code tablet} for good, in whichever window of the group it is — as its close button does, but
     * without asking a close request handler. Taking the tab off its pane instead only moves it: the tablet
     * keeps its configuration and is back on the next start.
     *
     * @param tablet the tablet to close
     * @return whether a window of the group had it open
     * @since 0.9.0
     */
    public boolean closeTablet(Tablet tablet)
    {
        for (TabletPane window : windows())
            for (Tab tab : window.getTabs())
                if (tablet != null && window.getTabletFromTab(tab) == tablet) {
                    tab.getProperties().put(Tab.TAB_CLOSE_REQUEST_EVENT,
                            new Event(tab, tab, Tab.TAB_CLOSE_REQUEST_EVENT));
                    window.getTabs().remove(tab);
                    Event.fireEvent(tab, new Event(tab, tab, Tab.CLOSED_EVENT));
                    window.finishCloses();
                    return true;
                }
        return false;
    }


    /**
     * Checks if this TabPane is empty and closes the associated window if it is not the main
     * window.
     */
    void checkEmptyAndClose()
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
     * @since 0.1.0
     */
    public List<TabletPane> windows()
    {
        return getSupport().windows();
    }


    /**
     * The tablet behind {@code tab}, or {@code null} — the public face of
     * the tab's user data, so a caller can look for a tablet without knowing how
     * a tab stores one.
     *
     * @param tab the tab
     * @return its tablet, or {@code null}
     * @since 0.1.0
     */
    public Tablet tabletOf(Tab tab)
    {
        return getTabletFromTab(tab);
    }


    /**
     * Returns the tablet from the given tab.
     *
     * @param tab The tab to get the tablet from.
     * @return The tablet of the tab, or null if the tab is null or does not have a valid user
     *         data.
     */
    AbstractTablet getTabletFromTab(Tab tab)
    {
        if (tab == null) {
            log.log(Level.ERROR, "getTabletFromTab: Tab is NULL, cannot get tablet.");
            return null;
        }
        return tab.getUserData() instanceof AbstractTablet tablet ? tablet : null;
    }


    /**
     * Restores all windows and tablets from the saved configuration, once and for the primary window only — see
     * {@link #autoRestore()}. The restore is staggered over the following FX pulses; closing this window ends it early.
     */
    private void restoreFromConfiguration()
    {
        this.restoreRun = LayoutRestorer.restoreWindowsAndTablets(this, environment.factory());

        // what the user reordered while it ran
        whenRestored(() -> windows().forEach(TabletPane::saveTabOrder));
    }


    /**
     * Ensure that the current display hash is linked to the display setup. This is called during
     * primary TabPane initialization to create the hash-to-ID mapping in the configuration.
     */
    private void ensureDisplayHashIsLinked()
    {
        try {
            // Creates the hash-to-ID mapping and writes it when it is new; a known one is on disk
            // already, so a start that changes nothing writes nothing here (StartupObserver)
            layoutStore.getDisplayIdForHash(this.getSupport().getLastDisplaySetupHash());
        } catch (Exception e) {
            log.log(Level.ERROR, "Error ensuring display hash is linked", e);
        }
    }


    /**
     * Creates the tab pane of a new secondary window of this window's group — with this window's environment
     * and language.
     *
     * @param windowID The ID of the new window
     * @return A new TabletPane instance
     * @since 0.1.0
     */
    TabletPane newSecondaryPane(String windowID)
    {
        return new TabletPane(
                environment,
                locale,
                windowID,
                layoutStore,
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
            layoutStore.inSaveBatch(() -> {
                String[] allDisplays = layoutStore.getDisplaySetupIDs();

                for (String displayId : allDisplays) {
                    String[] tabletsInWindow = layoutStore.getTabletIDs(displayId, this.windowId);

                    // If this window has no tablets in this display setup, remove it
                    if (tabletsInWindow.length == 0) {
                        layoutStore.removeWindowID(displayId, this.windowId);
                    }
                }

                // Save changes
                layoutStore.getConfigStore().save();
            });

        } catch (Exception e) {
            log.log(Level.ERROR, "Error cleaning up window " + this.windowId + " from display configurations", e);
        }
    }
}
