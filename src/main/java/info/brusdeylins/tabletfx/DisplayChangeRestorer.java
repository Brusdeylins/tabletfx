/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.application.Platform;
import javafx.scene.control.Tab;
import javafx.stage.Stage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Restores the window structure of a group after a display configuration change: apps that already have a
 * configuration for the new display setup keep their window, the others move to win1; then the windows of
 * the new setup are opened, filled, placed and the empty ones closed. Owned by the primary window, the only
 * listener of its group — the support delivers the change on the FX thread.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
final class DisplayChangeRestorer implements DisplaySupport.DisplayChangeListener
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // The primary window of the group
    private final TabletPane primary;

    // The configuration of the group
    private final LayoutStore appPropertyManager;

    // The support of the group
    private final DisplaySupport support;


    /**
     * Constructs the restorer of the primary window's group.
     *
     * @param primary the primary window
     */
    DisplayChangeRestorer(TabletPane primary)
    {
        this.primary = primary;
        this.appPropertyManager = primary.getAppPropertyManager();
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
            log.error("New display hash is null or empty, cannot handle display configuration change");
            return;
        }

        try {
            // One write of the properties file on the FX thread instead of several per moved app
            appPropertyManager.inSaveBatch(() -> {
                // Get display ID for the new hash (creates it if it doesn't exist)
                String newDisplayId = "set" + appPropertyManager.getDisplayIdForHash(newDisplayHash);

                // Update display ID for all applications in all windows
                for (TabletPane window : support.windows())
                    updateApplicationsInWindow(window, newDisplayId);

                // Restore complete window structure from saved configuration
                restoreCompleteWindowStructureAfterDisplayChange(newDisplayHash);

                // Save configuration changes
                appPropertyManager.getPropertyManager().save();
            });

        } catch (Exception e) {
            log.error("Error handling display configuration change", e);

            // The unfreeze lives inside the (here un-reached) restoration below, so a failure in the
            // synchronous pre-restore work would otherwise leave the configuration frozen forever.
            setRestorationFlagsForAllWindows(false);
            support.unfreezeConfiguration();
        }
    }


    /**
     * Update display ID for all applications in a specific window.
     *
     * @param window       the window to update
     * @param newDisplayId the new display ID
     */
    private void updateApplicationsInWindow(TabletPane window, String newDisplayId)
    {
        for (Tab tab : window.getTabs()) {
            if (tab == null)
                continue;

            Tablet app = window.applicationOf(tab);
            if (app != null) {
                // Check if this app already has a configuration for the new display ID
                boolean hasConfigForNewDisplay = appPropertyManager.hasConfigurationForDisplay(
                        app.getApplicationId(), newDisplayId);

                if (hasConfigForNewDisplay) {
                    // Just update the display ID, keep the window ID
                    app.setDisplayAndWindowId(newDisplayId, app.getWindowId());
                } else {
                    // Move to win1 as it has no configuration for the new display
                    appPropertyManager.moveApplicationID(
                            newDisplayId, window.getWindowId(), "win1", app.getApplicationId());
                    app.setDisplayAndWindowId(newDisplayId, "win1");
                }
            }
        }
    }


    /**
     * Restore complete window structure after display configuration change. This method creates missing
     * windows, moves tabs to correct windows, removes empty windows, and restores window positions from saved
     * configuration.
     *
     * @param newDisplayHash the new display configuration hash
     */
    private void restoreCompleteWindowStructureAfterDisplayChange(String newDisplayHash)
    {
        try {
            // Set protection timestamp
            support.markDisplayChange();

            // Temporarily disable position saving and auto-close during restoration
            setRestorationFlagsForAllWindows(true);

            // Delay restoration to let OS finish repositioning
            Platform.runLater(() -> restoreWindowStructure(newDisplayHash));

        } catch (Exception e) {
            log.error("Error initiating window structure restoration", e);
            setRestorationFlagsForAllWindows(false);
            support.unfreezeConfiguration(); // Unfreeze in case of error
        }
    }


    /**
     * The delayed part of {@link #restoreCompleteWindowStructureAfterDisplayChange}: opens, fills and closes
     * the windows of the new display setup, then places them.
     *
     * @param newDisplayHash the new display configuration hash
     */
    private void restoreWindowStructure(String newDisplayHash)
    {
        try {
            // IMPORTANT: Do NOT update support hash yet! We need to restore positions first, THEN update
            // the hash — otherwise a window save would store wrong positions for the new display

            String newDisplayId = "set" + appPropertyManager.getDisplayIdForHash(newDisplayHash);

            // Step 1: Get expected window structure from configuration
            String[] expectedWindowIds = appPropertyManager.getWindowIDs(newDisplayId);

            if (expectedWindowIds.length == 0) {
                // Nothing saved for this display: still release the restoration flags and the
                // configuration freeze — otherwise every later save stays silently frozen forever.
                setRestorationFlagsForAllWindows(false);
                support.unfreezeConfiguration();
                support.clearDisplayChange();
                return;
            }

            // Step 2: Collect current windows and create ALL missing windows (even empty ones)
            Map<String, TabletPane> currentWindows = new HashMap<>();
            for (TabletPane window : support.windows())
                currentWindows.put(window.getWindowId(), window);

            // Create ALL missing windows (including empty ones) to restore complete layout
            for (String expectedWindowId : expectedWindowIds) {
                if (!currentWindows.containsKey(expectedWindowId) && !expectedWindowId.equals("win1")) {
                    TabletPane newWindow = openWindow(expectedWindowId, newDisplayId);
                    if (newWindow != null) {
                        currentWindows.put(expectedWindowId, newWindow);
                    } else {
                        log.error("Failed to create window: {}", expectedWindowId);
                    }
                }
            }

            // Step 3: Move tabs to correct windows based on configuration
            for (String windowId : expectedWindowIds) {
                String[] expectedAppIds = appPropertyManager.getApplicationIDs(newDisplayId, windowId);
                TabletPane targetWindow = currentWindows.get(windowId);

                if (targetWindow != null && expectedAppIds.length > 0) {
                    moveApplicationsToWindow(targetWindow, expectedAppIds, currentWindows);
                }
            }

            // Step 4: Remove empty windows that are NOT expected in this display configuration
            List<TabletPane> toClose = new ArrayList<>();
            Set<String> expectedWindowSet = new HashSet<>(Arrays.asList(expectedWindowIds));

            for (TabletPane window : currentWindows.values()) {
                // Only close empty windows that are NOT in the expected configuration
                if (!window.isPrimaryWindow()
                        && window.getTabs().size() == 0
                        && !expectedWindowSet.contains(window.getWindowId())) {
                    toClose.add(window);
                }
            }

            // Temporarily allow window closing for cleanup
            for (TabletPane window : toClose) {
                window.suspendAutoClose(false); // Allow closing for this specific cleanup
                window.checkEmptyAndClose();
            }

            // Step 5: Restore window positions with NEW display ID — give the OS time to finish its
            // repositioning before we restore
            Platform.runLater(() -> placeWindows(currentWindows, expectedWindowSet, newDisplayId));

        } catch (Exception e) {
            log.error("Error during complete window structure restoration", e);
            // Ensure cleanup happens even if setup fails
            setRestorationFlagsForAllWindows(false);
            support.unfreezeConfiguration();
        }
    }


    /**
     * Step 5 to 7 of the restoration: places the windows under the new display ID, closes the ones left empty
     * and releases the restoration once every position change settled.
     *
     * @param currentWindows    all current windows
     * @param expectedWindowSet windows that should exist according to configuration
     * @param newDisplayId      the new display ID
     */
    private void placeWindows(
            Map<String, TabletPane> currentWindows, Set<String> expectedWindowSet, String newDisplayId)
    {
        try {
            for (TabletPane window : currentWindows.values()) {
                if (window.getScene() != null && window.getScene().getWindow() instanceof Stage stage) {
                    window.placement().reapply(stage, newDisplayId);
                }
            }

            // Step 6: Final cleanup - close any windows that became empty after restoration
            performFinalEmptyWindowCleanup(currentWindows, expectedWindowSet);

            // Step 7: Re-enable listeners ONLY after everything is complete — three pulses later, so all
            // position changes have settled
            Platform.runLater(() -> Platform.runLater(() -> Platform.runLater(() -> {

                // Re-enable flags (listeners have built-in protection)
                setRestorationFlagsForAllWindows(false);

                // Immediate cleanup right after flags are reset
                performBackupEmptyWindowCleanup();

                // IMPORTANT: Update support hash ONLY at the very end! This prevents contamination of
                // old display set with new values
                support.updateDisplayHash();

                // Unfreeze configuration last
                support.unfreezeConfiguration();

                // Clear protection window - restoration is complete
                support.clearDisplayChange();
            })));

        } catch (Exception e) {
            log.error("Error during position restoration sequence", e);
            // Ensure cleanup happens even if restoration fails
            setRestorationFlagsForAllWindows(false);
            support.unfreezeConfiguration();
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
                    // Even if expected, check if it should have apps
                    String currentDisplayId = "set"
                            + appPropertyManager.getDisplayIdForHash(support.getLastDisplaySetupHash());
                    String[] expectedAppsInWindow = appPropertyManager.getApplicationIDs(currentDisplayId,
                            window.getWindowId());

                    if (expectedAppsInWindow.length == 0) {
                        // no expected apps, close it
                        emptyWindowsToClose.add(window);
                    } else {
                        log.warn(
                                "Window {} is expected but empty (should have {} apps) - keeping for now",
                                window.getWindowId(),
                                expectedAppsInWindow.length);
                    }
                }
            }
        }

        // Force close empty windows - disable ALL protection mechanisms
        for (TabletPane window : emptyWindowsToClose) {
            window.suspendAutoClose(false);
            window.placement().suspend(false);

            if (window.getScene() != null && window.getScene().getWindow() instanceof Stage stage) {
                stage.close();
            } else {
                // Fallback to checkEmptyAndClose
                window.checkEmptyAndClose();
            }
        }
    }


    /**
     * Perform backup cleanup of any remaining empty windows after restoration is complete. This is a final
     * safety net to ensure no empty windows are left behind.
     */
    private void performBackupEmptyWindowCleanup()
    {
        try {
            // Check primary window (should never be empty but check anyway)
            if (primary.getTabs().size() == 0) {
                log.warn("Primary window is empty - this should not happen!");
            }

            // Check all secondary windows
            List<TabletPane> emptyWindows = new ArrayList<>();
            for (TabletPane window : secondaryWindows())
                if (contentTabCount(window) == 0)
                    emptyWindows.add(window);

            // Force close all empty secondary windows - use multiple methods
            for (TabletPane window : emptyWindows) {
                try {
                    // Method 1: Force disable all protection flags
                    window.suspendAutoClose(false);
                    window.placement().suspend(false);

                    // Method 2: Try normal checkEmptyAndClose first
                    window.checkEmptyAndClose();

                    // If window still exists, leave the group and close the stage directly
                    if (window.getScene() != null
                            && window.getScene().getWindow() instanceof Stage stage
                            && stage.isShowing()) {
                        support.removeWindow(window);
                        stage.hide();
                        stage.close();
                    }

                    // Method 3: Clean up from config
                    window.cleanupWindowFromAllDisplayConfigurations();

                } catch (Exception e) {
                    log.error("Error during aggressive cleanup of window " + window.getWindowId(), e);
                }
            }

            if (emptyWindows.size() > 0) {

                // Final verification - check if windows are really gone
                Platform.runLater(
                        () -> {
                            int remainingEmpty = 0;
                            for (TabletPane window : secondaryWindows()) {
                                long contentTabCount = contentTabCount(window);
                                if (contentTabCount == 0) {
                                    remainingEmpty++;
                                    log.warn(
                                            "Window {} is STILL empty after aggressive cleanup! (total tabs: {}, content tabs: {})",
                                            window.getWindowId(),
                                            window.getTabs().size(),
                                            contentTabCount);
                                }
                            }
                            if (remainingEmpty > 0)
                                log.error("FAILED: {} empty windows still remain", remainingEmpty);
                        });
            }

        } catch (Exception e) {
            log.error("Error during backup empty window cleanup", e);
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
                stage.setWidth(800);
                stage.setHeight(600);
                newWindow.placement().reapply(stage, displayId);
            });
            return newWindow;

        } catch (Exception e) {
            log.error("Failed to create secondary window " + windowId, e);
            return null;
        }
    }


    /**
     * Move applications to the specified target window — their configuration changes in one write.
     *
     * @param targetWindow   the window to move applications to
     * @param expectedAppIds the application IDs that should be in this window
     * @param allWindows     map of all current windows
     */
    private void moveApplicationsToWindow(
            TabletPane targetWindow,
            String[] expectedAppIds,
            Map<String, TabletPane> allWindows)
    {
        // every move of this window: one write of the properties file
        appPropertyManager.inSaveBatch(() -> {
            for (String appId : expectedAppIds)
                moveApplicationToWindow(targetWindow, appId, allWindows);
        });
    }


    /* Moves the tab of {@code appId} from whichever window holds it into {@code targetWindow}. */
    private void moveApplicationToWindow(
            TabletPane targetWindow,
            String appId,
            Map<String, TabletPane> allWindows)
    {
        // Find the tab with this application ID in any window
        Tab foundTab = null;
        TabletPane sourceWindow = null;

        for (TabletPane window : allWindows.values()) {
            for (Tab tab : window.getTabs()) {
                Tablet app = window.applicationOf(tab);
                if (app != null && app.getApplicationId().equals(appId)) {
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
                sourceWindow.getTabs().remove(foundTab);
                targetWindow.getTabs().add(foundTab);
                targetWindow.moveTabConfigFromPane(foundTab, sourceWindow);
            } finally {
                // Restore original auto-close setting
                sourceWindow.suspendAutoClose(originalAutoClose);
            }

        } else if (foundTab == null) {
            log.warn("Application {} not found in any window during restoration", appId);
        }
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
