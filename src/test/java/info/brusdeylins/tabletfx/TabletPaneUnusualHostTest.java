/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import info.brusdeylins.tabletfx.WindowGroupHost.RecordingTablet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import javafx.collections.ListChangeListener;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * What hosts and tablets do beside the usual path: closing a neighbour from a callback, replacing the skin, clearing
 * the tabs, moving the pane to another stage, ending the toolkit as soon as the window is hidden, tearing off a split.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class TabletPaneUnusualHostTest
{
    private final WindowGroupHost host = new WindowGroupHost();


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void close()
    {
        host.close();
        onFx(() -> List.copyOf(Window.getWindows()).forEach(Window::hide));
    }

    /** Takes {@code neighbour} off the tab bar when it is closed itself. */
    private static final class Greedy extends RecordingTablet
    {
        private RecordingTablet neighbour;

        @Override
        public void onDeinit(boolean closedForGood)
        {
            super.onDeinit(closedForGood);
            ((TabletPane) neighbour.getTab().getTabPane()).closeTablet(neighbour);
        }
    }


    /* As the close button of the tab does */
    private void clickClose(RecordingTablet tablet)
    {
        onFx(() -> {
            Tab tab = tablet.getTab();
            tab.getProperties().put(Tab.TAB_CLOSE_REQUEST_EVENT, new Event(tab, tab, Tab.TAB_CLOSE_REQUEST_EVENT));
            tab.getTabPane().getTabs().remove(tab);
        });
        WindowGroupHost.drainFx();
    }


    private void theTabBarSurvivesTheCloseOf(Greedy greedy, RecordingTablet neighbour)
    {
        RecordingTablet staying = host.open(new RecordingTablet());
        greedy.neighbour = neighbour;

        clickClose(greedy);
        RecordingTablet later = host.open(new RecordingTablet());

        assertThat(neighbour.calls).containsOnlyOnce("onDeinit");
        assertThat(onFx(() -> later.getTab().getTabPane())).isSameAs(host.pane);
        assertThat(host.persistedTablets())
                .containsExactly(staying.getId(), later.getId());
        clickClose(staying);
        assertThat(staying.calls).containsOnlyOnce("onDeinit");
    }


    @Test
    void aTabletMayCloseTheTabBehindItFromItsDeinit()
    {
        host.show();
        Greedy greedy = new Greedy();
        host.open(greedy);
        theTabBarSurvivesTheCloseOf(greedy, host.open(new RecordingTablet()));
    }


    @Test
    void aTabletMayCloseTheTabInFrontOfItFromItsDeinit()
    {
        host.show();
        RecordingTablet neighbour = host.open(new RecordingTablet());
        Greedy greedy = new Greedy();
        host.open(greedy);
        theTabBarSurvivesTheCloseOf(greedy, neighbour);
    }


    /** The toolkit exit the host calls right behind drops every queued task. */
    @Test
    void hidingThePrimaryWindowEndsEveryTabletAtOnce()
    {
        host.show();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = new RecordingTablet();
        host.openSecondary("win2", second);

        List<Boolean> ended = onFx(() -> {
            host.stage.hide();
            return List.of(first.calls.contains("onDeinit"), second.calls.contains("onDeinit"));
        });

        assertThat(ended).containsExactly(true, true);
        assertThat(host.persistedTablets()).hasSize(2);
    }


    @Test
    void aWindowShownAndHiddenAtOnceRestoresNothing()
    {
        String displayId = host.currentDisplayId();
        RecordingTablet persisted = new RecordingTablet();
        host.prepare(persisted);
        onFx(() -> {
            host.store.setStringProperty("tab.app1", "app-type", "chart");
            host.pane.getLayoutStore().addTabletID(displayId, "win2", "app1");
            host.stage = new Stage();
            host.stage.setScene(new Scene(host.pane));
            host.stage.show();
            host.stage.hide();
        });
        WindowGroupHost.drainFx();

        assertThat(persisted.calls).isEmpty();
        assertThat(onFx(() -> host.pane.windows())).containsExactly(host.pane);
    }


    @Test
    void closingTheStageThePaneHasLeftClosesNoTablet()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        host.openSecondary("win2", new RecordingTablet());
        List<Window> opened = new CopyOnWriteArrayList<>();
        ListChangeListener<Window> recorder = (change) -> {
            while (change.next())
                opened.addAll(change.getAddedSubList());
        };
        onFx(() -> Window.getWindows().addListener(recorder));
        Stage left = host.stage;
        onFx(() -> {
            left.getScene().setRoot(new StackPane());
            host.stage = new Stage();
            host.stage.setScene(new Scene(host.pane));
            host.stage.show();
            left.hide();
        });
        WindowGroupHost.drainFx();
        onFx(() -> Window.getWindows().removeListener(recorder));
        assertThat(tablet.calls).doesNotContain("onDeinit");
        assertThat(opened).as("no second restore").containsExactly(host.stage);

        onFx(() -> host.stage.hide());
        assertThat(tablet.calls).containsOnlyOnce("onDeinit");
    }


    private long plusTabs()
    {
        return onFx(() -> host.pane.getTabs().stream().filter((tab) -> tab.getStyleClass().contains("plus-tab"))
                .count());
    }


    @Test
    void aReplacedSkinLeavesOnePlusTab() throws InterruptedException
    {
        host.show();
        host.open(new RecordingTablet());
        List<Throwable> uncaught = new CopyOnWriteArrayList<>();
        var handler = onFx(() -> Thread.currentThread().getUncaughtExceptionHandler());
        onFx(() -> Thread.currentThread().setUncaughtExceptionHandler((thread, thrown) -> uncaught.add(thrown)));

        try {
            onFx(() -> host.pane.setSkin(new TabletPaneSkin(host.pane)));

            // past the closing animation of a tab header
            Thread.sleep(500);
        } finally {
            onFx(() -> Thread.currentThread().setUncaughtExceptionHandler(handler));
        }

        assertThat(uncaught).isEmpty();
        assertThat(plusTabs()).isEqualTo(1);
        assertThat(onFx(() -> host.pane.getTabs().getLast().getStyleClass())).contains("plus-tab");
    }


    @Test
    void thePlusTabIsBackBehindClearedTabs() throws InterruptedException
    {
        host.show();
        host.open(new RecordingTablet());

        onFx(() -> host.pane.getTabs().clear());
        for (int i = 0; i < 100 && plusTabs() == 0; i++)
            Thread.sleep(30);

        assertThat(plusTabs()).isEqualTo(1);
    }


    /** The header of a closed tab stays while it animates away: a drop counts the open tabs only. */
    @Test
    void aDropRightAfterACloseLandsBetweenTheOpenTabs() throws InterruptedException
    {
        host.show();
        RecordingTablet closed = host.open(new RecordingTablet());
        RecordingTablet second = host.open(new RecordingTablet());
        RecordingTablet third = host.open(new RecordingTablet());
        Thread.sleep(700);

        List<String> order = onFx(() -> {
            host.pane.closeTablet(closed);
            Parent headers = (Parent) host.pane.lookup(".headers-region");
            assertThat(headers.getChildrenUnmodifiable()).hasSize(4);
            Node header = headers.getChildrenUnmodifiable().stream()
                    .filter((node) -> node.getProperties().get(Tab.class) == second.getTab()).findFirst().orElseThrow();
            var left = header.localToScene(2, 2);
            host.pane.getSupport().setSourceTabPane(host.pane);
            host.pane.getSupport().setDraggedTab(third.getTab());
            ((TabletPaneSkin) host.pane.getSkin()).dropOnTabs(left.getX(), left.getY());
            return host.pane.getTabs().stream().map(host.pane::tabletOf).filter(Objects::nonNull)
                    .map(Tablet::getId).toList();
        });

        assertThat(order).containsExactly(third.getId(), second.getId());
    }


    @Test
    void aTornOffSideLayoutKeepsItsSizeAndFilesNone() throws InterruptedException
    {
        host.show();
        Region side = new Region();
        RecordingTablet tablet = host.open(new RecordingTablet() {
            @Override
            public void createUI(Tab tab)
            {
                Region content = new Region();
                content.setMinWidth(400);
                SplitPane split = new SplitPane(side, content);
                tab.setContent(split);
                SplitLayout.forDisplay(this, "x", split).side(side, SplitLayout.Side.START, 200, 450, 300).install();
            }
        });
        onFx(() -> host.stage.setWidth(1200));
        Thread.sleep(800);

        onFx(() -> {
            host.pane.getSupport().setSourceTabPane(host.pane);
            host.pane.getSupport().setDraggedTab(tablet.getTab());
            TabTearOff.tearOff(host.pane, 300, 300);
        });
        Thread.sleep(1200);

        assertThat(onFx(() -> tablet.getTab().getTabPane())).isNotSameAs(host.pane);
        assertThat(onFx(() -> side.getWidth())).isBetween(299.0, 301.0);
        assertThat(onFx(() -> tablet.getStringProperty(TabletConfig.Scope.DISPLAY, "x.h.side", null))).isNull();
        assertThat(onFx(() -> tablet.getStringProperty(TabletConfig.Scope.CLASS, "x.h.side", null))).isNull();
    }
}
