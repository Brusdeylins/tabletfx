/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.invoke.MethodHandles;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javafx.geometry.Rectangle2D;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Manages buffered configuration persistence to prevent conflicts during OS reorganization events
 * while ensuring user changes are saved properly.
 *
 * @author Matthias Brusdeylins
 */
class ConfigurationPersistenceManager
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // Persistence executor — single-threaded; a save cancelled by the debounce leaves its queue at once
    private final ScheduledExecutorService persistenceExecutor;

    // Pending window configurations
    private final ConcurrentHashMap<String, WindowConfiguration> pendingConfigurations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ScheduledFuture<?>> pendingTasks = new ConcurrentHashMap<>();

    // The last serialized write whose wait timed out — see runSerialized()
    private volatile Future<?> stalledWrite;

    // Reorganization detection
    private final AtomicLong lastChangeTime = new AtomicLong(0);
    private final AtomicInteger rapidChangeCount = new AtomicInteger(0);
    private volatile boolean reorganizationInProgress = false;

    // The scheduled end of a reorganization — cancelled by shutdown(), it writes nothing
    private volatile ScheduledFuture<?> reorganizationEnd;

    // Configuration - optimized timing
    private static final long SAVE_DELAY_MS = 2000; // 2 seconds delay for normal saves
    private static final long REORGANIZATION_DETECTION_WINDOW_MS = 1000; // 1 second window for rapid change detection
    private static final int RAPID_CHANGE_THRESHOLD = 3; // 3+ changes in 1 second = reorganization
    private static final long REORGANIZATION_COOLDOWN_MS = 3000; // 3 seconds cooldown after reorganization
    static final long FLUSH_TIMEOUT_MS = 5000; // a window group's max wait for a serialized write

    // Max wait for a serialized write, and for the executor's termination before an inline one
    private final long flushTimeoutMs;

    /** Window configuration data structure */
    public static class WindowConfiguration
    {
        public final String windowId;
        public final String displayId;
        public final double x, y, width, height;
        public final boolean maximized, fullscreen;
        public final long timestamp;

        /* The bounds are the placement's NORMAL bounds — a maximized or fullscreen window keeps them. */
        WindowConfiguration(String displayId, String windowId, WindowPlacement placement)
        {
            this.windowId = windowId;
            this.displayId = displayId;
            this.x = placement.normal().getMinX();
            this.y = placement.normal().getMinY();
            this.width = placement.normal().getWidth();
            this.height = placement.normal().getHeight();
            this.maximized = placement.maximized();
            this.fullscreen = placement.fullscreen();
            this.timestamp = System.currentTimeMillis();
        }


        @Override
        public String toString()
        {
            return String.format(
                    "WindowConfig[%s@%s: %.0f,%.0f %.0fx%.0f max=%s full=%s]",
                    windowId, displayId, x, y, width, height, maximized, fullscreen);
        }
    }


    /**
     * A manager of one window group — its {@link DisplaySupport} owns it, with {@link #FLUSH_TIMEOUT_MS}.
     *
     * @param flushTimeoutMs the max wait for a serialized write, in ms
     */
    ConfigurationPersistenceManager(long flushTimeoutMs)
    {
        this.flushTimeoutMs = flushTimeoutMs;
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "ConfigPersistenceManager");
            t.setDaemon(true);
            return t;
        });
        executor.setRemoveOnCancelPolicy(true);
        this.persistenceExecutor = executor;
    }


    /**
     * Schedule window configuration save with debouncing and reorganization detection
     *
     * @param config          the window configuration to save
     * @param propertyManager the property manager to save to
     */
    public void scheduleWindowConfigSave(
            WindowConfiguration config, LayoutStore propertyManager)
    {

        long currentTime = System.currentTimeMillis();
        long lastChange = lastChangeTime.getAndSet(currentTime);

        // Detect rapid changes (potential OS reorganization)
        // Only count as rapid if within the 1-second detection window
        if (currentTime - lastChange < REORGANIZATION_DETECTION_WINDOW_MS) {
            int changeCount = rapidChangeCount.incrementAndGet();
            if (changeCount >= RAPID_CHANGE_THRESHOLD && !reorganizationInProgress) {
                reorganizationInProgress = true;
                // log.info("OS reorganization detected ({} changes in {}ms) - buffering saves",
                //        changeCount, REORGANIZATION_DETECTION_WINDOW_MS);

                // Schedule reorganization end detection with longer cooldown
                reorganizationEnd = persistenceExecutor.schedule(
                        () -> {
                            reorganizationInProgress = false;
                            rapidChangeCount.set(0);
                            //  log.info("OS reorganization ended - resuming normal saves");
                        },
                        REORGANIZATION_COOLDOWN_MS,
                        TimeUnit.MILLISECONDS);
            }

        } else {
            // Reset counter if changes are spread out (normal user interaction)
            rapidChangeCount.set(1);
        }

        String configKey = config.windowId + "@" + config.displayId;

        // Cancel previous pending save for this window
        ScheduledFuture<?> previousTask = pendingTasks.get(configKey);
        if (previousTask != null && !previousTask.isDone()) {
            previousTask.cancel(false);
        }

        // Store the latest configuration
        pendingConfigurations.put(configKey, config);

        // Schedule the save with appropriate delay
        // During reorganization: wait longer to avoid conflicts
        // Normal operation: standard 2-second delay
        long delay = reorganizationInProgress ? SAVE_DELAY_MS * 2 : SAVE_DELAY_MS;

        // Holder lets the task remove ITS OWN map entry only, so a completing stale task cannot
        // evict a newer replacement task's future (which would break debounce cancellation).
        AtomicReference<ScheduledFuture<?>> self = new AtomicReference<>();
        ScheduledFuture<?> saveTask = persistenceExecutor.schedule(
                () -> {
                    try {
                        WindowConfiguration configToSave = pendingConfigurations.remove(configKey);
                        if (configToSave != null) {
                            persistWindowConfiguration(configToSave, propertyManager);
                        }

                    } finally {
                        pendingTasks.remove(configKey, self.get());
                    }
                },
                delay,
                TimeUnit.MILLISECONDS);

        self.set(saveTask);
        pendingTasks.put(configKey, saveTask);
    }


    /**
     * Immediately save all pending configurations (for application shutdown)
     *
     * @param propertyManager the property manager to save to
     */
    public void flushPendingConfigurations(LayoutStore propertyManager)
    {

        // Cancel all pending tasks
        pendingTasks.values().forEach(task -> task.cancel(false));
        pendingTasks.clear();

        // Persist every pending configuration ON the single-threaded persistence executor, so this
        // flush is serialized behind any still-running save task — two threads must never write the
        // same ConfigStore concurrently, and cancel(false) above cannot stop a running task.
        // Each entry is taken out by its own remove, so one put meanwhile stays pending rather than
        // cleared unwritten, and the file is saved once for all windows, not once per window.
        Runnable flush = () -> {
            boolean written = false;
            for (String configKey : pendingConfigurations.keySet()) {
                WindowConfiguration config = pendingConfigurations.remove(configKey);
                if (config == null)
                    continue;
                try {
                    writeWindowConfiguration(config, propertyManager);
                    written = true;
                } catch (Exception e) {
                    log.error("Error flushing configuration for " + config.windowId, e);
                }
            }
            if (written)
                propertyManager.getPropertyManager().save();
        };

        runSerialized(flush, "Error flushing pending configurations before shutdown");
    }


    /**
     * Persist a window configuration at once, before returning (the window is closing) — a debounced save
     * still pending for the same window is dropped, and one already running is waited for, so neither can
     * overwrite this one later.
     *
     * @param config          the configuration to persist
     * @param propertyManager the property manager
     */
    void persistWindowConfigurationNow(
            WindowConfiguration config, LayoutStore propertyManager)
    {
        String configKey = config.windowId + "@" + config.displayId;
        ScheduledFuture<?> pendingTask = pendingTasks.remove(configKey);
        if (pendingTask != null) {
            pendingTask.cancel(false);
        }
        pendingConfigurations.remove(configKey);
        runSerialized(
                () -> persistWindowConfiguration(config, propertyManager),
                "Error persisting window configuration " + config);
    }


    /**
     * Runs a write ON the single-threaded persistence executor and waits for it, so it is serialized behind
     * any still-running save task — two threads must never write the same ConfigStore concurrently, and
     * {@code cancel(false)} cannot stop a running task. Once the executor is shut down, the write runs inline
     * after the executor terminated — a task still in flight would otherwise race it — and is dropped if it
     * does not terminate in time, as an inline write would then block on the hung one without bound. While a
     * write that timed out is still not done, the executor is stalled: a further write is queued behind it
     * without waiting, so a quit closing several windows blocks once, not once per window.
     *
     * @param write   the write to run
     * @param failure the message logged when the write fails or times out
     */
    private void runSerialized(Runnable write, String failure)
    {
        try {
            try {
                Future<?> submitted = persistenceExecutor.submit(write);
                Future<?> stalled = stalledWrite;
                if (stalled != null && !stalled.isDone()) {
                    log.error("{}: the persistence executor is stalled, the write stays queued", failure);
                    return;
                }
                try {
                    submitted.get(flushTimeoutMs, TimeUnit.MILLISECONDS);
                } catch (TimeoutException timedOut) {
                    stalledWrite = submitted;
                    throw timedOut;
                }
            } catch (RejectedExecutionException alreadyStopped) {
                if (persistenceExecutor.awaitTermination(flushTimeoutMs, TimeUnit.MILLISECONDS))
                    write.run();
                else
                    log.error("{}: the persistence executor did not terminate", failure);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error(failure, e);
        } catch (Exception e) {
            log.error(failure, e);
        }
    }


    /**
     * The window placement persisted for a window under a display setup — the counterpart of the write in
     * {@link #persistWindowConfiguration}.
     *
     * @param properties the properties to read from
     * @param displayId  the display setup id
     * @param windowId   the window id
     * @return the placement, or {@code null} if none is persisted completely — a width or height up to 10
     *         counts as none, so a damaged file never reaches {@link Rectangle2D} with a negative size
     */
    static WindowPlacement readPlacement(ConfigStore properties, String displayId, String windowId)
    {
        String windowPrefix = LayoutStore.windowSection(displayId, windowId);
        try {
            int width = properties.getIntProperty(windowPrefix, "width");
            int height = properties.getIntProperty(windowPrefix, "height");
            if (width <= 10 || height <= 10)
                return null;
            return new WindowPlacement(
                    new Rectangle2D(
                            properties.getIntProperty(windowPrefix, "x"),
                            properties.getIntProperty(windowPrefix, "y"),
                            width,
                            height),
                    properties.getBooleanProperty(windowPrefix, "maximized", false),
                    properties.getBooleanProperty(windowPrefix, "fullscreen", false));
        } catch (ConfigNotFoundException e) {
            return null;
        }
    }


    /**
     * Persist window configuration to property manager
     *
     * @param config          the configuration to persist
     * @param propertyManager the property manager
     */
    private void persistWindowConfiguration(
            WindowConfiguration config, LayoutStore propertyManager)
    {
        try {
            writeWindowConfiguration(config, propertyManager);
            propertyManager.getPropertyManager().save();

        } catch (Exception e) {
            log.error("Error persisting window configuration: " + config, e);
        }
    }


    /**
     * Set a window configuration's properties, without saving them.
     *
     * @param config          the configuration to set
     * @param propertyManager the property manager
     */
    private static void writeWindowConfiguration(
            WindowConfiguration config, LayoutStore propertyManager)
    {
        String prefix = LayoutStore.windowSection(config.displayId, config.windowId);

        var properties = propertyManager.getPropertyManager();
        properties.setIntProperty(prefix, "width", (int) config.width);
        properties.setIntProperty(prefix, "height", (int) config.height);
        properties.setIntProperty(prefix, "x", (int) config.x);
        properties.setIntProperty(prefix, "y", (int) config.y);
        properties.setBooleanProperty(prefix, "maximized", config.maximized);
        properties.setBooleanProperty(prefix, "fullscreen", config.fullscreen);
    }


    /**
     * Check if reorganization is currently in progress
     *
     * @return true if OS reorganization is detected
     */
    public boolean isReorganizationInProgress()
    {
        return reorganizationInProgress;
    }


    /**
     * Get the count of pending configurations
     *
     * @return number of pending configurations
     */
    public int getPendingConfigurationCount()
    {
        return pendingConfigurations.size();
    }


    /**
     * Shutdown the service and cleanup resources — the queued saves still run, each wait for the executor is
     * bounded by the flush timeout, and the pending end of a reorganization (it writes nothing) holds no quit.
     */
    public void shutdown()
    {
        ScheduledFuture<?> cooldown = reorganizationEnd;
        if (cooldown != null)
            cooldown.cancel(false);
        persistenceExecutor.shutdown();
        try {
            if (!persistenceExecutor.awaitTermination(flushTimeoutMs, TimeUnit.MILLISECONDS)) {
                log.warn("Executor did not terminate gracefully, forcing shutdown");
                persistenceExecutor.shutdownNow();
                // Wait a bit more for forced termination
                if (!persistenceExecutor.awaitTermination(flushTimeoutMs, TimeUnit.MILLISECONDS)) {
                    log.error("Executor did not terminate after forced shutdown");
                }
            }
        } catch (InterruptedException e) {
            log.warn("Shutdown interrupted, forcing immediate termination");
            persistenceExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            // Ensure cleanup happens even if termination fails
            pendingConfigurations.clear();
            pendingTasks.clear();
        }
    }
}
