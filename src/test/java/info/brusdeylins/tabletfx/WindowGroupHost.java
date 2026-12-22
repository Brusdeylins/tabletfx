/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import javafx.stage.Stage;

/**
 * Test host of one window group: a primary window on a real stage over an in-memory store, and tablets recording
 * their callbacks, any of which can be told to throw.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
final class WindowGroupHost
{
    /* FX event-queue rounds that let a restore or a display change run through its chained pulses */
    private static final int ROUNDS = 25;

    final InMemoryConfigStore store = new InMemoryConfigStore();
    final TabletPane pane;
    Stage stage;

    /* the tablets the next instance creations hand out, then plain recording ones */
    private final Deque<RecordingTablet> prepared = new ArrayDeque<>();

    /** A group over the store {@code persisted} has filled before the primary pane is built. */
    WindowGroupHost(Consumer<InMemoryConfigStore> persisted)
    {
        persisted.accept(store);
        pane = onFx(() -> new TabletPane(new TabletEnvironment(
                "test", Color.BLACK, store, new Factory(), null, null, null, null)));
    }


    WindowGroupHost()
    {
        this((store) -> {
        });
    }


    /** Shows the primary window and lets its restore run. */
    WindowGroupHost show()
    {
        onFx(() -> {
            stage = new Stage();
            stage.setScene(new Scene(pane));
            stage.show();
        });
        drainFx();
        return this;
    }


    /** Hands out {@code tablet} as the next instance, to a restore for example. */
    void prepare(RecordingTablet tablet)
    {
        prepared.add(tablet);
    }


    /** Opens {@code tablet} in {@code window}. */
    RecordingTablet open(TabletPane window, RecordingTablet tablet)
    {
        onFx(() -> {
            prepared.add(tablet);
            window.openTablet("chart", "Chart");
        });
        return tablet;
    }


    RecordingTablet open(RecordingTablet tablet)
    {
        return open(pane, tablet);
    }


    /** Opens a secondary window with one tablet. */
    TabletPane openSecondary(String windowId, RecordingTablet tablet)
    {
        TabletPane window = onFx(() -> {
            TabletPane secondary = pane.newSecondaryPane(windowId);
            SecondaryWindowOpener.open(secondary, pane.getScene(), (stage) -> {
            });
            return secondary;
        });
        drainFx();
        open(window, tablet);
        return window;
    }


    /** The tablets persisted in the configuration. */
    List<String> persistedTablets()
    {
        return onFx(() -> Arrays.asList(pane.getLayoutStore().getTabletIDs()));
    }


    /** The display ID of a display setup, created when it is new. */
    String displayId(String hash)
    {
        return onFx(() -> "set" + pane.getLayoutStore().getDisplayIdForHash(hash));
    }


    /**
     * A confirmed change to the display setup {@code hash}: its screens are the live ones, too, or the
     * {@code DisplayMonitor} would take the group back to the real ones.
     */
    void changeDisplays(String hash)
    {
        DisplaySupport support = pane.getSupport();
        String oldHash = support.getLastDisplaySetupHash();
        support.displaySetupChanged(new DisplaySupport.DisplaySnapshot(List.of(), hash));
        support.confirmDisplayChange(oldHash, hash);
    }


    String currentDisplayId()
    {
        return displayId(pane.getSupport().getLastDisplaySetupHash());
    }


    /** Drops the dragged tab on the empty end of the tab bar of {@code window}. */
    static void dropBesideTabs(TabletPane window)
    {
        Node bar = window.lookup(".tab-header-area");
        Bounds bounds = bar.localToScene(bar.getLayoutBounds());
        ((TabletPaneSkin) window.getSkin()).dropOnTabs(bounds.getMaxX() - 1, bounds.getCenterY());
    }


    /** Waits until the tasks queued on the FX thread have run, chained ones up to {@code ROUNDS} deep. */
    static void drainFx()
    {
        for (int round = 0; round < ROUNDS; round++)
            onFx(() -> {
            });
    }


    /** Ends the group off the FX thread: the shutdown waits for the DisplayMonitor thread. */
    void close()
    {
        onFx(() -> {
            if (stage != null)
                stage.hide();
        });
        drainFx();
        pane.getSupport().shutdown();
    }

    /** A tablet recording its callbacks; the one named by {@code failing} throws. */
    static class RecordingTablet extends AbstractTablet
    {
        final List<String> calls = new CopyOnWriteArrayList<>();
        private final String failing;

        RecordingTablet()
        {
            this("");
        }


        RecordingTablet(String failing)
        {
            this.failing = failing;
        }


        private void called(String callback)
        {
            calls.add(callback);
            if (callback.equals(failing))
                throw new IllegalStateException("failing " + callback);
        }


        @Override
        public void createUI(Tab tab)
        {
            tab.setContent(new Label("content"));
            called("createUI");
        }


        @Override
        public void onInit()
        {
            called("onInit");
        }


        @Override
        public void onDeinit(boolean closedForGood)
        {
            called("onDeinit");
        }


        @Override
        public void onDisplayChange()
        {
            called("onDisplayChange");
        }


        @Override
        protected void onTabShownChanged(boolean shown)
        {
            called("onTabShownChanged");
        }
    }

    /** Knows the type "chart" only. */
    private final class Factory implements TabletFactory
    {
        @Override
        public Tablet createTablet(String type)
        {
            return prepared.isEmpty() ? new RecordingTablet() : prepared.poll();
        }


        @Override
        public Node createIcon(String type)
        {
            return new Label(type);
        }


        @Override
        public boolean isRegistered(String type)
        {
            return type.equals("chart");
        }
    }
}
