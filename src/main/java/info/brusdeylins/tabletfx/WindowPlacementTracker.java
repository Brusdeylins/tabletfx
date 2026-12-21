/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.invoke.MethodHandles;
import java.util.List;
import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The placement of one window: restores it from the configuration, follows the window's state changes and
 * persists them once the window settled — the normal bounds apart from the maximized and fullscreen state, so
 * leaving the maximized state returns to the normal bounds. FX thread only.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
final class WindowPlacementTracker
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // How long a window must stay unchanged before its placement is taken
    private static final Duration WINDOW_SETTLE = Duration.millis(500);

    // The window ID this placement belongs to
    private final String windowId;

    // The configuration the placement is read from and written to
    private final LayoutStore appPropertyManager;

    // The support of the window's group: display setup, configuration freeze and display change grace
    private final DisplaySupport support;

    // The writer of the placement
    private final ConfigurationPersistenceManager persistenceManager;

    // The placement persisted for this window: its normal bounds survive maximizing and fullscreen
    private WindowPlacement placement;

    // The placement the window last settled in: applied, or taken once no settle ran
    private WindowPlacement settled;

    // The placement taken when the group started exiting — every closing write then persists it
    private ConfigurationPersistenceManager.WindowConfiguration exitSnapshot;

    // The stage of the window, once attached
    private Stage stage;

    // Restarted by every window state change: the placement is taken once the window settled, as the
    // macOS zoom animation reports intermediate sizes and maximized flags on its way (JDK-8355990)
    private PauseTransition windowSettle;

    // Set while a display change restores the window structure: no placement is saved meanwhile
    private volatile boolean suspended = false;


    /**
     * Constructs the placement of one window.
     *
     * @param windowId           the window ID
     * @param appPropertyManager the configuration of the window's group
     * @param support            the support of the window's group
     * @param persistenceManager the writer of the placement
     */
    WindowPlacementTracker(
            String windowId,
            LayoutStore appPropertyManager,
            DisplaySupport support,
            ConfigurationPersistenceManager persistenceManager)
    {
        this.windowId = windowId;
        this.appPropertyManager = appPropertyManager;
        this.support = support;
        this.persistenceManager = persistenceManager;
    }


    /**
     * Restores the persisted placement of this window under {@code displayId}, or 800 × 600 in the normal
     * state when none is persisted.
     *
     * @param stage     the stage of this window
     * @param displayId the display ID
     */
    void restore(Stage stage, String displayId)
    {
        // A failure must not escape: the caller installs the window's listeners after this restore
        try {
            WindowPlacement saved = ConfigurationPersistenceManager
                    .readPlacement(appPropertyManager.getPropertyManager(), displayId, windowId);

            // no settings, use default values
            if (saved == null) {
                stage.setWidth(800);
                stage.setHeight(600);
                stage.setFullScreen(false);
                stage.setMaximized(false);
                stage.setIconified(false);
            } else {
                applyPlacement(stage, onCurrentScreens(saved));
            }
        } catch (Exception e) {
            log.error("restore: Error applying the saved placement of window " + windowId, e);
        }
    }


    /**
     * Applies a persisted placement to the stage — the normal bounds first, then the state, so leaving the
     * maximized state returns to the normal bounds — and takes it as this window's placement.
     *
     * @param stage the stage of this window
     * @param saved the placement to apply
     */
    void applyPlacement(Stage stage, WindowPlacement saved)
    {
        this.placement = saved;
        this.settled = saved;
        stage.setWidth(saved.normal().getWidth());
        stage.setHeight(saved.normal().getHeight());
        stage.setX(saved.normal().getMinX());
        stage.setY(saved.normal().getMinY());
        stage.setMaximized(saved.maximized());
        stage.setFullScreen(saved.fullscreen());
    }


    /**
     * A persisted placement brought onto the screens connected now — see {@link WindowPlacement#onScreens}.
     * Reads the JavaFX screen list, not AWT, whose first use freezes the FX thread for seconds on macOS. FX
     * thread only.
     *
     * @param saved the persisted placement
     * @return the placement on the current screens
     */
    private static WindowPlacement onCurrentScreens(WindowPlacement saved)
    {
        return saved.onScreens(
                Screen.getScreens().stream().map(Screen::getBounds).toList(),
                Screen.getPrimary().getBounds());
    }


    /**
     * Applies the placement persisted under {@code displayId} again after a display change, brought onto the
     * screens connected now — a corrected position is persisted at once. Without a persisted placement, the
     * window keeps its position, moved into the visible area if needed.
     *
     * @param stage     the stage of this window
     * @param displayId the display ID
     */
    void reapply(Stage stage, String displayId)
    {
        try {
            WindowPlacement saved = ConfigurationPersistenceManager
                    .readPlacement(appPropertyManager.getPropertyManager(), displayId, windowId);
            if (saved == null) {
                // No configuration available - keep current position but validate it
                validateCurrentWindowPosition(stage);
                return;
            }

            // Validate and adjust position to current display bounds
            WindowPlacement validated = onCurrentScreens(saved);
            Rectangle2D validatedBounds = validated.normal();

            if (validatedBounds.getMinX() != saved.normal().getMinX()
                    || validatedBounds.getMinY() != saved.normal().getMinY()) {
                // Update the saved configuration with the corrected position — through the persistence
                // manager's single writer, so no debounced save of the window can overwrite it later
                persistenceManager.persistWindowConfigurationNow(
                        new ConfigurationPersistenceManager.WindowConfiguration(displayId, windowId, validated),
                        appPropertyManager);
            }

            // Apply the validated position as the normal bounds, then the persisted state
            applyPlacement(stage, validated);

            // Verify that the values were actually set (sometimes JavaFX ignores very small
            // values) — a maximized or fullscreen window reports its screen's size instead
            Platform.runLater(
                    () -> {
                        double actualWidth = stage.getWidth();
                        double actualHeight = stage.getHeight();
                        if (!stage.isMaximized()
                                && !stage.isFullScreen()
                                && (Math.abs(actualWidth - validatedBounds.getWidth()) > 5
                                        || Math.abs(actualHeight - validatedBounds.getHeight()) > 5)) {
                            log.warn(
                                    "Window {} size not properly restored: target={}x{}, actual={}x{} - retrying...",
                                    windowId,
                                    validatedBounds.getWidth(),
                                    validatedBounds.getHeight(),
                                    actualWidth,
                                    actualHeight);

                            // Retry setting the size
                            stage.setWidth(validatedBounds.getWidth());
                            stage.setHeight(validatedBounds.getHeight());
                        }
                    });

        } catch (Exception e) {
            // The saved placement could not be applied - keep the current position but validate it
            log.error("Error applying the saved window position for window " + windowId, e);
            validateCurrentWindowPosition(stage);
        }
    }


    /**
     * Validate current window position and move to visible area if necessary.
     *
     * @param stage the stage to validate
     */
    private void validateCurrentWindowPosition(Stage stage)
    {
        try {
            Rectangle2D current = new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
            Rectangle2D validated = onCurrentScreens(new WindowPlacement(current, false, false)).normal();

            if (validated.getMinX() != current.getMinX() || validated.getMinY() != current.getMinY()) {
                stage.setX(validated.getMinX());
                stage.setY(validated.getMinY());
            }

        } catch (Exception e) {
            log.error("Error validating current window position", e);
        }
    }


    /**
     * Follows the state changes of the window's stage: every change restarts the settle, the placement is
     * saved once the window settled.
     *
     * @param stage the stage of this window
     */
    void attach(Stage stage)
    {
        this.stage = stage;
        windowSettle = new PauseTransition(WINDOW_SETTLE);
        windowSettle.setOnFinished((event) -> saveSoon());

        ChangeListener<Object> settle = (obs, oldVal, newVal) -> {
            if (!shouldSkipConfigurationSave())
                windowSettle.playFromStart();
        };
        stage.xProperty().addListener(settle);
        stage.yProperty().addListener(settle);
        stage.widthProperty().addListener(settle);
        stage.heightProperty().addListener(settle);
        stage.maximizedProperty().addListener(settle);
        stage.fullScreenProperty().addListener(settle);
    }


    /** Schedules the save of the attached stage's placement, unless saving is blocked now. */
    void saveSoon()
    {
        if (stage == null || shouldSkipConfigurationSave())
            return;

        try {
            ConfigurationPersistenceManager.WindowConfiguration config = windowConfiguration(stage);

            // a save while a settle runs takes a placement on its way, never one the window settled in
            if (windowSettle == null || windowSettle.getStatus() != Animation.Status.RUNNING)
                settled = placement;
            persistenceManager.scheduleWindowConfigSave(config, appPropertyManager);
        } catch (Exception e) {
            log.error("Error saving window configuration for " + windowId, e);
        }
    }


    /**
     * Persists the placement of {@code stage} at once — the window is closing. While the group exits, the
     * exit snapshot is persisted instead: leaving fullscreen as part of the exit is never saved.
     *
     * @param stage the stage of this window
     */
    void persistNow(Stage stage)
    {
        persistenceManager.persistWindowConfigurationNow(
                support.isExiting() && exitSnapshot != null ? exitSnapshot : windowConfiguration(stage),
                appPropertyManager);
    }


    /**
     * Takes the exit snapshot: the placement the window last settled in while a settle still runs — the
     * exit may have taken the window out of fullscreen already, with its screen bounds still reported —
     * else its current placement. A change in the last {@code WINDOW_SETTLE} before the exit is dropped.
     */
    void snapshotForExit()
    {
        if (stage == null)
            return;
        exitSnapshot = windowSettle.getStatus() == Animation.Status.RUNNING && settled != null
                ? new ConfigurationPersistenceManager.WindowConfiguration(displayId(), windowId, settled)
                : windowConfiguration(stage);
    }


    /** Stops a settle still running — it would save a closed window's placement again later. */
    void stop()
    {
        if (windowSettle != null)
            windowSettle.stop();
    }


    /**
     * Blocks or releases the saving of this window's placement while a display change restores the window
     * structure.
     *
     * @param suspend whether saving is blocked
     */
    void suspend(boolean suspend)
    {
        this.suspended = suspend;
    }


    /**
     * Central protection function that determines if configuration saves should be skipped. This function
     * consolidates ALL protection logic in one place.
     *
     * @return true if save should be skipped, false if save is allowed
     */
    private boolean shouldSkipConfigurationSave()
    {
        // Check 1: Temporarily disabled during window restoration, or the group exits
        if (suspended || support.isExiting())
            return true;

        // Check 2: Configuration frozen during display transition
        if (support.isConfigurationFrozen())
            return true;

        // Check 3: Protection window after display change
        if (support.inDisplayChangeGrace())
            return true;

        // Check 4: Additional safety - verify display hash stability (the live hash is cached with the
        // display snapshot, so this runs at drag rate without hashing)
        String currentHash = support.getLastDisplaySetupHash();
        return currentHash != null && !currentHash.equals(support.getLiveDisplaySetupHash());
    }


    /**
     * This window's configuration under the current display setup: the effective placement of its stage,
     * which is taken over as this window's placement.
     *
     * @param stage the stage of this window
     * @return the configuration to persist
     */
    private ConfigurationPersistenceManager.WindowConfiguration windowConfiguration(Stage stage)
    {
        Rectangle2D reported = new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
        List<Rectangle2D> visualBounds = Screen
                .getScreensForRectangle(reported)
                .stream()
                .map(Screen::getVisualBounds)
                .toList();

        // A window without a placement yet (never restored) starts out from its reported bounds
        placement = WindowPlacement.of(
                placement != null ? placement : new WindowPlacement(reported, false, false),
                reported,
                stage.isMaximized(),
                stage.isFullScreen(),
                stage.isIconified(),
                visualBounds);
        return new ConfigurationPersistenceManager.WindowConfiguration(displayId(), windowId, placement);
    }


    /* The display ID of the current display setup. */
    private String displayId()
    {
        return "set" + appPropertyManager.getDisplayIdForHash(support.getLastDisplaySetupHash());
    }
}
