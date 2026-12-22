/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import javafx.application.Platform;
import javafx.scene.control.Tab;
import javafx.stage.WindowEvent;

/**
 * Manager for restoring TabletPane windows and tablets from saved configuration when the
 * application starts up.
 *
 * @author Matthias Brusdeylins
 */
final class LayoutRestorer
{

    // Logger
    private static final Logger log = System.getLogger(LayoutRestorer.class.getName());

    private LayoutRestorer()
    {
    }


    /**
     * Restore all windows and tablets from the saved configuration for the current display
     * setup — staggered, one window or tablet per FX pulse (see {@link RestoreRun}).
     *
     * @param primaryTabPane The primary TabletPane (win1)
     * @param factory        The tablet factory
     * @return the running restore, or {@code null} when nothing can be restored
     */
    static RestoreRun restoreWindowsAndTablets(
            TabletPane primaryTabPane,
            TabletFactory factory)
    {
        return restoreWindowsAndTablets(primaryTabPane, factory, Platform::runLater);
    }


    /**
     * {@link #restoreWindowsAndTablets(TabletPane, TabletFactory)} with the
     * scheduler of the next step given — the FX pulse in the application, a hand-driven queue in a test.
     */
    static RestoreRun restoreWindowsAndTablets(
            TabletPane primaryTabPane,
            TabletFactory factory,
            Executor pulse)
    {
        if (primaryTabPane == null || factory == null) {
            log.log(Level.ERROR, "Primary TabPane or tablet factory is null, cannot restore windows");
            return null;
        }
        TabletEnvironment environment = primaryTabPane.environment();
        environment.observe(StartupObserver::restoreStarted);

        LayoutStore layoutStore = primaryTabPane.getLayoutStore();
        RestoreRun run = new RestoreRun(layoutStore.getConfigStore(), pulse, environment);

        /*
         * One tablet id = one live tab. Shared across the whole restore so an id listed in two
         * window lists cannot come up twice — the user would see two tabs of the same tablet
         * (same persisted state, same instance properties) with no way to tell them apart.
         */
        Set<String> alreadyRestored = new HashSet<>();

        // The tablets with a tab open before the run, each counted once as in place (see restoreTablet)
        Set<String> openBefore = new HashSet<>();

        try {
            // A tab opened before the restore runs is in place already: it is listed, but not built twice
            for (TabletPane window : primaryTabPane.windows())
                for (Tab tab : window.getTabs())
                    if (window.tabletOf(tab) instanceof Tablet live && live.getId() != null)
                        openBefore.add(LayoutStore.normalized(live.getId()));
            alreadyRestored.addAll(openBefore);

            DisplaySupport support = primaryTabPane.getSupport();

            // Purge configuration corpses BEFORE restoring: dev kills skip the tab-close
            // cleanup path, so orphaned tablet entries otherwise accumulate forever
            purgeOrphanedTablets(layoutStore);

            // Get current display hash and corresponding display ID
            String currentDisplayHash = support.getLastDisplaySetupHash();
            String displayId = "set" + layoutStore.getDisplayIdForHash(currentDisplayHash);

            // A tablet opened under another display setup is listed there only: it joins win1, as a
            // display change places it
            for (String tabletId : listedByOtherSetupsOnly(layoutStore, displayId))
                layoutStore.addTabletID(displayId, "win1", tabletId);

            // Get all window IDs for this display setup
            String[] windowIDs = layoutStore.getWindowIDs(displayId);

            for (String windowId : windowIDs) {
                // None of its types is registered in this start: the window stays persisted, but does not open empty
                if (!"win1".equals(windowId)
                        && Arrays.stream(layoutStore.getTabletIDs(displayId, windowId))
                                .noneMatch((id) -> hasRegisteredType(layoutStore, factory, id)))
                    continue;

                // A secondary window is created in its own step, right before its tablets
                WindowRestore window = new WindowRestore();
                if ("win1".equals(windowId))
                    window.tabPane = primaryTabPane;
                else
                    run.add(() -> {
                        window.tabPane = openSecondaryWindow(primaryTabPane, windowId, displayId);
                        if (window.tabPane == null)
                            return;

                        // Its only tab closed before the others are up must not close it, and them with it
                        window.tabPane.suspendAutoClose(true);

                        // Closed by the user mid-restore: the window takes no further tablets
                        window.tabPane.getScene().getWindow().addEventHandler(
                                WindowEvent.WINDOW_HIDDEN, (e) -> {
                                    window.tabPane = null;

                                    /*
                                     * Its pending tablets go with it, as its restored ones do, but for those
                                     * this start cannot open; an exit cancels the run first and keeps them all.
                                     */
                                    if (!run.isFinished())
                                        for (String pendingId : window.pending)
                                            if (!alreadyRestored.contains(LayoutStore.normalized(pendingId))
                                                    && hasRegisteredType(layoutStore, factory, pendingId))
                                                layoutStore.removeTabletID(pendingId);
                                    window.pending.clear();
                                });
                    });

                // Get all tablet IDs for this window in the correct order
                for (String tabletId : layoutStore.getTabletIDs(displayId, windowId)) {
                    window.pending.add(tabletId);
                    run.add(() -> {
                        window.pending.remove(tabletId);
                        if (window.tabPane != null
                                && restoreTablet(window.tabPane, displayId, windowId, factory,
                                        layoutStore, alreadyRestored, openBefore, tabletId,
                                        window.restored))
                            window.restored++;
                    });
                }

                // Select the first tab once the window is complete — earlier, the focus would jump
                run.add(() -> {
                    if (window.tabPane == null)
                        return;
                    if (window.restored > 0)
                        window.tabPane.getSelectionModel().selectFirst();
                    // Nothing came up in it, a tablet that could not be created for example: its configuration stays
                    window.tabPane.suspendAutoClose(false);
                    window.tabPane.checkEmptyAndClose();
                });
            }

        } catch (Exception | LinkageError e) {
            log.log(Level.ERROR, "Error during window restoration", e);
        }

        run.schedule();
        return run;
    }


    /**
     * The tab pane of one window under restore, how many of its tablets are in place and which
     * ones have not had their step yet.
     */
    private static final class WindowRestore
    {
        private TabletPane tabPane;
        private int restored;
        private final Deque<String> pending = new ArrayDeque<>();
    }


    /**
     * A staggered restore: ONE step — a secondary window or a tablet — per FX pulse, so the
     * window takes input and repaints between two tablets instead of freezing for the whole
     * restore. Every tablet still restores in full, data paths included; only the timing
     * changes. The property saves of the restore are batched into one write when the run ends.
     *
     * <p>
     * Confined to the FX thread: it is started, stepped and cancelled there, and the save batch it
     * holds belongs to that thread.
     *
     * @since 0.1.0
     */
    static final class RestoreRun
    {
        private final Deque<Runnable> steps = new ArrayDeque<>();
        private final ConfigStore properties;
        private final Executor pulse;
        private final TabletEnvironment environment;
        private final List<Runnable> afterwards = new ArrayList<>();
        private boolean finished;


        /* Opens the save batch of the whole restore — finish() closes it. */
        private RestoreRun(ConfigStore properties, Executor pulse, TabletEnvironment environment)
        {
            this.properties = properties;
            this.pulse = pulse;
            this.environment = environment;
            properties.beginBatch();
        }


        /* Queues one step behind the ones already added — the steps run in this order. */
        private void add(Runnable step)
        {
            steps.add(step);
        }


        /* A pulse that cannot be scheduled (toolkit gone) ends the run — an open batch holds back every save. */
        private void schedule()
        {
            try {
                pulse.execute(this::next);
            } catch (RuntimeException e) {
                log.log(Level.ERROR, "Window restoration could not schedule its next step — ending it", e);
                finish();
            }
        }


        /* Runs the next step in this pulse and schedules the one after; an empty queue ends the run. */
        private void next()
        {
            if (finished)
                return;
            Runnable step = steps.poll();
            if (step == null) {
                finish();
                return;
            }
            try {
                step.run();
            } catch (Exception | LinkageError e) {
                log.log(Level.ERROR, "Error during window restoration", e);
            } catch (Error e) {
                // The chain of steps ends here: the batch must not stay open for the whole session
                finish();
                throw e;
            }
            this.schedule();
        }


        /**
         * Ends the run early — its window closes. The owed property write lands now, ahead of the
         * closing one; the tablets not restored yet stay persisted for the next start.
         */
        void cancel()
        {
            afterwards.clear();
            finish();
        }


        /** Runs {@code action} once every step ran — at once when the run is over; a cancelled run drops it. */
        void whenFinished(Runnable action)
        {
            if (finished)
                action.run();
            else
                afterwards.add(action);
        }


        /** Whether every step ran (or the run was cancelled). */
        boolean isFinished()
        {
            return finished;
        }


        /* Ends the run once: closes its save batch, tells the observer and runs the waiting actions. */
        private void finish()
        {
            if (finished)
                return;
            finished = true;
            steps.clear();
            // The store may be the host's: a failure must not hold up a display change waiting for the end
            try {
                properties.endBatch();
            } catch (RuntimeException e) {
                log.log(Level.ERROR, "Error at the end of the window restoration", e);
            }
            environment.observe(StartupObserver::restoreFinished);
            afterwards.forEach(Runnable::run);
        }
    }


    /**
     * Startup configuration GC: removes persisted tablets that can never be restored, so
     * corpses from dev kills do not accumulate forever.
     * A tablet entry is purged when
     * <ul>
     * <li>it has no {@code app-type} property, or</li>
     * <li>no window list of any display setup references it (unreachable).</li>
     * </ul>
     * A tablet whose type is not registered in this start stays: a plugin may be missing only today, and the
     * user's tabs with their configuration must be back with it.
     *
     * <p>
     * Window-list entries without a matching global entry are purged as well (the removal API is
     * idempotent and cleans the global list, every window list and all {@code tab.<id>.*} keys).
     * Finally, secondary windows left without any tablet — including ones just emptied by the
     * tablet purge — are removed too; they would otherwise restore as empty extra windows forever.
     *
     * @param layoutStore The layout store holding the persisted configuration
     * @since 0.1.0
     */
    static void purgeOrphanedTablets(LayoutStore layoutStore)
    {
        try {
            String[] displaySetupIDs = layoutStore.getDisplaySetupIDs();

            // Collect every tablet ID referenced by any window list of any display setup
            Set<String> referenced = new HashSet<>();
            for (String displayId : displaySetupIDs)
                for (String windowId : layoutStore.getWindowIDs(displayId))
                    for (String tabletId : layoutStore.getTabletIDs(displayId, windowId))
                        referenced.add(LayoutStore.normalized(tabletId));

            Set<String> global = new HashSet<>();
            for (String tabletId : layoutStore.getTabletIDs())
                global.add(LayoutStore.normalized(tabletId));

            for (String tabletId : global) {
                String type = layoutStore.properties().ofTablet(tabletId).getString("app-type",
                        null);
                String reason = null;
                if (type == null || type.trim().isEmpty())
                    reason = "no app-type";
                else if (displaySetupIDs.length > 0 && !referenced.contains(tabletId))
                    reason = "not referenced by any window";
                if (reason != null) {
                    log.log(Level.INFO, "Config GC: purging orphaned tablet " + tabletId + " (" + reason + ")");
                    layoutStore.removeTabletID(tabletId);
                }
            }

            // Reverse orphans: window-list entries without a global entry
            for (String tabletId : referenced)
                if (!global.contains(tabletId)) {
                    log.log(Level.INFO,
                            "Config GC: purging window-list entry " + tabletId + " (no global tablet entry)");
                    layoutStore.removeTabletID(tabletId);
                }

            // Duplicate listings inside one window list: the restore would build one tab per
            // occurrence, all sharing the same persisted state. Rewrite the list without them.
            for (String displayId : displaySetupIDs)
                for (String windowId : layoutStore.getWindowIDs(displayId)) {
                    String[] listed = layoutStore.getTabletIDs(displayId, windowId);
                    LinkedHashSet<String> unique = new LinkedHashSet<>();
                    for (String tabletId : listed)
                        unique.add(LayoutStore.normalized(tabletId));
                    if (unique.size() != listed.length) {
                        log.log(Level.INFO, "Config GC: " + (listed.length - unique.size())
                                + " duplicate tablet entries in " + displayId + "/" + windowId);
                        layoutStore.setTabletIDsForWindow(
                                displayId, windowId, unique.toArray(new String[0]));
                    }
                }

            // Secondary windows left without any tablet (possibly emptied by the purges
            // above) restore as empty extra windows — drop them including their geometry block
            for (String displayId : displaySetupIDs)
                for (String windowId : layoutStore.getWindowIDs(displayId))
                    if (!"win1".equalsIgnoreCase(windowId)
                            && layoutStore.getTabletIDs(displayId, windowId).length == 0) {
                        log.log(Level.INFO,
                                "Config GC: purging empty window " + windowId + " in display setup " + displayId);
                        layoutStore.removeWindowID(displayId, windowId);
                    }

        } catch (Exception e) {
            log.log(Level.WARNING, "Config GC failed — continuing with unpurged configuration", e);
        }
    }


    /* Whether the factory knows the type of a persisted tablet in this start. */
    private static boolean hasRegisteredType(
            LayoutStore layoutStore, TabletFactory factory, String tabletId)
    {
        String type = layoutStore.properties().ofTablet(tabletId).getString("app-type", null);
        return type != null && !type.isBlank() && factory.isRegistered(type.trim());
    }


    /**
     * The tablets a window of another display setup lists, but no window of {@code displayId} — opened while
     * that setup was current. A tablet no window lists at all is no part of it (see the purge).
     *
     * @param layoutStore The layout store holding the persisted configuration
     * @param displayId   The display setup under restore
     * @return the tablet IDs, in the order of the setups and windows listing them
     */
    private static Set<String> listedByOtherSetupsOnly(LayoutStore layoutStore, String displayId)
    {
        Set<String> here = new HashSet<>();
        Set<String> elsewhere = new LinkedHashSet<>();
        for (String setupId : layoutStore.getDisplaySetupIDs())
            for (String windowId : layoutStore.getWindowIDs(setupId))
                for (String tabletId : layoutStore.getTabletIDs(setupId, windowId))
                    (setupId.trim().equalsIgnoreCase(displayId) ? here : elsewhere)
                            .add(LayoutStore.normalized(tabletId));
        elsewhere.removeAll(here);
        return elsewhere;
    }


    /**
     * Opens a secondary window (not win1) at its persisted placement.
     *
     * @param primaryTabPane The primary TabPane, whose group the window joins
     * @param windowId       The ID of the window to create
     * @param displayId      The display ID
     * @return The created TabletPane or null if creation failed
     */
    private static TabletPane openSecondaryWindow(
            TabletPane primaryTabPane,
            String windowId,
            String displayId)
    {
        try {
            TabletPane secondaryTabPane = primaryTabPane.newSecondaryPane(windowId);
            SecondaryWindowOpener.open(secondaryTabPane, primaryTabPane.getScene(),
                    (stage) -> secondaryTabPane.placement().restore(stage, displayId));
            return secondaryTabPane;

        } catch (Exception e) {
            log.log(Level.ERROR, "Error creating secondary window " + windowId, e);
            return null;
        }
    }


    /**
     * Restores one tablet into its window at {@code index} — the persisted position, as the
     * tablets of a window are restored in their persisted order.
     *
     * @param tabPane         The TabPane to restore the tablet to
     * @param displayId       The display ID
     * @param windowId        The window ID
     * @param factory         The tablet factory
     * @param layoutStore     The layout store
     * @param alreadyRestored Tablet IDs with a tab already — open before this restore run or restored in it
     * @param openBefore      Tablet IDs open before the run whose first listing has not come yet — each
     *                            counts once as in place, the first time it is listed for the window it is open in
     * @param tabletId        The tablet to restore
     * @param index           The tab index the tablet belongs at
     * @return whether the tablet is in place in this window — a tab added, or its tab open there before
     *         the run on the first listing; a further listing of it is no tab, so false
     */
    private static boolean restoreTablet(
            TabletPane tabPane,
            String displayId,
            String windowId,
            TabletFactory factory,
            LayoutStore layoutStore,
            Set<String> alreadyRestored,
            Set<String> openBefore,
            String tabletId,
            int index)
    {
        try {
            // A tablet with a tab already — listed twice, or open before the run — gets no second one:
            // the two would share every persisted property and differ only by accident
            String key = LayoutStore.normalized(tabletId);
            if (!alreadyRestored.add(key)) {

                // Open in this window before the run, first listing: in place, so the tabs behind it keep their index
                if (tabPane.getTabs().stream().anyMatch((tab) -> tabPane.tabletOf(tab) instanceof Tablet live
                        && live.getId() != null && live.getId().trim().equalsIgnoreCase(key))
                        && openBefore.remove(key))
                    return true;
                log.log(Level.WARNING, "Tablet " + tabletId + " is listed twice or open in another window under "
                        + displayId + " — keeping one tab");
                return false;
            }

            // Get tablet type from configuration
            String stored = layoutStore.properties().ofTablet(tabletId).getString("app-type", null);
            if (stored == null || stored.isBlank()) {
                log.log(Level.WARNING, "No app-type found for tablet " + tabletId + ", skipping");
                return false;
            }
            String type = stored.trim();

            if (!hasRegisteredType(layoutStore, factory, tabletId)) {
                log.log(Level.WARNING, "Tablet " + tabletId + " is not restored, its type " + type
                        + " is not registered — its configuration stays");
                return false;
            }

            // Create tablet instance
            if (!(factory.createTablet(type) instanceof AbstractTablet tablet)) {
                log.log(Level.WARNING, "No tablet instance the tab bar can host for type " + type + ", skipping");
                return false;
            }

            // Without a title persisted, the type; an empty one is the tablet's own choice
            String title = layoutStore.properties().ofTablet(tabletId).getString("title", type);

            // Create tab
            Tab tab = new Tab(title);
            tab.setGraphic(factory.createIcon(type));
            tab.setUserData(tablet);

            /*
             * The step is timed with the CSS pass of its new content: the next pulse would run it for
             * every tab, the hidden ones too, without naming the tab it is spent on.
             */
            long started = System.nanoTime();

            // Initialize tablet
            tablet.init(
                    tabPane,
                    tab,
                    layoutStore,
                    type,
                    tabletId,
                    windowId,
                    displayId);

            // At its persisted position — a tab the user opened meanwhile stays behind the restored ones
            tabPane.getTabs().add(Math.min(index, tabPane.getTabs().size()), tab);
            if (tab.getContent() != null)
                tab.getContent().applyCss();
            tabPane.environment().observe(
                    (observer) -> observer.restoreStep(type + " " + tabletId + " restore step", started));

            // The restored layout is otherwise invisible in the log — with it, a tab the
            // user did not expect can be traced to its configuration entry
            log.log(Level.DEBUG, "Restored tablet " + tabletId + " of type " + type + " as '" + title + "' in "
                    + displayId + "/" + windowId);
            return true;

        } catch (Exception | LinkageError e) {
            log.log(Level.ERROR, "Error restoring tablet " + tabletId, e);
            return false;
        }
    }
}
