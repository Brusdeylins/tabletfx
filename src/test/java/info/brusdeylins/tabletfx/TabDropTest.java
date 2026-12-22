/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import info.brusdeylins.tabletfx.WindowGroupHost.RecordingTablet;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javafx.geometry.Bounds;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Tab;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A dragged tab dropped on a tab bar, of its own window or of another one: where it lands, on screen and in the
 * configuration, and what becomes of the window it left. The drop starts behind the drag events, which only the
 * toolkit can create.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class TabDropTest
{
    private final WindowGroupHost host = new WindowGroupHost();
    private RecordingTablet first;
    private RecordingTablet second;
    private RecordingTablet other;
    private TabletPane secondary;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    /** The primary window with two tablets, a secondary one with a single tablet. */
    @BeforeEach
    void showWindows()
    {
        host.show();
        first = host.open(new RecordingTablet());
        second = host.open(new RecordingTablet());
        other = new RecordingTablet();
        secondary = host.openSecondary("win2", other);
        WindowGroupHost.drainFx();
    }


    @AfterEach
    void closeWindows()
    {
        host.close();
    }


    /* Drops {@code tablet} on the header at {@code index} of {@code target}, on its left or its right half */
    private void dropOnHeader(RecordingTablet tablet, TabletPane source, TabletPane target, int index, double part)
    {
        awaitOpenedTabs(target);
        drag(tablet, source, () -> {
            Bounds bounds = header(target, index);
            skin(target).dropOnTabs(bounds.getMinX() + part * bounds.getWidth(), bounds.getCenterY());
        });
    }


    /* The headers of new tabs grow in an animation: waits until none has changed its width for a while */
    private static void awaitOpenedTabs(TabletPane window)
    {
        List<Double> widths = List.of();
        for (int sample = 0; sample < 50; sample++) {
            List<Double> before = widths;
            widths = onFx(() -> ((Parent) window.lookup(".headers-region")).getChildrenUnmodifiable().stream()
                    .map((header) -> header.getLayoutBounds().getWidth()).toList());
            if (widths.equals(before) && widths.stream().allMatch((width) -> width > 0))
                return;
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
        }
        throw new AssertionError("The tab headers did not come to rest: " + widths);
    }


    private void drag(RecordingTablet tablet, TabletPane source, Runnable drop)
    {
        onFx(() -> {
            host.pane.getSupport().setSourceTabPane(source);
            host.pane.getSupport().setDraggedTab(tablet.getTab());
            drop.run();
        });
        WindowGroupHost.drainFx();
    }


    private static TabletPaneSkin skin(TabletPane window)
    {
        return (TabletPaneSkin) window.getSkin();
    }


    /* The window shows exactly these tablets, and a restart would restore them in this order */
    private void assertTablets(TabletPane window, RecordingTablet... tablets)
    {
        List<String> ids = Arrays.stream(tablets).map(RecordingTablet::getId).toList();
        assertThat(onFx(() -> window.getTabs().stream().map(window::tabletOf).filter(Objects::nonNull)
                .map(Tablet::getId).toList())).as("tabs").isEqualTo(ids);
        String displayId = host.currentDisplayId();
        assertThat(onFx(() -> host.pane.getLayoutStore().getTabletIDs(displayId, window.getWindowId())))
                .as("configuration").containsExactlyElementsOf(ids);
    }


    @Test
    void aTabDroppedOnTheLeftHalfOfATabOfAnotherWindowLandsInFrontOfIt()
    {
        dropOnHeader(other, secondary, host.pane, 1, 0.25);

        assertTablets(host.pane, first, other, second);
        assertThat(other.getWindowId()).isEqualTo("win1");
        assertThat(other.getTabPane()).isSameAs(host.pane);
        assertThat(onFx(() -> host.pane.getSelectionModel().getSelectedItem())).isSameAs(other.getTab());
    }


    @Test
    void aTabDroppedOnTheRightHalfOfATabOfAnotherWindowLandsBehindIt()
    {
        dropOnHeader(other, secondary, host.pane, 1, 0.75);

        assertTablets(host.pane, first, second, other);
    }


    @Test
    void aTabDroppedBesideTheTabsOfAnotherWindowBecomesTheLast()
    {
        drag(first, host.pane, () -> WindowGroupHost.dropBesideTabs(secondary));

        assertTablets(secondary, other, first);
        assertTablets(host.pane, second);
    }


    @Test
    void aWindowLeftByItsLastTabClosesAndKeepsTheTablet()
    {
        dropOnHeader(other, secondary, host.pane, 0, 0.25);

        assertTablets(host.pane, other, first, second);
        assertThat(onFx(() -> host.pane.windows())).containsExactly(host.pane);
        assertThat(other.calls).doesNotContain("onDeinit");
        assertThat(host.store.toString()).doesNotContain("win2");
    }


    @Test
    void aTabMovesWithinItsWindow()
    {
        dropOnHeader(first, host.pane, host.pane, 1, 0.75);
        assertTablets(host.pane, second, first);

        dropOnHeader(first, host.pane, host.pane, 0, 0.25);
        assertTablets(host.pane, first, second);
    }


    @Test
    void aTabDroppedBesideItselfStays()
    {
        dropOnHeader(first, host.pane, host.pane, 0, 0.25);
        dropOnHeader(first, host.pane, host.pane, 0, 0.75);
        dropOnHeader(first, host.pane, host.pane, 1, 0.25);

        assertTablets(host.pane, first, second);
    }


    /** On the plus tab's header as well as beside the tabs: its window does not close under it. */
    @Test
    void theOnlyTabOfAWindowDroppedOnItsOwnTabBarStays()
    {
        dropOnHeader(other, secondary, secondary, 1, 0.75);
        drag(other, secondary, () -> WindowGroupHost.dropBesideTabs(secondary));

        assertThat(onFx(() -> secondary.getScene().getWindow().isShowing())).isTrue();
        assertTablets(secondary, other);
        assertThat(onFx(() -> host.pane.windows())).contains(secondary);
    }


    /** The header of a tab that left stays for a moment while it animates away: it is no place to drop on. */
    @Test
    void aTabDroppedRightAfterAnotherOneLeftLandsWhereItIsDropped()
    {
        awaitOpenedTabs(host.pane);
        onFx(() -> {
            host.pane.getSupport().setSourceTabPane(host.pane);
            host.pane.getSupport().setDraggedTab(first.getTab());
            WindowGroupHost.dropBesideTabs(secondary);

            List<Node> headers = ((Parent) host.pane.lookup(".headers-region")).getChildrenUnmodifiable();
            assertThat(headers.getFirst().getProperties().get(Tab.class)).as("still there").isSameAs(first.getTab());
            Bounds bounds = header(host.pane, 1);
            host.pane.getSupport().setSourceTabPane(secondary);
            host.pane.getSupport().setDraggedTab(other.getTab());
            skin(host.pane).dropOnTabs(bounds.getMinX() + 0.25 * bounds.getWidth(), bounds.getCenterY());
        });
        WindowGroupHost.drainFx();

        assertTablets(host.pane, other, second);
        assertTablets(secondary, first);
    }


    /** Closed by its own tablet, for example, while the user still drags it. */
    @Test
    void aTabClosedWhileItIsDraggedDoesNotComeBack()
    {
        onFx(() -> host.pane.getTabs().remove(first.getTab()));

        drag(first, host.pane, () -> WindowGroupHost.dropBesideTabs(secondary));
        drag(first, host.pane, () -> TabTearOff.tearOff(host.pane, 300, 300));

        assertThat(onFx(() -> first.getTab().getTabPane())).isNull();
        assertThat(onFx(() -> host.pane.windows())).containsExactly(host.pane, secondary);
    }


    /** A monitor change moved the tab into another window while the user dragged it. */
    @Test
    void aTabMovedWhileItIsDraggedIsInOneWindowOnly()
    {
        drag(first, host.pane, () -> WindowGroupHost.dropBesideTabs(secondary));

        drag(first, host.pane, () -> WindowGroupHost.dropBesideTabs(secondary));

        assertTablets(secondary, other, first);
        assertTablets(host.pane, second);
    }


    /** At the bottom and on the left, the tab bar runs from its far end in its own coordinates. */
    @ParameterizedTest
    @EnumSource(Side.class)
    void aTabLandsWhereItIsDroppedOnEverySideOfTheWindow(Side side)
    {
        onFx(() -> {
            host.pane.setSide(side);
            host.pane.layout();
        });
        awaitOpenedTabs(host.pane);
        drag(other, secondary, () -> {
            Bounds tab = header(host.pane, 0);
            Bounds next = header(host.pane, 1);

            // a little towards the second tab, whichever way the bar runs
            skin(host.pane).dropOnTabs(tab.getCenterX() + 0.2 * (next.getCenterX() - tab.getCenterX()),
                    tab.getCenterY() + 0.2 * (next.getCenterY() - tab.getCenterY()));
        });

        assertTablets(host.pane, first, other, second);
    }


    private static Bounds header(TabletPane window, int index)
    {
        Node header = ((Parent) window.lookup(".headers-region")).getChildrenUnmodifiable().get(index);
        return header.localToScene(header.getLayoutBounds());
    }


    @Test
    void theStyleTheHostGaveATabSurvivesADrag()
    {
        String style = "-fx-background-color: red";
        onFx(() -> second.getTab().setStyle(style));

        dropOnHeader(first, host.pane, host.pane, 0, 0.25);

        assertThat(onFx(() -> ((Parent) host.pane.lookup(".headers-region")).getChildrenUnmodifiable().get(1)
                .getStyle())).isEqualTo(style);
    }
}
