/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Formatter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Tab;
import javafx.scene.input.DataFormat;
import javafx.stage.Screen;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The DisplaySupport holds the state of one window group — the TabletPanes of a primary
 * window and its secondary windows, which share one support.
 *
 * <ul>
 * <li>SourceTabPane: The TabPane where the tab was dragged from.
 * <li>DraggedTab: The Tab which is dragged.
 * <li>Windows: The tab panes of the group, the primary one first.
 * <li>Display setup: The monitored display setup, the configuration freeze while a display change is
 * confirmed and restored, and the grace window after it. A confirmed change reaches the
 * {@link DisplayChangeListener}s on the FX application thread.
 * </ul>
 *
 * @see TabletPane
 * @author Matthias Brusdeylins
 */
public class DisplaySupport
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // The TabPane where the tab was dragged from.
    private TabletPane sourceTabPane = null;

    // The Tab which is dragged.
    private Tab draggedTab = null;

    // The ID of the dragging support.
    private static final AtomicLong idGenerator = new AtomicLong();
    private final String draggingID = "DisplaySupport-" + idGenerator.incrementAndGet();

    // thr custom data format
    DataFormat format = new DataFormat("text/" + draggingID);

    // The windows of this group: the primary one first, then the secondary ones in opening order
    private final CopyOnWriteArrayList<TabletPane> windows = new CopyOnWriteArrayList<>();

    // When a display change started restoring the window structure, 0 when none runs — saves wait it out
    private volatile long displayChangeTime = 0;

    // How long a started display change restoration blocks the saving of window placements at most
    private static final long DISPLAY_CHANGE_GRACE_MS = 15000;

    // last display setup hash
    private volatile String lastDisplaySetupHash = null;

    // Cached monitor snapshot with its hash, refreshed on the FX thread by a Screen listener so the
    // background DisplayMonitor never reads the FX-thread-only Screen list directly (P20), and the
    // window listeners compare hashes at drag rate without hashing. One field, so both stay paired.
    private volatile DisplaySnapshot cachedDisplaySetup;

    // The Screen listener refreshing the cached snapshot, kept so shutdown() can remove it from the static list
    private final ListChangeListener<Screen> screenListener = change -> cachedDisplaySetup = snapshotDisplaySetup();

    // Set by shutdown(), so a Screen listener registration still queued then never attaches the listener
    private volatile boolean shutDown = false;

    /* A monitor list and its hash, taken together. */
    private record DisplaySnapshot(List<DisplayInfo> setup, String hash) {
    }

    // Display change listeners
    private final List<DisplayChangeListener> displayChangeListeners = new CopyOnWriteArrayList<>();

    // Periodic display monitoring
    private final ScheduledExecutorService displayMonitor = Executors.newSingleThreadScheduledExecutor(
            r -> {
                Thread t = new Thread(r, "DisplayMonitor");
                t.setDaemon(true);
                return t;
            });

    // Display monitoring configuration
    private static final int DISPLAY_CHECK_INTERVAL_MS = 1000; // Check every 1 second
    private static final int DISPLAY_CHANGE_CONFIRMATION_DELAY_MS = 2000; // Wait 2 seconds to confirm change

    // Confirmation tracking
    private String pendingDisplayHash = null;
    private long displayChangeDetectedTime = 0;

    // Global configuration freeze during display transitions
    private volatile boolean configurationFrozen = false;

    // Set once the group exits, never reset: closing windows write their exit snapshots, nothing else is saved
    private volatile boolean exiting = false;

    // The writer of this group's window placements — one per group, so groups never write each other's store
    private final ConfigurationPersistenceManager persistence = new ConfigurationPersistenceManager(
            ConfigurationPersistenceManager.FLUSH_TIMEOUT_MS);

    /** Interface for display change notifications — delivered on the FX application thread. */
    public interface DisplayChangeListener
    {
        void onDisplayConfigurationChanged(String oldDisplayHash, String newDisplayHash);
    }

    /**
     * Get the monitor information.
     *
     * <p>
     * It returns the monitor information of a connected monitor.
     *
     * @return the monitor information
     */
    public static class DisplayInfo
    {
        public final String id;
        public final int width, height;

        public DisplayInfo(String id, int width, int height)
        {
            this.id = id;
            this.width = width;
            this.height = height;
        }


        @Override
        public String toString()
        {
            return id + " [" + width + "×" + height + "]";
        }
    }

    /** Constructs a new DisplaySupport. */
    public DisplaySupport()
    {
        // Compute the initial monitor snapshot once, then keep it fresh via an FX-thread Screen
        // listener so the background DisplayMonitor reads only the cached snapshot (P20).
        cachedDisplaySetup = snapshotDisplaySetup();
        startDisplaySetupCaching();

        // initial display setup hash
        updateDisplayHash();

        // Start periodic display monitoring
        startDisplayMonitoring();
    }


    /** Updates the display setup hash. Call if the display setup has changed. */
    public void updateDisplayHash()
    {
        // update the display setup hash
        lastDisplaySetupHash = getLiveDisplaySetupHash();
    }


    /**
     * Get the list of monitors.
     *
     * <p>
     * It returns a list of {@link DisplayInfo} objects for each connected monitor.
     *
     * @return the list of monitors
     */
    public List<DisplayInfo> getDisplaySetup()
    {
        // Return the cached snapshot maintained by the FX-thread Screen listener — the background
        // DisplayMonitor must not read the FX-thread-only Screen list directly (P20).
        return cachedDisplaySetup.setup();
    }


    /**
     * The hash of the monitors connected now — {@link #getDisplaySetupHash} of {@link #getDisplaySetup()},
     * cached with it. Unlike {@link #getLastDisplaySetupHash()}, it changes as soon as a monitor change
     * arrives, before the change is confirmed.
     *
     * @return the hash of the current display setup
     */
    public String getLiveDisplaySetupHash()
    {
        return cachedDisplaySetup.hash();
    }


    /* Enumerates the monitors and hashes them in one snapshot. FX thread only — see computeDisplaySetup(). */
    private DisplaySnapshot snapshotDisplaySetup()
    {
        List<DisplayInfo> setup = computeDisplaySetup();
        return new DisplaySnapshot(setup, getDisplaySetupHash(setup));
    }


    /**
     * Enumerate the connected monitors via the JavaFX {@link Screen} list (no AWT Toolkit init —
     * avoids a ~6s FX-thread freeze on the first call while macOS loads the native AWT libraries).
     * MUST run on the FX Application Thread, which owns the {@code Screen} list.
     *
     * @return the sorted list of monitors
     */
    private static List<DisplayInfo> computeDisplaySetup()
    {
        List<DisplayInfo> list = new ArrayList<>();
        for (Screen screen : Screen.getScreens()) {
            Rectangle2D b = screen.getBounds();
            // Identify each monitor by its virtual-desktop origin, stable across restarts.
            String id = (int) b.getMinX() + "," + (int) b.getMinY();
            list.add(new DisplayInfo(id, (int) b.getWidth(), (int) b.getHeight()));
        }
        // sort the ids of the monitors to have a consistent order for a hash value
        Collections.sort(list, Comparator.comparing(mi -> mi.id));
        return list;
    }


    /**
     * Register an FX-thread listener on the {@link Screen} list that refreshes the cached monitor
     * snapshot on every change, so {@link #getDisplaySetup()} can serve the background monitor thread
     * without an off-thread {@code Screen} read (P20).
     */
    private void startDisplaySetupCaching()
    {
        Runnable register = () -> {
            if (shutDown)
                return;
            Screen.getScreens().addListener(screenListener);
            cachedDisplaySetup = snapshotDisplaySetup();
        };
        if (Platform.isFxApplicationThread())
            register.run();
        else
            Platform.runLater(register);
    }


    /**
     * Get a hash value for the monitor setup.
     *
     * <p>
     * It creates an MD5 hash of the monitor information — a fingerprint, no security function: it keys the
     * persisted layouts ({@code tab.set-hash}), so another algorithm would orphan every stored layout.
     *
     * @param monitors the list of monitors
     * @return the hash value as a hex string
     */
    public String getDisplaySetupHash(List<DisplayInfo> monitors)
    {
        // Baue einen deterministischen String
        StringBuilder sb = new StringBuilder();
        for (DisplayInfo mi : monitors) {
            sb.append(mi.id).append(':').append(mi.width).append('x').append(mi.height).append(';');
        }
        try {
            MessageDigest md = MessageDigest.getInstance("MD5"); // MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            // nach hex wandeln
            try (Formatter fmt = new Formatter()) {
                for (byte b : digest) {
                    fmt.format("%02x", b);
                }
                return fmt.toString();
            }

        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("MD5 not available", e);
        }
    }


    /**
     * Returns the last display setup hash.
     *
     * <p>
     * It returns the hash value of the last display setup.
     *
     * @return the last display setup hash
     */
    public String getLastDisplaySetupHash()
    {
        return lastDisplaySetupHash;
    }


    /**
     * Start periodic display monitoring without AWT Toolkit dependency. Checks every 1 second for
     * display configuration changes.
     */
    private void startDisplayMonitoring()
    {
        displayMonitor.scheduleWithFixedDelay(
                this::checkDisplayChanges,
                DISPLAY_CHECK_INTERVAL_MS,
                DISPLAY_CHECK_INTERVAL_MS,
                TimeUnit.MILLISECONDS);
    }


    /**
     * Check for display configuration changes with confirmation delay to avoid temporary states
     * during monitor connection/disconnection.
     */
    private void checkDisplayChanges()
    {
        try {
            String oldHash = lastDisplaySetupHash;

            // The display hash now
            String newHash = getLiveDisplaySetupHash();

            if (!newHash.equals(oldHash)) {
                long currentTime = System.currentTimeMillis();

                // Check if this is a new change or continuation of pending change
                if (pendingDisplayHash == null || !pendingDisplayHash.equals(newHash)) {
                    // New change detected - IMMEDIATELY freeze all configuration changes
                    freezeConfiguration();
                    pendingDisplayHash = newHash;
                    displayChangeDetectedTime = currentTime;

                    return;
                }

                // Check if enough time has passed to confirm the change
                if (currentTime - displayChangeDetectedTime >= DISPLAY_CHANGE_CONFIRMATION_DELAY_MS) {
                    lastDisplaySetupHash = newHash;
                    pendingDisplayHash = null;
                    displayChangeDetectedTime = 0;

                    // Notify all listeners about confirmed display change
                    notifyDisplayChange(oldHash, newHash);
                }

            } else {
                // Hash returned to original or another stable state - reset pending change
                if (pendingDisplayHash != null) {
                    pendingDisplayHash = null;
                    displayChangeDetectedTime = 0;
                    configurationFrozen = false; // Unfreeze configuration
                }
            }
        } catch (Exception e) {
            log.error("Error during display monitoring check", e);
        }
    }


    /**
     * Delivers a confirmed display change to every listener on the FX thread, which owns the windows the
     * listeners restore — the change is confirmed on the {@code DisplayMonitor} thread.
     *
     * @param oldHash the previous display setup hash
     * @param newHash the new display setup hash
     */
    void notifyDisplayChange(String oldHash, String newHash)
    {
        Platform.runLater(() -> {
            for (DisplayChangeListener listener : displayChangeListeners) {
                try {
                    listener.onDisplayConfigurationChanged(oldHash, newHash);
                } catch (Exception e) {
                    log.error("Error notifying display change listener", e);
                }
            }
        });
    }


    /**
     * Add a display change listener.
     *
     * @param listener the listener to add
     */
    public void addDisplayChangeListener(DisplayChangeListener listener)
    {
        if (listener != null && !displayChangeListeners.contains(listener)) {
            displayChangeListeners.add(listener);
        }
    }


    /**
     * Remove a display change listener.
     *
     * @param listener the listener to remove
     */
    public void removeDisplayChangeListener(DisplayChangeListener listener)
    {
        if (listener != null && displayChangeListeners.contains(listener)) {
            displayChangeListeners.remove(listener);
        }
    }


    /**
     * Shutdown display monitoring, detach the Screen listener, end the placement writer, and cleanup resources.
     * Blocks, bounded, until the monitor and the placement writer ended — the primary window calls it on the FX
     * thread when its group is destroyed, after flushing the group's pending placements; a normal quit never
     * calls it, the daemon threads end with the JVM.
     */
    public void shutdown()
    {
        // Flag first, so a still queued registration skips; the list is FX-thread only, so remove it there
        shutDown = true;
        Runnable unregister = () -> Screen.getScreens().removeListener(screenListener);
        if (Platform.isFxApplicationThread())
            unregister.run();
        else
            Platform.runLater(unregister);

        displayMonitor.shutdown();
        try {
            if (!displayMonitor.awaitTermination(2, TimeUnit.SECONDS)) {
                displayMonitor.shutdownNow();
            }

        } catch (InterruptedException e) {
            displayMonitor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        displayChangeListeners.clear();

        // End the placement writer — the tasks it still has queued are waited for, bounded
        persistence.shutdown();
    }


    /**
     * The writer of this group's window placements, ended by {@link #shutdown()}.
     *
     * @return the group's persistence manager
     */
    ConfigurationPersistenceManager persistence()
    {
        return persistence;
    }


    /**
     * Check if configuration changes are currently frozen due to display transition.
     *
     * @return true if configuration should not be saved/modified
     */
    public boolean isConfigurationFrozen()
    {
        return configurationFrozen;
    }


    /** Freezes configuration changes as soon as a display change is detected, before it is confirmed. */
    void freezeConfiguration()
    {
        configurationFrozen = true;
    }


    /**
     * Manually unfreeze configuration after display restoration is complete. Package-private: only
     * the display restoration logic calls it.
     */
    void unfreezeConfiguration()
    {
        configurationFrozen = false;
    }


    /**
     * Marks the group as exiting — unlike the freeze, nothing releases it. The first call lets every window of
     * the group take its exit snapshot, so leaving fullscreen as part of the exit is never saved. FX thread only.
     *
     * @since 0.1.0
     */
    void markExiting()
    {
        if (exiting)
            return;
        windows.forEach((window) -> window.placement().snapshotForExit());
        exiting = true;
    }


    /**
     * Whether the group exits.
     *
     * @return whether the group exits
     * @since 0.1.0
     */
    boolean isExiting()
    {
        return exiting;
    }


    /**
     * set the TabPane where the tab was dragged from.
     *
     * @oaram sourceTabPane The TabPane where the tab was dragged from.
     */
    public void setSourceTabPane(TabletPane sourceTabPane)
    {
        this.sourceTabPane = sourceTabPane;
    }


    /** Returns the TabPane where the tab was dragged from. */
    public TabletPane getSourceTabPane()
    {
        return sourceTabPane;
    }


    /** Remove the source TabPane. */
    public void removeSourceTabPane()
    {
        sourceTabPane = null;
    }


    /**
     * Sets the Tab which is dragged.
     *
     * @param draggedTab The Tab which is dragged. can be null.
     */
    public void setDraggedTab(Tab draggedTab)
    {
        this.draggedTab = draggedTab;
    }


    /** Returns the Tab which is dragged. */
    public Tab getDraggedTab()
    {
        return draggedTab;
    }


    /** Removes the dragged tab. */
    public void removeDraggedTab()
    {
        draggedTab = null;
    }


    /**
     * Returns the ID of the dragging support. Only events with the same ID can be handled. So the
     * Tabs in different TabBars are grouped by this ID.
     */
    public String getDragGroupID()
    {
        return draggingID;
    }


    /** Returns the custom data format. */
    public DataFormat getDataFormat()
    {
        return format;
    }


    /**
     * The windows of this group: the primary one first, then every secondary one still open.
     *
     * @return a snapshot of the windows
     * @since 0.5.5
     */
    List<TabletPane> windows()
    {
        return List.copyOf(windows);
    }


    /**
     * Adds a window to this group.
     *
     * @param window the window
     * @since 0.5.5
     */
    void addWindow(TabletPane window)
    {
        windows.addIfAbsent(window);
    }


    /**
     * Removes a window from this group — it is closing.
     *
     * @param window the window
     * @since 0.5.5
     */
    void removeWindow(TabletPane window)
    {
        windows.remove(window);
    }


    /**
     * Starts the grace window of a display change: window placements are not saved while it lasts.
     *
     * @since 0.5.5
     */
    void markDisplayChange()
    {
        displayChangeTime = System.currentTimeMillis();
    }


    /**
     * Ends the grace window of a display change — its restoration is complete.
     *
     * @since 0.5.5
     */
    void clearDisplayChange()
    {
        displayChangeTime = 0;
    }


    /**
     * Whether a display change started its restoration less than 15 s ago and it is not complete yet.
     *
     * @return whether window placements must not be saved now
     * @since 0.5.5
     */
    boolean inDisplayChangeGrace()
    {
        long time = displayChangeTime;
        return time > 0 && System.currentTimeMillis() - time < DISPLAY_CHANGE_GRACE_MS;
    }
}
