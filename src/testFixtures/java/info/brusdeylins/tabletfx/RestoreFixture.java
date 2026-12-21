/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/**
 * The package-private restore entry of {@link LayoutRestorer} and the window group of a pane for the host's tests,
 * which live outside the package. FX thread only, like the restore itself.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public final class RestoreFixture
{

    private RestoreFixture()
    {
    }


    /**
     * The hash of the display setup {@code pane}'s window group saw last.
     *
     * @param pane a tab pane
     * @return the display setup hash
     */
    public static String displaySetupHash(TabletPane pane)
    {
        return pane.getSupport().getLastDisplaySetupHash();
    }


    /**
     * Ends {@code pane}'s window group — its display monitor and placement writer — as the primary window's close
     * does.
     *
     * @param pane a tab pane
     */
    public static void shutdownGroup(TabletPane pane)
    {
        pane.getSupport().shutdown();
    }


    /**
     * The id of the display setup of {@code pane}'s current screens, linked on the first call.
     *
     * @param pane the primary tab pane
     * @return the display setup id, e.g. "set1"
     */
    public static String displayId(TabletPane pane)
    {
        return "set" + pane.getAppPropertyManager().getDisplayIdForHash(pane.getSupport().getLastDisplaySetupHash());
    }


    /**
     * Starts the staggered restore of {@code pane}'s group with the next step scheduled on {@code pulse}.
     *
     * @param pane    the primary tab pane
     * @param factory the tablet factory of the restore
     * @param pulse   the scheduler of the next step — a hand-driven queue in a test
     * @return whether the restore has finished, or null when nothing could be restored
     */
    public static BooleanSupplier restore(TabletPane pane, TabletFactory factory, Executor pulse)
    {
        LayoutRestorer.RestoreRun run = LayoutRestorer.restoreWindowsAndApplications(pane, factory, pulse);
        return run != null ? run::isFinished : null;
    }
}
