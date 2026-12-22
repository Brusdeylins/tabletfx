/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;

import info.brusdeylins.tabletfx.TabletConfig.Scope;
import java.util.concurrent.TimeUnit;
import javafx.scene.paint.Color;

/**
 * Shared fixture of the {@link SplitLayout} tests: tablets of one type on an in-memory store — the real
 * {@code DISPLAY} and {@code CLASS} keying, never the ini — and the FX barriers the layout checks run behind.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class SplitLayoutHost implements AutoCloseable
{

    private final InMemoryConfigStore store = new InMemoryConfigStore();
    private final TabletPane pane;


    SplitLayoutHost()
    {
        JavaFxTestSupport.startToolkit();
        pane = onFx(() -> new TabletPane(new TabletEnvironment("test", Color.BLACK, store,
                new PlainTablet.Factory(), null, null, null, null)));
    }


    /** A fresh tablet of the shared type: no DISPLAY value of its own, the type's CLASS values. */
    AbstractTablet open()
    {
        return onFx(() -> (AbstractTablet) pane.openTablet("help", "Help"));
    }


    static String read(AbstractTablet tablet, Scope scope, String key)
    {
        return onFx(() -> tablet.getStringProperty(scope, key, null));
    }


    void clearBatches()
    {
        synchronized (store) {
            store.batchEvents.clear();
        }
    }


    /** The save batches begun since the last {@link #clearBatches()} — one per filed drag. */
    long batches()
    {
        synchronized (store) {
            return store.batchEvents.stream().filter("begin"::equals).count();
        }
    }


    /** Three FX barriers: behind the after-layout check a size change queues, and the one a switch queues again. */
    static void settle()
    {
        for (int i = 0; i < 3; i++)
            onFx(() -> {
            });
    }


    static void sleep(long millis)
    {
        try {
            TimeUnit.MILLISECONDS.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }


    @Override
    public void close()
    {
        /* off the FX thread: the shutdown waits for the DisplayMonitor thread to end */
        pane.getSupport().shutdown();
    }
}
