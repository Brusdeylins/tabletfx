/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import info.brusdeylins.tabletfx.WindowGroupHost.RecordingTablet;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.scene.Node;
import javafx.scene.control.Label;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;


/**
 * A tablet throwing in one of its callbacks harms itself only: its tab shows the error or stays usable, the other
 * tablets of the window hear every callback.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class TabletFaultIsolationTest
{
    private WindowGroupHost host;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @BeforeEach
    void showWindow()
    {
        host = new WindowGroupHost().show();
    }


    @AfterEach
    void closeWindow()
    {
        host.close();
    }


    @ParameterizedTest
    @ValueSource(strings = {"createUI", "onInit"})
    void aTabletThatDoesNotStartShowsTheErrorInItsTab(String callback)
    {
        RecordingTablet failing = host.open(new RecordingTablet(callback));

        assertThat(onFx(() -> host.pane.getTabs().contains(failing.getTab()))).isTrue();
        assertThat(onFx(() -> ((Label) failing.getTab().getContent()).getText())).contains("failing " + callback);
        assertThat(failing.calls).last().isEqualTo(callback);
    }


    @ParameterizedTest
    @ValueSource(strings = {"onDisplayChange", "onTabShownChanged"})
    void aTabletThrowingInALaterCallbackKeepsItsUi(String callback)
    {
        RecordingTablet failing = host.open(new RecordingTablet(callback));

        assertThat(failing.calls).contains("onDisplayChange", "onTabShownChanged");
        assertThat(onFx(() -> ((Label) failing.getTab().getContent()).getText())).isEqualTo("content");
    }


    @Test
    void aTabletThrowingInOnDeinitDoesNotKeepTheOthersFromTheirs()
    {
        host.open(new RecordingTablet("onDeinit"));
        RecordingTablet other = host.open(new RecordingTablet());

        onFx(() -> host.stage.hide());

        assertThat(other.calls).contains("onDeinit");
    }


    @Test
    void aTabletThrowingInOnDisplayChangeDoesNotStopTheSwitch()
    {
        String newDisplayId = host.displayId("other");
        host.open(new RecordingTablet("onDisplayChange"));
        RecordingTablet other = host.open(new RecordingTablet());

        host.pane.getSupport().notifyDisplayChange("any", "other");
        WindowGroupHost.drainFx();

        assertThat(other.getDisplayId()).isEqualTo(newDisplayId);
    }


    /* A primary window over {@code store} that hands out {@code tablets}, told to an observer that always throws */
    private static TabletPane paneWithFailingObserver(ConfigStore store, Deque<Tablet> tablets)
    {
        TabletFactory factory = new TabletFactory() {
            @Override
            public Tablet createTablet(String type)
            {
                return tablets.poll();
            }


            @Override
            public Node createIcon(String type)
            {
                return null;
            }


            @Override
            public boolean isRegistered(String type)
            {
                return true;
            }
        };
        StartupObserver observer = (StartupObserver) Proxy.newProxyInstance(
                TabletFaultIsolationTest.class.getClassLoader(), new Class<?>[]{StartupObserver.class},
                (proxy, method, arguments) -> {
                    throw new IllegalStateException("failing observer");
                });
        return onFx(() -> new TabletPane(TabletEnvironment.builder(store, factory).startupObserver(observer).build()));
    }


    @Test
    void aThrowingObserverHarmsNeitherATabletNorTheRestore()
    {
        InMemoryConfigStore store = new InMemoryConfigStore();
        List<RecordingTablet> tablets = List.of(new RecordingTablet(), new RecordingTablet());
        TabletPane pane = paneWithFailingObserver(store, new ArrayDeque<>(tablets));
        try {
            onFx(() -> {
                LayoutStore layout = pane.getLayoutStore();
                String displayId = "set" + layout.getDisplayIdForHash(pane.getSupport().getLastDisplaySetupHash());
                for (String id : List.of("app1", "app2")) {
                    store.setStringProperty("tab." + id, "app-type", "chart");
                    layout.addTabletID(displayId, "win1", id);
                }
                LayoutRestorer.restoreWindowsAndTablets(pane, pane.environment().factory());
            });
            WindowGroupHost.drainFx();

            assertThat(onFx(() -> pane.getTabs().stream().map(pane::tabletOf).toList())).isEqualTo(tablets);
            assertThat(tablets).allSatisfy((tablet) -> {
                assertThat(tablet.calls).contains("onTabShownChanged");
                assertThat(onFx(() -> ((Label) tablet.getTab().getContent()).getText())).isEqualTo("content");
            });
        } finally {
            pane.getSupport().shutdown();
        }
    }


    @Test
    void aStoreThatCannotSaveDoesNotKeepATabletFromItsEnd()
    {
        AtomicBoolean failing = new AtomicBoolean();
        InMemoryConfigStore values = new InMemoryConfigStore();
        ConfigStore store = (ConfigStore) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ConfigStore.class}, (proxy, method, arguments) -> {
                    if (failing.get() && method.getName().equals("save"))
                        throw new IllegalStateException("disk full");
                    try {
                        return method.invoke(values, arguments);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        RecordingTablet first = new RecordingTablet();
        RecordingTablet second = new RecordingTablet();
        TabletPane pane = paneWithFailingObserver(store, new ArrayDeque<>(List.of(first, second)));
        try {
            onFx(() -> {
                pane.openTablet("chart", "Chart");
                pane.openTablet("chart", "Chart");
                failing.set(true);
                pane.fireWindowClosingEventsForTest(false);
            });

            assertThat(first.calls).contains("onDeinit");
            assertThat(second.calls).contains("onDeinit");
        } finally {
            failing.set(false);
            pane.getSupport().shutdown();
        }
    }
}
