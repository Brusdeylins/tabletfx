/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

/**
 * Observes the start of a {@link TabletPane} for the host's startup diagnostics. Every method does nothing by
 * default and is called on the thread doing the observed work.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public interface StartupObserver
{

    /** The observer observing nothing. */
    StartupObserver NONE = new StartupObserver() {
    };

    /**
     * A section of a tablet's start — its {@code createUI} or {@code onInit} — ran from {@code startNanos} until
     * now.
     *
     * @param name       the section, e.g. "chart app3 createUI"
     * @param startNanos the start, as {@link System#nanoTime()}
     */
    default void section(String name, long startNanos)
    {
    }


    /** One tablet sits in the window group of the primary window when that window is first shown. */
    default void tabletAtShow()
    {
    }


    /** The restore of the saved layout begins. */
    default void restoreStarted()
    {
    }


    /** The restore of the saved layout has finished. */
    default void restoreFinished()
    {
    }


    /**
     * One step of the layout restore ran from {@code startNanos} until now.
     *
     * @param name       the step, e.g. "chart app3 restore step"
     * @param startNanos the start, as {@link System#nanoTime()}
     */
    default void restoreStep(String name, long startNanos)
    {
    }


    /**
     * The {@link FileConfigStore} has written its file.
     *
     * @param bytes the size of the written file
     */
    default void configSaved(long bytes)
    {
    }
}
