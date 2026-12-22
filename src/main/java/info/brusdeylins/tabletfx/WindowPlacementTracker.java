/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.beans.value.ChangeListener;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * The placement of one window: restores it from the configuration, follows the window's state changes and
 * persists them once the window settled — the normal bounds apart from the maximized and fullscreen state, so
 * leaving the maximized state returns to the normal bounds. FX thread only.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class WindowPlacementTracker
{

    // Logger
    private static final Logger log = System.getLogger(WindowPlacementTracker.class.getName());

    // How long a window must stay unchanged before its placement is taken
    private static final Duration WINDOW_SETTLE = Duration.millis(500);

    // How long a window may take at most to leave its fullscreen or maximized state for a new place
    private static final Duration LEAVE_TIMEOUT = Duration.seconds(4);

    // How long after a quit out of fullscreen the exit still counts as its answer — not a later one of its own
    private static final java.time.Duration QUIT_ANSWER = java.time.Duration.ofMinutes(2);

    // How long ago a quit may have taken the window out of fullscreen: macOS asks to close only behind the animations
    private static final java.time.Duration FULLSCREEN_EXIT = java.time.Duration.ofSeconds(3);

    // The window ID this placement belongs to
    private final String windowId;

    // The configuration the placement is read from and written to
    private final LayoutStore layoutStore;

    // The support of the window's group: display setup, configuration freeze and display change grace
    private final DisplaySupport support;

    // The writer of the placement
    private final ConfigurationPersistenceManager persistenceManager;

    // The placement persisted for this window: its normal bounds survive maximizing and fullscreen
    private WindowPlacement placement;

    // The placement the window last settled in: applied, or taken once no settle ran
    private WindowPlacement settled;

    // Whether the window was maximized since it last settled in normal bounds: on macOS the flag can drop out for good
    // behind the zoom animation, with the window still filling its screen
    private boolean maximizedSeen;

    // The bounds the window reported in that placement — fullscreen or maximized, not its normal ones
    private Rectangle2D settledBounds;

    // The placement taken when the group started exiting — every closing write then persists it
    private ConfigurationPersistenceManager.WindowConfiguration exitSnapshot;

    // Set when the group started exiting amid a display change: the OS has moved the window, its placement is not saved
    private boolean unsettledAtExit;

    // The fullscreen placement a quit took the window out of, while its host may still ask the user — see beforeClose()
    private WindowPlacement beforeQuit;

    // The fullscreen placement the window left last, and when: a quit is asked for behind it only
    private WindowPlacement leftFullscreen;
    private long leftFullscreenAt;

    // Where that quit left the window: once it settles anywhere else, the user has moved on
    private WindowPlacement leftByQuit;

    // When that quit was asked for: an exit long after is not the one the user agreed to
    private long quitAskedAt;

    // Set while the window leaves its fullscreen or maximized state for a new place, whatever its flags say already
    private boolean leaving;

    // Set while the toolkit runs its nested event loop for a fullscreen exit
    private boolean inTransition;

    // Counts the placings of a window on display: a later one takes over from one still leaving the old state
    private int placing;

    // The stage of the window, once attached
    private Stage stage;

    // Restarted by every window state change: the placement is taken once the window settled, as the
    // macOS zoom animation reports intermediate sizes and maximized flags on its way (JDK-8355990)
    private PauseTransition windowSettle;

    // Set while a display change restores the window structure: no placement is saved meanwhile
    private boolean suspended;

    // Set once the window closes: its placement is persisted by persistNow() only
    private boolean stopped;


    /**
     * Constructs the placement of one window.
     *
     * @param windowId           the window ID
     * @param layoutStore        the configuration of the window's group
     * @param support            the support of the window's group
     * @param persistenceManager the writer of the placement
     */
    WindowPlacementTracker(
            String windowId,
            LayoutStore layoutStore,
            DisplaySupport support,
            ConfigurationPersistenceManager persistenceManager)
    {
        this.windowId = windowId;
        this.layoutStore = layoutStore;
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
                    .readPlacement(layoutStore.getConfigStore(), displayId, windowId);

            // no settings, use default values
            if (saved == null) {
                stage.setWidth(800);
                stage.setHeight(600);
                stage.setFullScreen(false);
                stage.setMaximized(false);
                stage.setIconified(false);
            } else {
                // a secondary window is on display already
                place(stage, onCurrentScreens(saved), () -> {
                });
            }
        } catch (Exception e) {
            log.log(Level.ERROR, "restore: Error applying the saved placement of window " + windowId, e);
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
        applyBounds(stage, saved);
        stage.setMaximized(saved.maximized());
        stage.setFullScreen(saved.fullscreen());
    }


    /* Takes a placement as this window's one and sets its normal bounds, not its state. */
    private void applyBounds(Stage stage, WindowPlacement saved)
    {
        this.placement = saved;
        this.settled = saved;
        this.maximizedSeen = saved.maximized();
        stage.setWidth(saved.normal().getWidth());
        stage.setHeight(saved.normal().getHeight());
        stage.setX(saved.normal().getMinX());
        stage.setY(saved.normal().getMinY());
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
     * @param done      runs once the window has its place — later when it leaves the fullscreen or maximized state for
     *                      it, never when a further placing takes over
     */
    void reapply(Stage stage, String displayId, Runnable done)
    {
        try {
            WindowPlacement saved = ConfigurationPersistenceManager
                    .readPlacement(layoutStore.getConfigStore(), displayId, windowId);
            if (saved == null) {
                // No configuration available - keep current position but validate it
                validateCurrentWindowPosition(stage);
                done.run();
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
                        layoutStore);
            }

            place(stage, validated, done);

        } catch (Exception e) {
            // The saved placement could not be applied - keep the current position but validate it
            log.log(Level.ERROR, "Error applying the saved window position for window " + windowId, e);
            validateCurrentWindowPosition(stage);
            done.run();
        }
    }


    /**
     * Brings the window back to the placement it last settled in, when the system moved it off that one: the displays
     * changed and changed back.
     *
     * @param done runs once the window has its place, never when a further placing takes over
     */
    void returnToSettled(Runnable done)
    {
        try {
            if (stage != null && settled != null && !stage.isIconified()
                    && !(reported(stage).equals(settled) && boundsOf(stage).equals(settledBounds))) {
                place(stage, onCurrentScreens(settled), done);
                return;
            }
        } catch (RuntimeException e) {
            log.log(Level.ERROR, "Error returning window " + windowId + " to its place", e);
        }
        done.run();
    }


    /**
     * Places a window that may be on display. The normal bounds of a fullscreen or maximized window cannot be set, and
     * a state entered along with new bounds forgets them: such a window leaves its state, takes the bounds and enters
     * the state of {@code target}, each once it is at rest.
     */
    private void place(Stage stage, WindowPlacement target, Runnable done)
    {
        int current = ++placing;
        beforeQuit = null;
        leftFullscreen = null;
        if (!stage.isShowing()) {
            applyPlacement(stage, target);
            done.run();
            return;
        }
        boolean normal = !leaving && !stage.isMaximized() && !stage.isFullScreen();
        if (!leaving && (target.maximized() || target.fullscreen()) && target.equals(placement)
                && target.equals(reported(stage)) && onScreenOf(target, stage)) {
            markSettled(target, stage);
            done.run();
            return;
        }
        Runnable takeBounds = () -> {
            // a failing step still reports: the configuration stays frozen until every window did
            try {
                applyBounds(stage, target);
                verifyBounds(stage, target, current);
            } catch (RuntimeException e) {
                log.log(Level.ERROR, "Error setting the bounds of window " + windowId, e);
            }
            if (!target.maximized() && !target.fullscreen()) {
                done.run();
                return;
            }
            whenAtRest(stage, current, () -> {
                try {
                    stage.setMaximized(target.maximized());
                    stage.setFullScreen(target.fullscreen());
                } catch (RuntimeException e) {
                    log.log(Level.ERROR, "Error setting the state of window " + windowId, e);
                }
                done.run();
            });
        };
        if (normal) {
            takeBounds.run();
            return;
        }

        // macOS runs a nested event loop in here until the window left its fullscreen space
        leaving = true;
        boolean nested = inTransition;
        inTransition = true;
        try {
            stage.setFullScreen(false);
            stage.setMaximized(false);
        } finally {
            inTransition = nested;
        }
        whenAtRest(stage, current, () -> {
            leaving = false;
            takeBounds.run();
        });
    }


    /*
     * Runs {@code action} once the stage reported no change for WINDOW_SETTLE, or after LEAVE_TIMEOUT — unless a
     * further placing took over or the group exits by then.
     */
    private void whenAtRest(Stage stage, int current, Runnable action)
    {
        List<Observable> state = List.of(stage.xProperty(), stage.yProperty(), stage.widthProperty(),
                stage.heightProperty(), stage.maximizedProperty(), stage.fullScreenProperty());
        PauseTransition rest = new PauseTransition(WINDOW_SETTLE);
        PauseTransition timeout = new PauseTransition(LEAVE_TIMEOUT);
        InvalidationListener restart = (changed) -> rest.playFromStart();

        // both can end in one pulse, as stop() holds back neither then
        AtomicBoolean ended = new AtomicBoolean(false);
        EventHandler<ActionEvent> over = (event) -> {
            if (inTransition && event.getSource() == rest) {
                rest.playFromStart();
                return;
            }
            if (ended.getAndSet(true))
                return;
            rest.stop();
            timeout.stop();
            state.forEach((property) -> property.removeListener(restart));
            if (current == placing && !support.isExiting())
                action.run();
        };
        rest.setOnFinished(over);
        timeout.setOnFinished(over);
        state.forEach((property) -> property.addListener(restart));
        rest.play();
        timeout.play();
    }


    /* Sets normal bounds the system did not take over once more — a maximized or fullscreen window reports others. */
    private void verifyBounds(Stage stage, WindowPlacement target, int current)
    {
        Platform.runLater(() -> {
            Rectangle2D bounds = target.normal();
            if (current != placing || stage.isMaximized() || stage.isFullScreen()
                    || Math.abs(stage.getWidth() - bounds.getWidth()) <= 5
                            && Math.abs(stage.getHeight() - bounds.getHeight()) <= 5
                            && Math.abs(stage.getX() - bounds.getMinX()) <= 5
                            && Math.abs(stage.getY() - bounds.getMinY()) <= 5)
                return;
            log.log(Level.WARNING,
                    "Window " + windowId + " did not take its bounds " + bounds + " but " + stage.getWidth() + "x"
                            + stage.getHeight() + " at " + stage.getX() + "," + stage.getY() + " - retrying");
            stage.setWidth(bounds.getWidth());
            stage.setHeight(bounds.getHeight());
            stage.setX(bounds.getMinX());
            stage.setY(bounds.getMinY());
        });
    }


    /* Whether the center of the window is on the screen of the center of the normal bounds. */
    private static boolean onScreenOf(WindowPlacement placement, Stage stage)
    {
        return screenAt(placement.normal()).equals(screenAt(boundsOf(stage)));
    }


    private static Rectangle2D boundsOf(Stage stage)
    {
        return new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
    }


    /* Records the placement the window settled in, along with the bounds it reports there. */
    private void markSettled(WindowPlacement in, Stage stage)
    {
        settled = in;
        settledBounds = boundsOf(stage);
    }


    private static List<Screen> screenAt(Rectangle2D bounds)
    {
        return Screen.getScreensForRectangle(bounds.getMinX() + bounds.getWidth() / 2,
                bounds.getMinY() + bounds.getHeight() / 2, 1, 1);
    }


    /**
     * Validate current window position and move to visible area if necessary.
     *
     * @param stage the stage to validate
     */
    private void validateCurrentWindowPosition(Stage stage)
    {
        try {
            Rectangle2D current = boundsOf(stage);
            Rectangle2D validated = onCurrentScreens(new WindowPlacement(current, false, false)).normal();

            if (validated.getMinX() != current.getMinX() || validated.getMinY() != current.getMinY()) {
                stage.setX(validated.getMinX());
                stage.setY(validated.getMinY());
            }

        } catch (Exception e) {
            log.log(Level.ERROR, "Error validating current window position", e);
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
        windowSettle.setOnFinished((event) -> {
            saveSoon();
            followQuit();
        });

        ChangeListener<Object> settle = (obs, oldVal, newVal) -> {
            if (!shouldSkipConfigurationSave())
                windowSettle.playFromStart();
        };
        stage.xProperty().addListener(settle);
        stage.yProperty().addListener(settle);
        stage.widthProperty().addListener(settle);
        stage.heightProperty().addListener(settle);
        stage.maximizedProperty().addListener((obs, was, maximized) -> maximizedSeen |= maximized);
        stage.maximizedProperty().addListener(settle);
        stage.fullScreenProperty().addListener((obs, was, fullscreen) -> {
            leftFullscreen = !fullscreen && !leaving && settled != null && settled.fullscreen() ? settled : null;
            leftFullscreenAt = System.nanoTime();
        });
        stage.fullScreenProperty().addListener(settle);
    }


    /** Takes the placement of the window as after a change of it: one made while saving was blocked is saved now. */
    void settle()
    {
        if (windowSettle != null && !stopped && !shouldSkipConfigurationSave())
            windowSettle.playFromStart();
    }


    /**
     * A close request of the group arrives. On macOS a quit takes the window out of fullscreen ahead of it, and the
     * host may ask the user first: the exit agreed to within {@link #QUIT_ANSWER} saves the fullscreen placement
     * nevertheless.
     */
    void beforeClose()
    {
        boolean left = settled != null && settled.fullscreen() && windowSettle != null
                && (windowSettle.getStatus() == Animation.Status.RUNNING || !stage.isFullScreen());
        boolean settledSince = !left && justLeftFullscreen();
        beforeQuit = left ? settled : settledSince ? leftFullscreen : null;
        quitAskedAt = System.nanoTime();
        leftByQuit = settledSince ? placement : null;
        leftFullscreen = null;
    }


    /* Whether the window left fullscreen a moment ago, maybe for a quit — it can have settled since. */
    private boolean justLeftFullscreen()
    {
        return leftFullscreen != null && System.nanoTime() - leftFullscreenAt < FULLSCREEN_EXIT.toNanos();
    }


    /* The window settled: a second place after the quit took it out of fullscreen is the user's own. */
    private void followQuit()
    {
        if (beforeQuit == null || leftByQuit == null && placement.fullscreen())
            return;
        if (leftByQuit == null)
            leftByQuit = placement;
        else if (!placement.equals(leftByQuit))
            beforeQuit = null;
    }


    /**
     * Schedules the save of the attached stage's placement, unless saving is blocked now. While a settle runs, its end
     * saves: the bounds on the way to the maximized state are no normal ones.
     */
    void saveSoon()
    {
        if (stage == null || stopped || windowSettle.getStatus() == Animation.Status.RUNNING
                || shouldSkipConfigurationSave())
            return;

        try {
            ConfigurationPersistenceManager.WindowConfiguration config = windowConfiguration(stage);
            markSettled(placement, stage);
            persistenceManager.scheduleWindowConfigSave(config, layoutStore);
        } catch (Exception e) {
            log.log(Level.ERROR, "Error saving window configuration for " + windowId, e);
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
        if (unsettledAtExit)
            return;
        persistenceManager.persistWindowConfigurationNow(
                support.isExiting() && exitSnapshot != null ? exitSnapshot : windowConfiguration(stage),
                layoutStore);
    }


    /**
     * Takes the exit snapshot: the placement the window last settled in while a settle still runs — the
     * exit may have taken the window out of fullscreen already, with its screen bounds still reported —
     * else its current placement, or the fullscreen one the quit took it out of. A change in the last
     * {@code WINDOW_SETTLE} before the exit is dropped. Amid a
     * display change there is none: the persisted placement stays.
     */
    void snapshotForExit()
    {
        if (stage == null)
            return;
        unsettledAtExit = shouldSkipConfigurationSave();
        if (unsettledAtExit)
            return;
        if (System.nanoTime() - quitAskedAt > QUIT_ANSWER.toNanos())
            beforeQuit = null;
        if (beforeQuit == null && justLeftFullscreen())
            beforeQuit = leftFullscreen;
        WindowPlacement kept = beforeQuit;
        if (kept == null && windowSettle.getStatus() == Animation.Status.RUNNING)
            kept = settled;
        exitSnapshot = kept != null
                ? new ConfigurationPersistenceManager.WindowConfiguration(displayId(), windowId, kept)
                : windowConfiguration(stage);
    }


    /**
     * Ends the saving of a closing window — a save scheduled now or by a settle still running would write its
     * placement again later.
     */
    void stop()
    {
        stopped = true;
        if (windowSettle != null)
            windowSettle.stop();
    }


    /** Drops a save still pending — the window closes for good and its configuration is removed. */
    void discardPending()
    {
        persistenceManager.discardPending(displayId(), windowId);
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
     * Whether saving is blocked now: during a restoration, the exit of the group or a display change.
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
        placement = reported(stage);
        if (!stage.isIconified() && !placement.fullscreen())
            maximizedSeen = placement.maximized();
        return new ConfigurationPersistenceManager.WindowConfiguration(displayId(), windowId, placement);
    }


    /* The effective placement of the stage now. */
    private WindowPlacement reported(Stage stage)
    {
        Rectangle2D reported = boundsOf(stage);
        List<Rectangle2D> visualBounds = Screen
                .getScreensForRectangle(reported)
                .stream()
                .map(Screen::getVisualBounds)
                .toList();

        // A window without a placement yet (never restored) starts out from its reported bounds
        return WindowPlacement.of(
                placement != null ? placement : new WindowPlacement(reported, false, false),
                reported,
                stage.isMaximized() || maximizedSeen,
                stage.isFullScreen(),
                stage.isIconified(),
                visualBounds);
    }


    /* The display ID of the current display setup. */
    private String displayId()
    {
        return "set" + layoutStore.getDisplayIdForHash(support.getLastDisplaySetupHash());
    }
}
