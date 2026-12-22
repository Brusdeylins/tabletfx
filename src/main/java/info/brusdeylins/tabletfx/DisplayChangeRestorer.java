/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.application.Platform;
import javafx.scene.control.Tab;
import javafx.stage.Stage;

/**
 * Restores the window structure of a group after a display configuration change: tablets that already have a
 * configuration for the new display setup keep their window, the others move to win1; then the windows of
 * the new setup are opened, filled, placed and the empty ones closed. Owned by the primary window, the only
 * listener of its group — the support delivers the change on the FX thread.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class DisplayChangeRestorer implements DisplaySupport.DisplayChangeListener
{

    // Logger
    private static final Logger log = System.getLogger(DisplayChangeRestorer.class.getName());

    // The primary window of the group
    private final TabletPane primary;

    // The configuration of the group
    private final LayoutStore layoutStore;

    // The support of the group
    private final DisplaySupport support;

    // Counts the restorations: a deferred step of an earlier one stops once the next change took over
    private int restoration;

    // From the notice of a change to the end of its restoration
    private boolean switching;


    /**
     * Constructs the restorer of the primary window's group.
     *
     * @param primary the primary window
     */
    DisplayChangeRestorer(TabletPane primary)
    {
        this.primary = primary;
        this.layoutStore = primary.getLayoutStore();
        this.support = primary.getSupport();
    }


    /**
     * Called on the FX thread when the display configuration has changed.
     *
     * @param oldDisplayHash The previous display setup hash.
     * @param newDisplayHash The new display setup hash.
     */
    @Override
    public void onDisplayConfigurationChanged(String oldDisplayHash, String newDisplayHash)
    {
        if (newDisplayHash == null || newDisplayHash.trim().isEmpty()) {
            log.log(Level.ERROR, "New display hash is null or empty, cannot handle display configuration change");
            return;
        }

        // The windows are closing or closed: nothing is left to rearrange
        if (support.isExiting())
            return;

        // Asked before the restore goes on: opening a window lists it under the new setup already
        boolean known = layoutStore.knowsDisplaySetup(newDisplayHash);

        // A startup restore still running places its tablets under the old setup: the change follows it
        switching = true;
        primary.whenRestored(() -> switchTo(newDisplayHash, known));
    }


    /**
     * The displays are back in the setup in use: every window returns to its place, as the system may have moved it
     * meanwhile and does not always move it back.
     */
    void returnWindows()
    {
        primary.whenRestored(() -> {
            if (switching || support.isExiting())
                return;
            int current = ++restoration;
            placeAll(current, support.windows(), (window, stage, done) -> window.placement().returnToSettled(done),
                    () -> runLater(current, this::release));
        });
    }


    /*
     * Takes every window and tablet of the group over to the display setup of {@code newDisplayHash},
     * {@code known} when it was in use before.
     */
    private void switchTo(String newDisplayHash, boolean known)
    {
        int current = ++restoration;
        try {
            // One write of the properties file on the FX thread instead of several per moved tablet
            layoutStore.inSaveBatch(() -> {
                // Get display ID for the new hash (creates it if it doesn't exist)
                String newDisplayId = "set" + layoutStore.getDisplayIdForHash(newDisplayHash);

                // A new setup starts in the main window, with the tabs in the order the user has them in now
                String[] openTablets = tabletIds(support.windows());
                if (!known && openTablets.length > 0)
                    layoutStore.setTabletIDsForWindow(newDisplayId, "win1", openTablets);

                // Update display ID for all tablets in all windows
                for (TabletPane window : support.windows())
                    updateTabletsInWindow(current, window, newDisplayId);

                // Restore complete window structure from saved configuration
                if (isCurrent(current))
                    restoreCompleteWindowStructureAfterDisplayChange(current, newDisplayHash);

                // Save configuration changes
                layoutStore.getConfigStore().save();
            });

        } catch (Exception e) {
            log.log(Level.ERROR, "Error handling display configuration change", e);

            // The unfreeze lives inside the (here un-reached) restoration below, so a failure in the
            // synchronous pre-restore work would otherwise leave the configuration frozen forever.
            releaseIfCurrent(current);
        }
    }


    /**
     * Update display ID for all tablets in a specific window.
     *
     * @param current      the number of this restoration
     * @param window       the window to update
     * @param newDisplayId the new display ID
     */
    private void updateTabletsInWindow(int current, TabletPane window, String newDisplayId)
    {
        // A copy: the tablet hears the change here and may open or close tabs
        for (Tab tab : new ArrayList<>(window.getTabs())) {
            if (!isCurrent(current))
                return;

            // One that heard the change before may have closed this one
            AbstractTablet tablet = window.getTabletFromTab(tab);
            if (tablet != null && !tablet.isEnded()) {
                String configuredWindowId = layoutStore.windowOfTablet(
                        tablet.getId(), newDisplayId);

                if (configuredWindowId != null) {
                    // The window it has there, not the one it still sits in: the tablet applies the DISPLAY
                    // values of the new setup now, its tab follows with the windows
                    tablet.setDisplayAndWindowId(newDisplayId, configuredWindowId);
                } else {
                    // Move to win1 as it has no configuration for the new display
                    layoutStore.moveTabletID(
                            newDisplayId, window.getWindowId(), "win1", tablet.getId());
                    tablet.setDisplayAndWindowId(newDisplayId, "win1");
                }
            }
        }
    }


    /**
     * Restore complete window structure after display configuration change. This method creates missing
     * windows, moves tabs to correct windows, removes empty windows, and restores window positions from saved
     * configuration.
     *
     * @param current        the number of this restoration
     * @param newDisplayHash the new display configuration hash
     */
    private void restoreCompleteWindowStructureAfterDisplayChange(int current, String newDisplayHash)
    {
        try {
            // Set protection timestamp
            support.markDisplayChange();

            // Temporarily disable position saving and auto-close during restoration
            setRestorationFlagsForAllWindows(true);

            // Delay restoration to let OS finish repositioning
            runLater(current, () -> restoreWindowStructure(current, newDisplayHash));

        } catch (Exception e) {
            log.log(Level.ERROR, "Error initiating window structure restoration", e);
            releaseIfCurrent(current);
        }
    }


    /*
     * Whether the restoration {@code current} still goes on: no other display change took over, and the group does not
     * exit. Every step passes its number on, as a change can arrive amid a step: a window leaving fullscreen and a
     * tablet asking its user run a nested event loop.
     */
    private boolean isCurrent(int current)
    {
        return current == restoration && !support.isExiting();
    }


    /* Runs a step of the restoration {@code current} in a later pulse, if it still goes on by then. */
    private void runLater(int current, Runnable step)
    {
        Platform.runLater(() -> {
            if (isCurrent(current))
                step.run();
        });
    }


    /* The end of a failed restoration; one overtaken leaves it to the next. */
    private void releaseIfCurrent(int current)
    {
        if (isCurrent(current))
            release();
    }


    /**
     * The delayed part of {@link #restoreCompleteWindowStructureAfterDisplayChange}: opens, fills and closes
     * the windows of the new display setup, then places them.
     *
     * @param current        the number of this restoration
     * @param newDisplayHash the new display configuration hash
     */
    private void restoreWindowStructure(int current, String newDisplayHash)
    {
        try {
            String newDisplayId = "set" + layoutStore.getDisplayIdForHash(newDisplayHash);

            // Step 1: Get expected window structure from configuration
            String[] expectedWindowIds = layoutStore.getWindowIDs(newDisplayId);

            if (expectedWindowIds.length == 0) {
                // Nothing saved for this display: still release the restoration flags and the
                // configuration freeze — otherwise every later save stays silently frozen forever.
                release();
                return;
            }

            // Step 2: Collect current windows and create the missing ones
            Map<String, TabletPane> currentWindows = new HashMap<>();
            for (TabletPane window : support.windows())
                currentWindows.put(window.getWindowId(), window);

            // Create every missing window an open tablet belongs to — one of a type not registered in this
            // start has no tab to move
            Set<String> neededWindowIds = windowIdsOfOpenTablets();
            for (String expectedWindowId : expectedWindowIds) {
                if (!currentWindows.containsKey(expectedWindowId) && !expectedWindowId.equals("win1")
                        && neededWindowIds.contains(expectedWindowId.trim())) {
                    TabletPane newWindow = openWindow(expectedWindowId, newDisplayId);
                    if (newWindow != null) {
                        currentWindows.put(expectedWindowId, newWindow);
                    } else {
                        log.log(Level.ERROR, "Failed to create window: " + expectedWindowId);
                    }
                    if (!isCurrent(current))
                        return;
                }
            }

            // Step 3: Move tabs to correct windows based on configuration
            for (String windowId : expectedWindowIds) {
                String[] expectedTabletIds = layoutStore.getTabletIDs(newDisplayId, windowId);
                TabletPane targetWindow = currentWindows.get(windowId);

                if (targetWindow != null && expectedTabletIds.length > 0) {
                    moveTabletsToWindow(targetWindow, expectedTabletIds, currentWindows);
                    orderTabs(targetWindow, expectedTabletIds);
                    layoutStore.setTabletIDsForWindow(newDisplayId, windowId, expectedTabletIds);
                } else if (targetWindow == null) {
                    keepInCurrentWindow(windowId, newDisplayId);
                }
            }

            // Step 4: Restore window positions with NEW display ID — give the OS time to finish its
            // repositioning before we restore
            Set<String> expectedWindowSet = new HashSet<>(Arrays.asList(expectedWindowIds));
            runLater(current, () -> placeWindows(current, currentWindows, expectedWindowSet, newDisplayId));

        } catch (Exception e) {
            log.log(Level.ERROR, "Error during complete window structure restoration", e);
            // Ensure cleanup happens even if setup fails
            releaseIfCurrent(current);
        }
    }


    /**
     * Step 4 to 6 of the restoration: places the windows under the new display ID, closes the ones left empty
     * and releases the restoration once every position change settled.
     *
     * @param current           the number of this restoration
     * @param currentWindows    all current windows
     * @param expectedWindowSet windows that should exist according to configuration
     * @param newDisplayId      the new display ID
     */
    private void placeWindows(
            int current, Map<String, TabletPane> currentWindows, Set<String> expectedWindowSet, String newDisplayId)
    {
        try {
            placeAll(current, currentWindows.values(),
                    (window, stage, done) -> window.placement().reapply(stage, newDisplayId, done),
                    () -> finishRestoration(current, currentWindows, expectedWindowSet));

        } catch (Exception e) {
            log.log(Level.ERROR, "Error during position restoration sequence", e);
            // Ensure cleanup happens even if restoration fails
            releaseIfCurrent(current);
        }
    }

    /** Places one window and runs {@code done} once it has its place. */
    private interface Placing
    {
        void place(TabletPane window, Stage stage, Runnable done);
    }


    /*
     * Places every window, then runs {@code placed} once — unless another display change took over or the group exits
     * meanwhile: a window leaving fullscreen or the maximized state takes its time, on macOS in a nested event loop.
     */
    private void placeAll(int current, Collection<TabletPane> windows, Placing placing, Runnable placed)
    {
        AtomicInteger open = new AtomicInteger(1);
        Runnable done = () -> {
            if (open.decrementAndGet() == 0 && isCurrent(current))
                placed.run();
        };
        for (TabletPane window : windows) {
            if (!isCurrent(current))
                return;
            if (window.getScene() != null && window.getScene().getWindow() instanceof Stage stage) {
                open.incrementAndGet();
                placing.place(window, stage, done);
            }
        }
        done.run();
    }


    /**
     * Step 5 and 6 of the restoration, once every window has its place.
     *
     * @param current           the number of this restoration
     * @param currentWindows    all current windows
     * @param expectedWindowSet windows that should exist according to configuration
     */
    private void finishRestoration(
            int current, Map<String, TabletPane> currentWindows, Set<String> expectedWindowSet)
    {
        try {
            // Step 5: Final cleanup - close any windows that became empty after restoration
            performFinalEmptyWindowCleanup(currentWindows, expectedWindowSet);

            // Step 6: Re-enable listeners ONLY after everything is complete — three pulses later, so all
            // position changes have settled. A startup restore begun meanwhile ends first: its windows are
            // still empty, and closing them would delete their tablets
            runLater(current, () -> runLater(current, () -> runLater(current, () -> primary.whenRestored(() -> {
                if (!isCurrent(current))
                    return;

                // Re-enable flags (listeners have built-in protection)
                setRestorationFlagsForAllWindows(false);

                // Immediate cleanup right after flags are reset
                performBackupEmptyWindowCleanup();

                // Unfreeze configuration last. The display hash stays the confirmed one: taking the live hash
                // here would hide a further change from the monitor
                releaseIfCurrent(current);
            }))));

        } catch (Exception e) {
            log.log(Level.ERROR, "Error during the end of the window restoration", e);
            // Ensure cleanup happens even if restoration fails
            releaseIfCurrent(current);
        }
    }


    /* Ends the restoration: saving is possible again, and what the user changed meanwhile is saved now. */
    private void release()
    {
        switching = false;
        setRestorationFlagsForAllWindows(false);
        support.unfreezeConfiguration();
        support.clearDisplayChange();
        for (TabletPane window : support.windows()) {
            window.saveTabOrder();
            window.placement().settle();
        }
    }


    /**
     * Perform final cleanup of empty windows after restoration is complete. This handles windows that became
     * empty after tab movements.
     *
     * @param currentWindows    all current windows
     * @param expectedWindowSet windows that should exist according to configuration
     */
    private void performFinalEmptyWindowCleanup(
            Map<String, TabletPane> currentWindows, Set<String> expectedWindowSet)
    {
        List<TabletPane> emptyWindowsToClose = new ArrayList<>();

        // Find ALL empty windows and decide what to do with them
        for (TabletPane window : currentWindows.values()) {
            if (!window.isPrimaryWindow() && contentTabCount(window) == 0) {

                // Close ANY empty window that is NOT expected in the current configuration
                if (!expectedWindowSet.contains(window.getWindowId())) {
                    emptyWindowsToClose.add(window);
                } else {
                    // Even if expected, check if it should have tablets
                    String currentDisplayId = "set"
                            + layoutStore.getDisplayIdForHash(support.getLastDisplaySetupHash());
                    String[] expectedTabletsInWindow = layoutStore.getTabletIDs(currentDisplayId,
                            window.getWindowId());

                    if (expectedTabletsInWindow.length == 0) {
                        // no expected tablets, close it
                        emptyWindowsToClose.add(window);
                    } else {
                        log.log(Level.WARNING, "Window " + window.getWindowId() + " is expected but empty (should have "
                                + expectedTabletsInWindow.length + " tablets) - keeping for now");
                    }
                }
            }
        }

        // Force close empty windows - disable ALL protection mechanisms
        for (TabletPane window : emptyWindowsToClose) {
            window.suspendAutoClose(false);
            window.placement().suspend(false);

            if (window.getScene() != null && window.getScene().getWindow() instanceof Stage stage)
                stage.close();
        }
    }


    /**
     * Perform backup cleanup of any remaining empty windows after restoration is complete. This is a final
     * safety net to ensure no empty windows are left behind.
     */
    private void performBackupEmptyWindowCleanup()
    {
        for (TabletPane window : secondaryWindows()) {
            try {
                window.checkEmptyAndClose();
            } catch (Exception e) {
                log.log(Level.ERROR, "Error closing empty window " + window.getWindowId(), e);
            }
        }
    }


    /**
     * Set restoration flags for all windows to prevent unwanted side effects during window structure
     * restoration.
     *
     * @param disable true to disable position saving and auto-close, false to re-enable
     */
    private void setRestorationFlagsForAllWindows(boolean disable)
    {
        for (TabletPane window : support.windows()) {
            window.placement().suspend(disable);
            window.suspendAutoClose(disable);
        }
    }


    /**
     * Opens a new secondary window for the given window ID under the given display.
     *
     * @param windowId  the ID of the window to create
     * @param displayId the display ID
     * @return the created TabletPane or null if creation failed
     */
    private TabletPane openWindow(String windowId, String displayId)
    {
        try {
            TabletPane newWindow = primary.newSecondaryPane(windowId);
            SecondaryWindowOpener.open(newWindow, primary.getScene(), (stage) -> {
                // sized before it was shown: a size set now would shrink a window restored in fullscreen
                newWindow.placement().reapply(stage, displayId, () -> {
                });
            });
            return newWindow;

        } catch (Exception e) {
            log.log(Level.ERROR, "Failed to create secondary window " + windowId, e);
            return null;
        }
    }


    /**
     * Move tablets to the specified target window — their configuration changes in one write.
     *
     * @param targetWindow      the window to move tablets to
     * @param expectedTabletIds the tablet IDs that should be in this window
     * @param allWindows        map of all current windows
     */
    private void moveTabletsToWindow(
            TabletPane targetWindow,
            String[] expectedTabletIds,
            Map<String, TabletPane> allWindows)
    {
        // every move of this window: one write of the properties file
        layoutStore.inSaveBatch(() -> {
            for (String tabletId : expectedTabletIds)
                moveTabletToWindow(targetWindow, tabletId, allWindows);
        });
    }


    /* Moves the tab of {@code tabletId} from whichever window holds it into {@code targetWindow}. */
    private void moveTabletToWindow(
            TabletPane targetWindow,
            String tabletId,
            Map<String, TabletPane> allWindows)
    {
        // Find the tab with this tablet ID in any window
        Tab foundTab = null;
        TabletPane sourceWindow = null;

        for (TabletPane window : allWindows.values()) {
            for (Tab tab : window.getTabs()) {
                AbstractTablet tablet = window.getTabletFromTab(tab);
                if (tablet != null && tablet.getId().equals(LayoutStore.normalized(tabletId))) {
                    foundTab = tab;
                    sourceWindow = window;
                    break;
                }
            }
            if (foundTab != null)
                break;
        }

        // Move the tab if found and not already in target window
        if (foundTab != null && sourceWindow != targetWindow) {
            // Temporarily disable auto-close for source window during move
            boolean originalAutoClose = sourceWindow.suspendAutoClose(true);

            try {
                sourceWindow.takeOff(foundTab);
                targetWindow.getTabs().add(foundTab);
                targetWindow.moveTabConfigFromPane(foundTab, sourceWindow);
            } finally {
                // Restore original auto-close setting
                sourceWindow.suspendAutoClose(originalAutoClose);
            }

        } else if (foundTab == null) {
            log.log(Level.WARNING, "Tablet " + tabletId + " not found in any window during restoration");
        }
    }


    /* The tablets of these windows in the order of their tabs. */
    private static String[] tabletIds(List<TabletPane> windows)
    {
        return windows.stream()
                .flatMap((window) -> window.getTabs().stream().map(window::tabletOf))
                .filter(Objects::nonNull).map(Tablet::getId).toArray(String[]::new);
    }


    /* Brings the tabs of a window into the order of {@code tabletIds}; tabs without a tablet follow behind. */
    private static void orderTabs(TabletPane window, String[] tabletIds)
    {
        List<String> order = Arrays.stream(tabletIds).map(LayoutStore::normalized).toList();
        Comparator<Tab> byOrder = Comparator.comparingInt((tab) -> {
            int position = window.tabletOf(tab) instanceof Tablet tablet
                    ? order.indexOf(tablet.getId())
                    : -1;
            return position >= 0
                    ? position
                    : tab.getStyleClass().contains("plus-tab") ? order.size() + 1 : order.size();
        });
        List<Tab> ordered = window.getTabs().stream().sorted(byOrder).toList();
        if (!ordered.equals(window.getTabs()))
            window.getTabs().sort(byOrder);
    }


    /* A window that could not be opened: its tablets stay in the window holding their tab, under its ID. */
    private void keepInCurrentWindow(String missingWindowId, String displayId)
    {
        for (TabletPane window : support.windows())
            for (Tab tab : window.getTabs()) {
                AbstractTablet tablet = window.getTabletFromTab(tab);
                if (tablet != null && missingWindowId.trim().equals(tablet.getWindowId()))
                    tablet.setDisplayAndWindowId(displayId, window.getWindowId());
            }
    }


    /* The windows the open tablets belong to, whichever window holds their tab. */
    private Set<String> windowIdsOfOpenTablets()
    {
        Set<String> windowIds = new HashSet<>();
        for (TabletPane window : support.windows())
            for (Tab tab : window.getTabs())
                if (window.tabletOf(tab) instanceof Tablet tablet)
                    windowIds.add(tablet.getWindowId());
        return windowIds;
    }


    /* The secondary windows of the group. */
    private List<TabletPane> secondaryWindows()
    {
        return support.windows().stream().filter((window) -> !window.isPrimaryWindow()).toList();
    }


    /* The content tabs of a window — the plus tab of the skin does not count. */
    private static long contentTabCount(TabletPane window)
    {
        return window.getTabs().stream().filter((tab) -> !tab.getStyleClass().contains("plus-tab")).count();
    }
}
