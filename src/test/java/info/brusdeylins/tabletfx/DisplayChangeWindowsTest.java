/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import info.brusdeylins.tabletfx.TabletConfig.Scope;
import info.brusdeylins.tabletfx.WindowGroupHost.RecordingTablet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import javafx.application.Platform;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * A display change that takes a tablet into another window: which values it hears, and what a change meeting a running
 * restore or a further change does.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class DisplayChangeWindowsTest
{
    private WindowGroupHost host;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void closeWindow()
    {
        host.close();
    }

    /** A tablet with a side bar in the DISPLAY scope, recording the value it reads on each display change. */
    private static final class SidebarTablet extends RecordingTablet
    {
        private final List<Integer> read = new CopyOnWriteArrayList<>();
        private final Region side = new Region();
        private SplitLayout layout;

        @Override
        public void createUI(Tab tab)
        {
            SplitPane split = new SplitPane(side, new Region());
            tab.setContent(split);
            layout = SplitLayout.forDisplay(this, "sidebar", split)
                    .side(side, SplitLayout.Side.START, 100, 400, 150)
                    .install();
        }


        @Override
        public void onDisplayChange()
        {
            read.add(getIntProperty(Scope.DISPLAY, "sidebar.h.side", -1));
            layout.apply();
        }
    }


    private void change(String newHash)
    {
        host.changeDisplays(newHash);
    }


    @Test
    void aTabletMovingToAnotherWindowReadsTheValuesItHasThere()
    {
        host = new WindowGroupHost().show();
        String newDisplayId = host.displayId("other");
        SidebarTablet tablet = new SidebarTablet();
        host.open(tablet);
        String section = "tab." + newDisplayId + ".win2." + tablet.getId();
        onFx(() -> {
            host.pane.getLayoutStore().addTabletID(newDisplayId, "win2", tablet.getId());
            host.store.setStringProperty(section, "sidebar.h.side", "333");
        });
        tablet.read.clear();

        change("other");
        WindowGroupHost.drainFx();

        assertThat(tablet.getWindowId()).isEqualTo("win2");
        assertThat(onFx(() -> ((TabletPane) tablet.getTab().getTabPane()).getWindowId())).isEqualTo("win2");
        assertThat(tablet.read).containsExactly(333);
        assertThat(host.store.getStringProperty(section, "sidebar.h.side", null)).isEqualTo("333");
        assertThat(onFx(() -> tablet.side.getWidth())).isBetween(332.0, 334.0);
    }


    @Test
    void theConfirmedSetupStaysTheCurrentOneBehindTheRestoration()
    {
        host = new WindowGroupHost().show();
        host.open(new RecordingTablet());
        host.displayId("other");

        change("other");
        WindowGroupHost.drainFx();

        assertThat(host.pane.getSupport().getLastDisplaySetupHash()).isEqualTo("other");
    }


    /** The first restoration must not move a tablet the second change already gave its place under the third setup. */
    @Test
    void aFurtherChangeTakesOverFromARunningRestoration()
    {
        host = new WindowGroupHost().show();
        String second = host.displayId("second");
        String third = host.displayId("third");
        RecordingTablet moving = host.open(new RecordingTablet());
        RecordingTablet staying = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", staying);
        LayoutStore layout = host.pane.getLayoutStore();
        onFx(() -> {
            layout.addTabletID(second, "win2", moving.getId());
            layout.addTabletID(second, "win2", staying.getId());
            layout.addTabletID(third, "win1", moving.getId());
            layout.addTabletID(third, "win2", staying.getId());
        });

        onFx(() -> {
            change("second");
            change("third");
        });
        WindowGroupHost.drainFx();

        assertThat(moving.getDisplayId()).isEqualTo(third);
        assertThat(moving.getWindowId()).isEqualTo("win1");
        assertThat(onFx(() -> host.pane.getTabs().contains(moving.getTab()))).isTrue();
        assertThat(onFx(() -> secondary.getTabs().contains(staying.getTab()))).isTrue();
        assertThat(onFx(() -> layout.getTabletIDs(third, "win1"))).containsExactly(moving.getId());
    }


    private List<String> tabs(TabletPane window)
    {
        return onFx(() -> window.getTabs().stream().map(window::tabletOf).filter(Objects::nonNull)
                .map(Tablet::getId).toList());
    }


    @Test
    void everyDisplaySetupKeepsItsOwnTabOrder()
    {
        host = new WindowGroupHost().show();
        String first = host.open(new RecordingTablet()).getId();
        String middle = host.open(new RecordingTablet()).getId();
        String last = host.open(new RecordingTablet()).getId();
        Tab selected = onFx(() -> host.pane.getSelectionModel().getSelectedItem());
        LayoutStore layout = host.pane.getLayoutStore();
        String second = host.displayId("second");
        onFx(() -> {
            layout.moveTabletID(second, "win1", "win2", middle);
            layout.setTabletIDsForWindow(second, "win1", new String[]{last, first});
        });
        String currentId = host.currentDisplayId();
        String original = host.pane.getSupport().getLastDisplaySetupHash();

        onFx(() -> change("second"));
        WindowGroupHost.drainFx();
        assertThat(tabs(host.pane)).containsExactly(last, first);
        assertThat(onFx(() -> host.pane.getSelectionModel().getSelectedItem())).isSameAs(selected);

        onFx(() -> change(original));
        WindowGroupHost.drainFx();
        assertThat(tabs(host.pane)).containsExactly(first, middle, last);
        assertThat(onFx(() -> layout.getTabletIDs(currentId, "win1")))
                .containsExactly(first, middle, last);
        assertThat(onFx(() -> host.pane.getTabs().getLast().getStyleClass())).contains("plus-tab");
    }


    /** The tab lands in the main window after the change, but before the windows of the new setup are up. */
    @Test
    void aTabDroppedAmidADisplayChangeIsInOneWindowOnly()
    {
        host = new WindowGroupHost().show();
        RecordingTablet staying = host.open(new RecordingTablet());
        RecordingTablet dragged = host.open(new RecordingTablet());
        LayoutStore layout = host.pane.getLayoutStore();
        String second = host.displayId("second");
        onFx(() -> layout.moveTabletID(second, "win1", "win2", dragged.getId()));

        onFx(() -> {
            change("second");

            /* queued behind the change and ahead of the windows it opens */
            Platform.runLater(() -> {
                host.pane.getSupport().setSourceTabPane(host.pane);
                host.pane.getSupport().setDraggedTab(dragged.getTab());
                WindowGroupHost.dropBesideTabs(host.pane);
            });
        });
        WindowGroupHost.drainFx();

        assertThat(tabs(host.pane)).containsExactly(staying.getId(), dragged.getId());
        assertThat(onFx(() -> layout.getWindowIDs(second))).containsExactly("win1");
        assertThat(onFx(() -> host.pane.windows())).containsExactly(host.pane);
    }


    @Test
    void aNewDisplaySetupTakesTheTabOrderOfTheScreen()
    {
        host = new WindowGroupHost().show();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = host.open(new RecordingTablet());
        onFx(() -> {
            host.pane.getTabs().remove(first.getTab());
            host.pane.getTabs().add(1, first.getTab());
        });

        onFx(() -> change("never seen"));
        WindowGroupHost.drainFx();

        assertThat(tabs(host.pane)).containsExactly(second.getId(), first.getId());
        assertThat(onFx(() -> host.pane.getLayoutStore().getTabletIDs(second.getDisplayId(), "win1")))
                .containsExactly(second.getId(), first.getId());
    }


    @Test
    void aChangeDuringTheStartupRestoreReachesEveryTablet()
    {
        host = new WindowGroupHost();
        String oldDisplayId = host.currentDisplayId();
        String newDisplayId = host.displayId("other");
        onFx(() -> {
            for (String id : List.of("app1", "app2", "app3")) {
                host.store.setStringProperty("tab." + id, "app-type", "chart");
                host.pane.getLayoutStore().addTabletID(oldDisplayId, "win1", id);
            }
        });
        host.prepare(new RecordingTablet() {
            @Override
            public void onInit()
            {
                change("other");
            }
        });

        host.show();
        WindowGroupHost.drainFx();

        List<String> displays = onFx(() -> host.pane.getTabs().stream()
                .map(host.pane::tabletOf)
                .filter(Objects::nonNull)
                .map(Tablet::getDisplayId)
                .toList());
        assertThat(displays).hasSize(3).containsOnly(newDisplayId);
    }


    /** The type of a saved tab is not registered in this start: nothing opens for it, and nothing is lost. */
    @Test
    void aTabletOfAnUnregisteredTypeKeepsItsConfiguration()
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        onFx(() -> {
            host.store.setStringProperty("tab.app7", "app-type", "plugin");
            host.store.setStringProperty("tab.app7", "symbol", "ES");
            host.pane.getLayoutStore().addTabletID(displayId, "win2", "app7");
        });

        host.show();
        change("other");
        WindowGroupHost.drainFx();

        assertThat(onFx(() -> host.pane.windows())).containsExactly(host.pane);
        assertThat(onFx(() -> host.pane.getLayoutStore().getTabletIDs(displayId, "win2")))
                .containsExactly("app7");
        assertThat(host.store.getStringProperty("tab.app7", "symbol", null)).isEqualTo("ES");
    }


    /** A setup counts as new as of the change, even if opening a window of the restore lists its tablets there. */
    @Test
    void aNewSetupConfirmedDuringTheStartupRestoreTakesTheTabOrderOfTheScreen()
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        onFx(() -> {
            for (String id : List.of("app1", "app2", "app3"))
                host.store.setStringProperty("tab." + id, "app-type", "chart");
            LayoutStore layout = host.pane.getLayoutStore();
            layout.addTabletID(displayId, "win1", "app1");
            layout.addTabletID(displayId, "win2", "app2");
            layout.addTabletID(displayId, "win1", "app3");
            layout.setTabletIDsForWindow(displayId, "win1", new String[]{"app3", "app1"});
        });
        host.prepare(new RecordingTablet() {
            @Override
            public void onInit()
            {
                host.changeDisplays("never seen");
            }
        });

        host.show();
        WindowGroupHost.drainFx();

        assertThat(tabs(host.pane)).containsExactly("app3", "app1", "app2");
    }


    @Test
    void tabsReorderedWhileTheConfigurationIsFrozenKeepTheirOrder()
    {
        host = new WindowGroupHost().show();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = host.open(new RecordingTablet());
        String displayId = host.currentDisplayId();
        onFx(() -> {
            host.pane.getSupport().freezeConfiguration();
            host.pane.getTabs().remove(first.getTab());
            host.pane.getTabs().add(1, first.getTab());
        });

        host.pane.getSupport().displaysBack();
        WindowGroupHost.drainFx();

        assertThat(host.pane.getSupport().isConfigurationFrozen()).isFalse();
        assertThat(onFx(() -> host.pane.getLayoutStore().getTabletIDs(displayId, "win1")))
                .containsExactly(second.getId(), first.getId());
    }


    /** A tablet asking its user in onDisplayChange runs an event loop, in which the next change arrives. */
    @Test
    void aChangeArrivingAmidACallbackTakesOver()
    {
        host = new WindowGroupHost().show();
        String third = host.displayId("third");
        host.displayId("second");
        Object dialog = new Object();
        RecordingTablet asking = host.open(new RecordingTablet() {
            private boolean asked;

            @Override
            public void onDisplayChange()
            {
                if (asked || !host.pane.getSupport().getLastDisplaySetupHash().equals("second"))
                    return;
                asked = true;
                change("third");
                Platform.runLater(() -> Platform.runLater(() -> Platform.exitNestedEventLoop(dialog, null)));
                Platform.enterNestedEventLoop(dialog);
            }
        });
        RecordingTablet other = host.open(new RecordingTablet());

        change("second");
        WindowGroupHost.drainFx();
        WindowGroupHost.drainFx();

        assertThat(asking.getDisplayId()).isEqualTo(third);
        assertThat(other.getDisplayId()).isEqualTo(third);
        assertThat(host.pane.getSupport().isConfigurationFrozen()).isFalse();
    }


    @Test
    void aTabletClosedByAnotherOnTheChangeStaysClosed()
    {
        host = new WindowGroupHost().show();
        String second = host.displayId("second");
        RecordingTablet closed = new RecordingTablet();
        host.open(new RecordingTablet() {
            @Override
            public void onDisplayChange()
            {
                if (closed.getTab() != null)
                    host.pane.closeTablet(closed);
            }
        });
        host.open(closed);

        change("second");
        WindowGroupHost.drainFx();

        assertThat(closed.calls).last().isEqualTo("onDeinit");
        assertThat(onFx(() -> host.pane.getLayoutStore().getTabletIDs(second, "win1"))).doesNotContain(closed.getId());
        assertThat(host.persistedTablets()).doesNotContain(closed.getId());
    }


    /** The primary window is shown while a change is still restoring: its windows open meanwhile and stay. */
    @Test
    void aStartupRestoreAmidADisplayChangeKeepsItsWindows()
    {
        host = new WindowGroupHost();
        String second = host.displayId("second");
        onFx(() -> {
            LayoutStore layout = host.pane.getLayoutStore();
            layout.addTabletID(second, "win1", "app1");
            host.store.setStringProperty("tab.app1", "app-type", "chart");
            for (int window = 2; window < 7; window++) {
                host.store.setStringProperty("tab.app" + window, "app-type", "chart");
                layout.addTabletID(second, "win" + window, "app" + window);
            }
        });

        change("second");
        host.show();
        WindowGroupHost.drainFx();

        assertThat(onFx(() -> host.pane.windows().size())).isEqualTo(6);
        assertThat(host.persistedTablets()).hasSize(6);
    }


    /** The user closes a window whose restore still runs: a tablet this start cannot open is not theirs to lose. */
    @Test
    void aWindowClosedAmidItsRestoreKeepsATabletOfAnUnregisteredType()
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        onFx(() -> {
            for (String id : List.of("app1", "app2", "app3")) {
                host.store.setStringProperty("tab." + id, "app-type", id.equals("app2") ? "plugin" : "chart");
                host.pane.getLayoutStore().addTabletID(displayId, "win2", id);
            }
        });
        host.prepare(new RecordingTablet() {
            @Override
            public void onInit()
            {
                Platform.runLater(() -> getTabPane().getScene().getWindow().hide());
            }
        });

        host.show();

        assertThat(host.persistedTablets()).containsExactly("app2");
    }
}
