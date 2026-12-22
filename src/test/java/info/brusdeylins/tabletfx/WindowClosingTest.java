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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.event.EventDispatcher;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * Closing tabs and windows as the user and the toolkit do it, with real window events: what a close request the host
 * consumes leaves alone, what {@link TabletPane#prepareExit} does, and that nothing comes back to the configuration
 * once a tab or a window is closed.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class WindowClosingTest
{
    private WindowGroupHost host = new WindowGroupHost();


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


    private static Stage stageOf(TabletPane window)
    {
        return (Stage) window.getScene().getWindow();
    }


    /* What the toolkit does with a close request, for each window in one event: Cmd+Q, or X for a single one */
    private static void requestClose(Window... windows)
    {
        onFx(() -> {
            for (Window window : windows) {
                EventDispatcher dispatcher = window.getEventDispatcher();
                boolean[] accepted = {false};
                window.setEventDispatcher((event, tail) -> {
                    Event result = dispatcher.dispatchEvent(event, tail);
                    accepted[0] = result != null && !result.isConsumed();
                    return result;
                });
                window.fireEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSE_REQUEST));
                window.setEventDispatcher(dispatcher);
                if (accepted[0])
                    window.hide();
            }
        });
        WindowGroupHost.drainFx();
    }


    @Test
    void aConsumedCloseRequestClosesNoTablet()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        onFx(() -> host.stage.setOnCloseRequest(Event::consume));

        requestClose(host.stage);

        assertThat(tablet.calls).doesNotContain("onDeinit");
        assertThat(host.pane.getSupport().isExiting()).isFalse();
    }


    @Test
    void aConsumedQuitKeepsTheSecondaryWindowsOpen()
    {
        host.show();
        RecordingTablet tablet = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", tablet);
        onFx(() -> host.stage.setOnCloseRequest(Event::consume));

        requestClose(host.stage, onFx(() -> stageOf(secondary)));

        assertThat(onFx(() -> stageOf(secondary).isShowing())).isTrue();
        assertThat(tablet.calls).doesNotContain("onDeinit");
        assertThat(host.persistedTablets()).contains(tablet.getId());
    }


    @Test
    void aSecondaryWindowClosedByTheUserTakesItsTabletsAlong()
    {
        host.show();
        RecordingTablet tablet = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", tablet);

        requestClose(onFx(() -> stageOf(secondary)));

        assertThat(tablet.calls).containsOnlyOnce("onDeinit");
        assertThat(host.persistedTablets()).doesNotContain(tablet.getId());
    }


    @Test
    void aQuitClosesEveryWindowAndKeepsItsTablets()
    {
        host.show();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", second);

        requestClose(host.stage, onFx(() -> stageOf(secondary)));

        assertThat(first.calls).containsOnlyOnce("onDeinit");
        assertThat(second.calls).containsOnlyOnce("onDeinit");
        assertThat(host.persistedTablets())
                .containsExactly(first.getId(), second.getId());
    }


    /** A menu entry of the host: no window was asked to close. */
    @Test
    void prepareExitFromAMenuClosesTheTabletsAndTheSecondaryWindows()
    {
        host.show();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", second);
        Stage secondaryStage = onFx(() -> stageOf(secondary));
        List<List<String>> callsAtReport = new ArrayList<>();

        onFx(() -> host.pane.prepareExit((ready) -> {
            callsAtReport.add(List.copyOf(first.calls));
            callsAtReport.add(List.copyOf(second.calls));
        }));
        WindowGroupHost.drainFx();

        assertThat(callsAtReport).hasSize(2).allSatisfy((calls) -> assertThat(calls).containsOnlyOnce("onDeinit"));
        assertThat(onFx(secondaryStage::isShowing)).isFalse();
        assertThat(host.persistedTablets())
                .containsExactly(first.getId(), second.getId());
    }


    @Test
    void aDisplayChangeBehindTheExitReachesNoTablet()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());

        onFx(() -> {
            host.changeDisplays("other");
            host.pane.getSupport().markExiting();
        });
        WindowGroupHost.drainFx();

        assertThat(tablet.calls).containsOnlyOnce("onDisplayChange");
    }


    /** The host consumes the close request, asks the user and ends the application itself. */
    @Test
    void prepareExitClosesTheTabletsOfEveryWindowBeforeItReports()
    {
        host.show();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = new RecordingTablet();
        host.openSecondary("win2", second);
        String displayId = host.currentDisplayId();
        List<Boolean> closedAtReport = new ArrayList<>();
        onFx(() -> host.stage.setOnCloseRequest((event) -> {
            event.consume();
            host.pane.prepareExit((ready) -> closedAtReport.add(
                    first.calls.contains("onDeinit") && second.calls.contains("onDeinit")));
        }));

        requestClose(host.stage);

        assertThat(closedAtReport).containsExactly(true);
        assertThat(host.persistedTablets())
                .containsExactly(first.getId(), second.getId());
        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win1")).isNotNull();
        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win2")).isNotNull();
    }


    /* Closes a tab as its close button does: a request, then the removal unless a handler consumed it. */
    private static void closeTabOnFx(Tab tab)
    {
        Event request = new Event(tab, tab, Tab.TAB_CLOSE_REQUEST_EVENT);
        TabPane window = tab.getTabPane();
        Event.fireEvent(tab, request);
        if (!request.isConsumed())
            window.getTabs().remove(tab);
    }


    private static void closeTab(Tab tab)
    {
        onFx(() -> closeTabOnFx(tab));

        // the closing work waits for the tab list to tell its change
        WindowGroupHost.drainFx();
    }


    @Test
    void aTabWithACloseHandlerOfTheHostIsStillClosedForGood()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        List<String> asked = new ArrayList<>();
        onFx(() -> tablet.getTab().setOnCloseRequest((event) -> asked.add("host")));

        closeTab(tablet.getTab());

        assertThat(asked).containsExactly("host");
        assertThat(tablet.calls).containsOnlyOnce("onDeinit");
        assertThat(host.persistedTablets()).isEmpty();
    }


    @Test
    void aCloseRequestTheHostConsumesKeepsTheTabletEvenWhenItsTabMovesLater()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        TabletPane secondary = host.openSecondary("win2", new RecordingTablet());
        onFx(() -> tablet.getTab().setOnCloseRequest(Event::consume));

        closeTab(tablet.getTab());
        onFx(() -> {
            host.pane.getTabs().remove(tablet.getTab());
            secondary.getTabs().add(tablet.getTab());
        });

        assertThat(tablet.calls).doesNotContain("onDeinit");
        assertThat(host.persistedTablets()).contains(tablet.getId());
    }


    /** The host asks the user in a dialog, which runs an event loop of its own inside the close request. */
    @Test
    void aTabClosedBehindADialogOfTheHostIsClosedForGood()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        onFx(() -> tablet.getTab().setOnCloseRequest((event) -> {
            Object dialog = new Object();
            Platform.runLater(() -> Platform.runLater(() -> Platform.exitNestedEventLoop(dialog, null)));
            Platform.enterNestedEventLoop(dialog);
        }));

        closeTab(tablet.getTab());

        assertThat(tablet.calls).containsOnlyOnce("onDeinit");
        assertThat(host.persistedTablets()).isEmpty();
    }


    /** While the host asks about the first tab, the user closes the second one and the first one moves. */
    @Test
    void anotherTabClosedOrMovedBehindTheDialogOfTheHostKeepsItsOwnFate()
    {
        host.show();
        RecordingTablet asked = host.open(new RecordingTablet());
        RecordingTablet moved = host.open(new RecordingTablet());
        RecordingTablet other = host.open(new RecordingTablet());
        TabletPane secondary = host.openSecondary("win2", new RecordingTablet());
        onFx(() -> {
            asked.getTab().setOnCloseRequest((event) -> closeTabOnFx(other.getTab()));
            moved.getTab().setOnCloseRequest((event) -> {
                host.pane.takeOff(moved.getTab());
                secondary.getTabs().add(moved.getTab());
            });
        });

        closeTab(asked.getTab());
        closeTab(moved.getTab());

        assertThat(asked.calls).containsOnlyOnce("onDeinit");
        assertThat(other.calls).containsOnlyOnce("onDeinit");
        assertThat(moved.calls).doesNotContain("onDeinit");
        assertThat(host.persistedTablets()).contains(moved.getId())
                .doesNotContain(asked.getId(), other.getId());
    }


    @Test
    void aTabReorderedByTheHostIsStillClosedForGood()
    {
        host.show();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = host.open(new RecordingTablet());
        onFx(() -> host.pane.getTabs().setAll(second.getTab(), first.getTab()));

        closeTab(first.getTab());

        assertThat(first.calls).containsOnlyOnce("onDeinit");
        assertThat(host.persistedTablets()).containsExactly(second.getId());
    }


    /** One window that fails to close leaves the others and the report of the exit alone. */
    @Test
    void aWindowFailingToCloseStopsNeitherTheOthersNorTheExit()
    {
        host.show();
        host.open(new RecordingTablet() {
            @Override
            public void deinit(boolean closedForGood)
            {
                throw new IllegalStateException("failing deinit");
            }
        });
        RecordingTablet second = new RecordingTablet();
        host.openSecondary("win2", second);
        List<Boolean> reports = new ArrayList<>();

        onFx(() -> host.pane.prepareExit(reports::add));
        WindowGroupHost.drainFx();

        assertThat(reports).containsExactly(true);
        assertThat(second.calls).containsOnlyOnce("onDeinit");
    }


    @Test
    void aTabOpenedBeforeItsPaneHasAWindowIsClosedForGood()
    {
        RecordingTablet tablet = host.open(new RecordingTablet());
        host.show();

        closeTab(tablet.getTab());

        assertThat(tablet.calls).contains("onDeinit");
        assertThat(host.persistedTablets()).isEmpty();
    }


    @Test
    void aWriteBehindTheCloseDoesNotBringTheTabletBack()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        closeTab(tablet.getTab());

        onFx(() -> {
            tablet.setIntProperty(Scope.INSTANCE, "late", 1);
            tablet.setStringProperty(Scope.DISPLAY, "late", "1");
            tablet.setBooleanProperty(Scope.DISPLAY, "late", true);
            tablet.setTitle("late");
            tablet.setIntProperty(Scope.CLASS, "shared", 7);
        });

        assertThat(host.persistedTablets()).isEmpty();
        assertThat(host.store.toString()).doesNotContain("late");
        assertThat(onFx(() -> tablet.getIntProperty(Scope.CLASS, "shared", 0))).isEqualTo(7);
    }


    @Test
    void aWindowClosedWithItsLastTabLeavesNoPlacementBehind()
    {
        host.show();
        RecordingTablet tablet = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", tablet);

        /* the user moved the window right before */
        onFx(() -> secondary.placement().saveSoon());
        closeTab(tablet.getTab());
        host.pane.getSupport().persistence().flushPendingConfigurations(host.pane.getLayoutStore());

        assertThat(onFx(() -> host.pane.windows())).doesNotContain(secondary);
        assertThat(host.store.toString()).doesNotContain("win2");
    }


    @Test
    void theClosedPrimaryWindowHearsNoDisplayChangeAnyMore()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        String displayId = tablet.getDisplayId();

        onFx(() -> host.stage.hide());
        WindowGroupHost.drainFx();
        host.pane.getSupport().notifyDisplayChange("any", "other");
        WindowGroupHost.drainFx();

        assertThat(tablet.getDisplayId()).isEqualTo(displayId);
    }


    @Test
    void aTabletClosedFromCodeIsClosedForGoodWithoutAsking()
    {
        host.show();
        host.open(new RecordingTablet());
        RecordingTablet tablet = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", tablet);
        AtomicInteger closed = new AtomicInteger();
        onFx(() -> {
            tablet.getTab().setOnCloseRequest(Event::consume);
            tablet.getTab().setOnClosed((event) -> closed.incrementAndGet());
        });

        assertThat(onFx(() -> host.pane.closeTablet(tablet))).isTrue();
        assertThat(closed).as("told as by the close button").hasValue(1);
        assertThat(onFx(() -> host.pane.closeTablet(tablet))).as("closed already").isFalse();
        assertThat(onFx(() -> host.pane.closeTablet(null))).isFalse();

        assertThat(tablet.calls).containsOnlyOnce("onDeinit");
        assertThat(host.persistedTablets()).doesNotContain(tablet.getId());
        assertThat(onFx(() -> host.pane.windows())).doesNotContain(secondary);
    }


    /** The first tablet of a closing window takes the others along: one by closing it, one by removing its tab. */
    @Test
    void aTabletClosingOthersBehindTheCloseOfItsWindowHarmsNone()
    {
        host.show();
        RecordingTablet second = new RecordingTablet();
        RecordingTablet third = new RecordingTablet();
        TabletPane secondary = host.openSecondary("win2", new RecordingTablet() {
            @Override
            public void onDeinit(boolean closedForGood)
            {
                host.pane.closeTablet(second);
                third.getTab().getTabPane().getTabs().remove(third.getTab());
            }
        });
        host.open(secondary, second);
        host.open(secondary, third);

        requestClose(onFx(() -> stageOf(secondary)));

        assertThat(second.calls).containsOnlyOnce("onDeinit");
        assertThat(third.calls).containsOnlyOnce("onDeinit");
        assertThat(host.persistedTablets()).isEmpty();
    }


    /** The operating system has moved the window for the missing monitor; that is not where the user had it. */
    @Test
    void anExitAmidADisplayChangeKeepsTheSavedPlacement()
    {
        host.show();
        String displayId = host.currentDisplayId();
        WindowPlacement saved = new WindowPlacement(new Rectangle2D(100, 100, 700, 500), false, false);
        host.pane.getSupport().persistence().persistWindowConfigurationNow(
                new ConfigurationPersistenceManager.WindowConfiguration(displayId, "win1", saved),
                host.pane.getLayoutStore());

        onFx(() -> {
            host.pane.getSupport().freezeConfiguration();
            host.stage.setWidth(420);
            host.pane.prepareExit((ready) -> {
            });
        });
        WindowGroupHost.drainFx();

        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win1")).isEqualTo(saved);
    }


    /** A worker holds a save batch of its own: neither thread keeps the other from its batch. */
    @Test
    void aTabClosesWhileAWorkerHoldsASaveBatch() throws InterruptedException
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        Thread worker = new Thread(() -> tablet.inSaveBatch(() -> {
            held.countDown();
            try {
                closed.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        worker.start();
        assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();

        closeTab(tablet.getTab());
        assertThat(worker.isAlive()).as("closed while the worker still holds its batch").isTrue();
        closed.countDown();
        worker.join();

        assertThat(host.persistedTablets()).isEmpty();
    }


    @Test
    void anEmptiedPropertyStaysEmpty()
    {
        host.show();
        RecordingTablet tablet = host.open(new RecordingTablet());

        onFx(() -> {
            for (Scope scope : Scope.values()) {
                tablet.setStringProperty(scope, "filter", "abc");
                tablet.setStringProperty(scope, "filter", "");
                assertThat(tablet.getStringProperty(scope, "filter", "default")).as("%s", scope).isEmpty();
            }
        });
    }


    /** Listed in both windows by a damaged configuration, the only tablet of the second one is up already. */
    @Test
    void aRestoredWindowThatGetsNoTabletDoesNotStayOpen()
    {
        host.close();
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        host.store.setStringProperty("tab", "app-ids", "app1");
        host.store.setStringProperty("tab", "set-ids", displayId);
        host.store.setStringProperty("tab." + displayId, "win-ids", "win1,win2");
        host.store.setStringProperty("tab." + displayId + ".win1", "app-ids", "app1");
        host.store.setStringProperty("tab." + displayId + ".win2", "app-ids", "app1");
        host.store.setStringProperty("tab.app1", "app-type", "chart");

        host.show();

        assertThat(onFx(() -> host.pane.windows())).containsExactly(host.pane);
        assertThat(host.persistedTablets()).containsExactly("app1");
    }


    @Test
    void twoWindowGroupsInOneStageAreBothClosed()
    {
        WindowGroupHost other = new WindowGroupHost();
        onFx(() -> {
            host.stage = new Stage();
            host.stage.setScene(new Scene(new SplitPane(host.pane, other.pane)));
            host.stage.show();
        });
        WindowGroupHost.drainFx();
        RecordingTablet first = host.open(new RecordingTablet());
        RecordingTablet second = other.open(new RecordingTablet());

        onFx(() -> host.stage.hide());
        WindowGroupHost.drainFx();

        assertThat(first.calls).containsOnlyOnce("onDeinit");
        assertThat(second.calls).containsOnlyOnce("onDeinit");
    }
}
