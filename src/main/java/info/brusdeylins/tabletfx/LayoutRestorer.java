/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.invoke.MethodHandles;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Executor;
import javafx.scene.control.Tab;
import javafx.stage.WindowEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Manager for restoring TabletPane windows and applications from saved configuration when the
 * application starts up.
 *
 * @author Matthias Brusdeylins
 */
final class LayoutRestorer
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    private LayoutRestorer()
    {
    }


    /**
     * Restore all windows and applications from the saved configuration for the current display
     * setup — staggered, one window or application per FX pulse (see {@link RestoreRun}).
     *
     * @param primaryTabPane The primary TabletPane (win1)
     * @param appFactory     The application factory for creating app instances
     * @return the running restore, or {@code null} when nothing can be restored
     */
    static RestoreRun restoreWindowsAndApplications(
            TabletPane primaryTabPane,
            TabletFactory appFactory)
    {
        return restoreWindowsAndApplications(primaryTabPane, appFactory, javafx.application.Platform::runLater);
    }


    /**
     * {@link #restoreWindowsAndApplications(TabletPane, TabletFactory)} with the
     * scheduler of the next step given — the FX pulse in the application, a hand-driven queue in a test.
     */
    static RestoreRun restoreWindowsAndApplications(
            TabletPane primaryTabPane,
            TabletFactory appFactory,
            Executor pulse)
    {
        StartupObserver observer = primaryTabPane != null
                ? primaryTabPane.environment().startupObserver()
                : StartupObserver.NONE;
        observer.restoreStarted();

        if (primaryTabPane == null || appFactory == null) {
            log.error("Primary TabPane or AppFactory is null, cannot restore windows");
            // No run will finish, so the restore is over here — the startup observer must not wait for it
            observer.restoreFinished();
            return null;
        }

        LayoutStore appPropertyManager = primaryTabPane.getAppPropertyManager();
        RestoreRun run = new RestoreRun(appPropertyManager.getPropertyManager(), pulse, observer);

        /*
         * One application id = one live tab. Shared across the whole restore so an id listed in two
         * window lists cannot come up twice — the user would see two tabs of the same application
         * (same persisted state, same instance properties) with no way to tell them apart.
         */
        java.util.Set<String> alreadyRestored = new java.util.HashSet<>();

        // The applications with a tab open before the run, each counted once as in place (see restoreApplication)
        java.util.Set<String> openBefore = new java.util.HashSet<>();

        try {
            // A tab opened before the restore runs is in place already: it is listed, but not built twice
            for (TabletPane window : primaryTabPane.windows())
                for (Tab tab : window.getTabs())
                    if (window.applicationOf(tab) instanceof Tablet live && live.getApplicationId() != null)
                        openBefore.add(live.getApplicationId().trim().toLowerCase());
            alreadyRestored.addAll(openBefore);

            DisplaySupport support = primaryTabPane.getSupport();

            // Purge configuration corpses BEFORE restoring: dev kills skip the tab-close
            // cleanup path, so orphaned app entries otherwise accumulate forever
            purgeOrphanedApplications(appPropertyManager, appFactory);

            // Get current display hash and corresponding display ID
            String currentDisplayHash = support.getLastDisplaySetupHash();
            String displayId = "set" + appPropertyManager.getDisplayIdForHash(currentDisplayHash);

            // An application opened under another display setup is listed there only: it joins win1, as a
            // display change places it
            for (String applicationId : listedByOtherSetupsOnly(appPropertyManager, displayId))
                appPropertyManager.addApplicationID(displayId, "win1", applicationId);

            // Get all window IDs for this display setup
            String[] windowIDs = appPropertyManager.getWindowIDs(displayId);

            for (String windowId : windowIDs) {
                // A secondary window is created in its own step, right before its applications
                WindowRestore window = new WindowRestore();
                if ("win1".equals(windowId))
                    window.tabPane = primaryTabPane;
                else
                    run.add(() -> {
                        window.tabPane = openSecondaryWindow(primaryTabPane, windowId, displayId);
                        // Closed by the user mid-restore: the window takes no further applications
                        if (window.tabPane != null)
                            window.tabPane.getScene().getWindow().addEventHandler(
                                    WindowEvent.WINDOW_HIDDEN, (e) -> {
                                        window.tabPane = null;

                                        /*
                                         * Its pending applications go with it, as its restored ones do; an exit
                                         * cancels the run first and keeps them for the next start.
                                         */
                                        if (!run.isFinished())
                                            for (String pendingId : window.pending)
                                                if (!alreadyRestored.contains(pendingId.trim().toLowerCase()))
                                                    appPropertyManager.removeApplicationID(pendingId);
                                        window.pending.clear();
                                    });
                    });

                // Get all application IDs for this window in the correct order
                for (String applicationId : appPropertyManager.getApplicationIDs(displayId, windowId)) {
                    window.pending.add(applicationId);
                    run.add(() -> {
                        window.pending.remove(applicationId);
                        if (window.tabPane != null
                                && restoreApplication(window.tabPane, displayId, windowId, appFactory,
                                        appPropertyManager, alreadyRestored, openBefore, applicationId,
                                        window.restored))
                            window.restored++;
                    });
                }

                // Select the first tab once the window is complete — earlier, the focus would jump
                run.add(() -> {
                    if (window.tabPane != null && window.restored > 0)
                        window.tabPane.getSelectionModel().selectFirst();
                });
            }

        } catch (Exception e) {
            log.error("Error during window restoration", e);
        }

        run.schedule();
        return run;
    }


    /**
     * The tab pane of one window under restore, how many of its applications are in place and which
     * ones have not had their step yet.
     */
    private static final class WindowRestore
    {
        private TabletPane tabPane;
        private int restored;
        private final Deque<String> pending = new ArrayDeque<>();
    }


    /**
     * A staggered restore: ONE step — a secondary window or an application — per FX pulse, so the
     * window takes input and repaints between two applications instead of freezing for the whole
     * restore. Every application still restores in full, data paths included; only the timing
     * changes. The property saves of the restore are batched into one write when the run ends.
     *
     * <p>
     * Confined to the FX thread: it is started, stepped and cancelled there, and the save batch it
     * holds belongs to that thread.
     *
     * @since 0.5.5
     */
    static final class RestoreRun
    {
        private final Deque<Runnable> steps = new ArrayDeque<>();
        private final ConfigStore properties;
        private final Executor pulse;
        private final StartupObserver observer;
        private boolean finished;


        /* Opens the save batch of the whole restore — finish() closes it. */
        private RestoreRun(ConfigStore properties, Executor pulse, StartupObserver observer)
        {
            this.properties = properties;
            this.pulse = pulse;
            this.observer = observer;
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
                log.error("Window restoration could not schedule its next step — ending it", e);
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
            } catch (Exception e) {
                log.error("Error during window restoration", e);
            } catch (Error e) {
                // The chain of steps ends here: the batch must not stay open for the whole session
                finish();
                throw e;
            }
            this.schedule();
        }


        /**
         * Ends the run early — its window closes. The owed property write lands now, ahead of the
         * closing one; the applications not restored yet stay persisted for the next start.
         */
        void cancel()
        {
            finish();
        }


        /** Whether every step ran (or the run was cancelled). */
        boolean isFinished()
        {
            return finished;
        }


        private void finish()
        {
            if (finished)
                return;
            finished = true;
            steps.clear();
            properties.endBatch();
            observer.restoreFinished();
        }
    }


    /**
     * Startup configuration GC: removes persisted applications that can never be restored, so
     * corpses from dev kills or removed app types do not accumulate (and re-log errors) forever.
     * An application entry is purged when
     * <ul>
     * <li>it has no {@code app-type} property,</li>
     * <li>its {@code app-type} is not registered with the factory any more, or</li>
     * <li>no window list of any display setup references it (unreachable).</li>
     * </ul>
     * Window-list entries without a matching global entry are purged as well (the removal API is
     * idempotent and cleans the global list, every window list and all {@code tab.<id>.*} keys).
     * Finally, secondary windows left without any application — including ones just emptied by the
     * app purge — are removed too; they would otherwise restore as empty extra windows forever.
     *
     * @param appPropertyManager The property manager holding the persisted configuration
     * @param appFactory         The application factory (type registry)
     * @since 0.5.5
     */
    static void purgeOrphanedApplications(
            LayoutStore appPropertyManager,
            TabletFactory appFactory)
    {
        try {
            String[] displaySetupIDs = appPropertyManager.getDisplaySetupIDs();

            // Collect every app ID referenced by any window list of any display setup
            java.util.Set<String> referenced = new java.util.HashSet<>();
            for (String displayId : displaySetupIDs)
                for (String windowId : appPropertyManager.getWindowIDs(displayId))
                    for (String appId : appPropertyManager.getApplicationIDs(displayId, windowId))
                        referenced.add(appId.trim().toLowerCase());

            java.util.Set<String> global = new java.util.HashSet<>();
            for (String appId : appPropertyManager.getApplicationIDs())
                global.add(appId.trim().toLowerCase());

            for (String applicationId : global) {
                String appType = appPropertyManager.properties().getAppStringProperty(applicationId, "app-type", null);
                String reason = null;
                if (appType == null || appType.trim().isEmpty())
                    reason = "no app-type";
                else if (!appFactory.isRegistered(appType.trim()))
                    reason = "unknown application type: " + appType;
                else if (displaySetupIDs.length > 0 && !referenced.contains(applicationId))
                    reason = "not referenced by any window";
                if (reason != null) {
                    log.info("Config GC: purging orphaned application {} ({})", applicationId, reason);
                    appPropertyManager.removeApplicationID(applicationId);
                }
            }

            // Reverse orphans: window-list entries without a global entry
            for (String applicationId : referenced)
                if (!global.contains(applicationId)) {
                    log.info(
                            "Config GC: purging window-list entry {} (no global app entry)",
                            applicationId);
                    appPropertyManager.removeApplicationID(applicationId);
                }

            // Duplicate listings inside one window list: the restore would build one tab per
            // occurrence, all sharing the same persisted state. Rewrite the list without them.
            for (String displayId : displaySetupIDs)
                for (String windowId : appPropertyManager.getWindowIDs(displayId)) {
                    String[] listed = appPropertyManager.getApplicationIDs(displayId, windowId);
                    java.util.LinkedHashSet<String> unique = new java.util.LinkedHashSet<>();
                    for (String appId : listed)
                        unique.add(appId.trim().toLowerCase());
                    if (unique.size() != listed.length) {
                        log.info(
                                "Config GC: {} duplicate application entries in {}/{}",
                                listed.length - unique.size(), displayId, windowId);
                        appPropertyManager.setApplicationIDsForWindow(
                                displayId, windowId, unique.toArray(new String[0]));
                    }
                }

            // Secondary windows left without any application (possibly emptied by the purges
            // above) restore as empty extra windows — drop them including their geometry block
            for (String displayId : displaySetupIDs)
                for (String windowId : appPropertyManager.getWindowIDs(displayId))
                    if (!"win1".equalsIgnoreCase(windowId)
                            && appPropertyManager.getApplicationIDs(displayId, windowId).length == 0) {
                        log.info(
                                "Config GC: purging empty window {} in display setup {}",
                                windowId, displayId);
                        appPropertyManager.removeWindowID(displayId, windowId);
                    }

        } catch (Exception e) {
            log.warn("Config GC failed — continuing with unpurged configuration", e);
        }
    }


    /**
     * The applications a window of another display setup lists, but no window of {@code displayId} — opened while
     * that setup was current. An application no window lists at all is no part of it (see the purge).
     *
     * @param appPropertyManager The property manager holding the persisted configuration
     * @param displayId          The display setup under restore
     * @return the application IDs, in the order of the setups and windows listing them
     */
    private static java.util.Set<String> listedByOtherSetupsOnly(LayoutStore appPropertyManager, String displayId)
    {
        java.util.Set<String> here = new java.util.HashSet<>();
        java.util.Set<String> elsewhere = new java.util.LinkedHashSet<>();
        for (String setupId : appPropertyManager.getDisplaySetupIDs())
            for (String windowId : appPropertyManager.getWindowIDs(setupId))
                for (String appId : appPropertyManager.getApplicationIDs(setupId, windowId))
                    (setupId.trim().equalsIgnoreCase(displayId) ? here : elsewhere).add(appId.trim().toLowerCase());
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
            log.error("Error creating secondary window {}: {}", windowId, e.getMessage());
            return null;
        }
    }


    /**
     * Restores one application into its window at {@code index} — the persisted position, as the
     * applications of a window are restored in their persisted order.
     *
     * @param tabPane            The TabPane to restore the application to
     * @param displayId          The display ID
     * @param windowId           The window ID
     * @param appFactory         The application factory
     * @param appPropertyManager The property manager
     * @param alreadyRestored    Application IDs with a tab already — open before this restore run or restored in it
     * @param openBefore         Application IDs open before the run whose first listing has not come yet — each
     *                               counts once as in place, the first time it is listed for the window it is open in
     * @param applicationId      The application to restore
     * @param index              The tab index the application belongs at
     * @return whether the application is in place in this window — a tab added, or its tab open there before
     *         the run on the first listing; a further listing of it is no tab, so false
     */
    private static boolean restoreApplication(
            TabletPane tabPane,
            String displayId,
            String windowId,
            TabletFactory appFactory,
            LayoutStore appPropertyManager,
            java.util.Set<String> alreadyRestored,
            java.util.Set<String> openBefore,
            String applicationId,
            int index)
    {
        try {
            // An application with a tab already — listed twice, or open before the run — gets no second one:
            // the two would share every persisted property and differ only by accident
            String key = applicationId.trim().toLowerCase();
            if (!alreadyRestored.add(key)) {

                // Open in this window before the run, first listing: in place, so the tabs behind it keep their index
                if (tabPane.getTabs().stream().anyMatch((tab) -> tabPane.applicationOf(tab) instanceof Tablet live
                        && live.getApplicationId() != null && live.getApplicationId().trim().equalsIgnoreCase(key))
                        && openBefore.remove(key))
                    return true;
                log.warn(
                        "Application {} is listed twice or open in another window under {} — keeping one tab",
                        applicationId, displayId);
                return false;
            }

            // Get application type from configuration
            String appType = appPropertyManager.properties().getAppStringProperty(applicationId, "app-type");
            if (appType == null || appType.trim().isEmpty()) {
                log.warn("No app-type found for application {}, skipping", applicationId);
                return false;
            }

            // Create application instance
            if (!(appFactory.createApplicationInstance(appType) instanceof AbstractTablet app)) {
                log.warn(
                        "No application instance the tab bar can host for type {}, skipping",
                        appType);
                return false;
            }

            // Get application title (use app-type as fallback)
            String appTitle = appPropertyManager.properties().getAppStringProperty(applicationId, "title");
            if (appTitle == null || appTitle.trim().isEmpty()) {
                appTitle = appType;
            }

            // Create tab
            Tab tab = new Tab(appTitle);
            tab.setGraphic(appFactory.createApplicationIcon(appType));
            tab.setUserData(app);

            /*
             * The step is timed with the CSS pass of its new content: the next pulse would run it for
             * every tab, the hidden ones too, without naming the tab it is spent on.
             */
            long started = System.nanoTime();

            // Initialize application
            app.init(
                    tabPane,
                    tab,
                    appPropertyManager,
                    appType,
                    applicationId,
                    windowId,
                    displayId);

            // At its persisted position — a tab the user opened meanwhile stays behind the restored ones
            tabPane.getTabs().add(Math.min(index, tabPane.getTabs().size()), tab);
            if (tab.getContent() != null)
                tab.getContent().applyCss();
            tabPane.environment().startupObserver().restoreStep(appType + " " + applicationId + " restore step",
                    started);

            // The restored layout is otherwise invisible in the log — with it, a tab the
            // user did not expect can be traced to its configuration entry
            log.info("Restored application {} of type {} as '{}' in {}/{}",
                    applicationId, appType, appTitle, displayId, windowId);
            return true;

        } catch (Exception e) {
            log.error("Error restoring application {}: {}", applicationId, e.getMessage());
            return false;
        }
    }
}
