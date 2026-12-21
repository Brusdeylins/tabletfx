/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * A display change confirmed off the FX thread, in a group of a primary and a secondary window: the group
 * handles it once and on the FX thread — an app configured for the new display is told its new display exactly
 * once, in the primary window and in the secondary one (a listener per window would tell the secondary window's
 * app several times), and the app without a configuration moves into win1 exactly once.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class DisplayChangeRestorerTest
{

    /* A display setup no machine reports — the change goes to a display ID of its own. */
    private static final String NEW_HASH = "display-change-restorer-test";


    /* One display and window assignment an app was told, and whether it was told on the FX thread. */
    private record Assignment(String displayId, String windowId, boolean onFx) {
    }


    /* An app recording every display and window assignment. */
    private static final class RecordingApp extends AbstractTablet
    {
        private final List<Assignment> assignments = new CopyOnWriteArrayList<>();


        @Override
        public void setDisplayAndWindowId(String displayId, String windowId)
        {
            assignments.add(new Assignment(displayId, windowId, Platform.isFxApplicationThread()));
            super.setDisplayAndWindowId(displayId, windowId);
        }


        @Override
        public void createUI(Tab tab)
        {
            tab.setContent(new Label("content"));
        }


        @Override
        public void onInit()
        {
        }


        @Override
        public void onDeinit(boolean appGettingDestroyed)
        {
        }


        @Override
        public void onDisplayChange()
        {
        }
    }


    private static final TabletFactory FACTORY = new TabletFactory() {
        @Override
        public Tablet createApplicationInstance(String applicationType)
        {
            return new RecordingApp();
        }


        @Override
        public Node createApplicationIcon(String applicationType)
        {
            return new Label(applicationType);
        }
    };


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    private static long tabsOf(TabletPane pane, Tablet app)
    {
        return onFx(() -> pane.getTabs().stream().filter((tab) -> tab.getUserData() == app).count());
    }


    @Test
    void aChangeConfirmedOffTheFxThreadIsHandledOnceOnTheFxThread() throws InterruptedException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        TabletPane primary = onFx(() -> new TabletPane(
                new TabletEnvironment("test", Color.BLACK, props, FACTORY, null, null, null, null)));
        TabletPane secondary = onFx(() -> primary.newSecondaryPane("win2"));
        LayoutStore appProps = primary.getAppPropertyManager();
        try {
            // A known display setup: a new one would take every existing app into its win1 when first seen
            String newDisplayId = onFx(() -> "set" + appProps.getDisplayIdForHash(NEW_HASH));
            RecordingApp configured = onFx(() -> (RecordingApp) primary.openApplication("chart", "configured"));
            RecordingApp kept = onFx(() -> (RecordingApp) secondary.openApplication("chart", "kept"));
            RecordingApp unconfigured = onFx(() -> (RecordingApp) secondary.openApplication("chart", "unconfigured"));
            onFx(() -> appProps.addApplicationID(newDisplayId, "win1", configured.getApplicationId()));
            onFx(() -> appProps.addApplicationID(newDisplayId, "win2", kept.getApplicationId()));
            configured.assignments.clear();
            kept.assignments.clear();
            unconfigured.assignments.clear();

            // The monitor confirms a change on its own thread
            String oldHash = primary.getSupport().getLastDisplaySetupHash();
            Thread monitor = new Thread(() -> primary.getSupport().notifyDisplayChange(oldHash, NEW_HASH));
            monitor.start();
            monitor.join();

            // The restoration runs over six chained FX pulses; each barrier runs behind one more of them
            for (int pulse = 0; pulse < 10; pulse++)
                onFx(() -> {
                });

            assertThat(configured.assignments).containsExactly(new Assignment(newDisplayId, "win1", true));
            assertThat(kept.assignments).containsExactly(new Assignment(newDisplayId, "win2", true));
            assertThat(unconfigured.assignments)
                    .isNotEmpty()
                    .allMatch((assignment) -> assignment.onFx()
                            && assignment.displayId().equals(newDisplayId)
                            && assignment.windowId().equals("win1"));
            assertThat(tabsOf(primary, unconfigured)).isEqualTo(1);
            assertThat(tabsOf(secondary, unconfigured)).isZero();
            assertThat(tabsOf(secondary, kept)).isEqualTo(1);
            assertThat(onFx(() -> appProps.getApplicationIDs(newDisplayId, "win1")))
                    .containsOnlyOnce(unconfigured.getApplicationId());
        } finally {
            // Off the FX thread: the shutdown waits for the DisplayMonitor thread to end
            primary.getSupport().shutdown();
        }
    }
}
