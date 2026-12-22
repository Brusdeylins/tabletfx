/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static info.brusdeylins.tabletfx.SplitLayoutHost.read;
import static info.brusdeylins.tabletfx.SplitLayoutHost.settle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import info.brusdeylins.tabletfx.TabletConfig.Scope;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;


/**
 * A {@link SplitLayout} whose tablet changes the items of the split, or their minima, behind the installation.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class SplitLayoutItemsTest
{
    private final Region first = new Region();
    private final Region second = new Region();
    private SplitLayoutHost host;
    private AbstractTablet tablet;
    private SplitPane split;
    private SplitLayout layout;


    @BeforeEach
    void open()
    {
        host = new SplitLayoutHost();
        tablet = host.open();
    }


    @AfterEach
    void close()
    {
        host.close();
    }


    private void show(double width)
    {
        split = new SplitPane(first, second);
        new Scene(split, width, 600);
        split.applyCss();
        split.resize(width, 600);
        split.layout();
    }


    private void showWithSide()
    {
        onFx(() -> {
            second.setMinWidth(400);
            show(1200);
            layout = SplitLayout.forDisplay(tablet, "s", split).side(first, SplitLayout.Side.START, 200, 450, 300)
                    .install();
        });
        settle();
    }


    private void showWithDivider()
    {
        onFx(() -> {
            show(800);
            layout = SplitLayout.forDisplay(tablet, "d", split).dividers(0.5).install();
        });
        settle();
    }


    private void drag(double position)
    {
        onFx(() -> {
            split.setDividerPosition(0, position);
            split.layout();
            layout.flushForTest();
        });
    }


    @Test
    void aCollapsedSideIsBackAtItsSize()
    {
        showWithSide();

        onFx(() -> {
            split.getItems().remove(first);
            split.resize(1000, 600);
            split.layout();
        });
        settle();
        onFx(layout::apply);
        onFx(() -> {
            split.getItems().add(0, first);
            split.layout();
        });
        settle();

        assertThat(onFx(() -> first.getWidth())).isBetween(299.0, 301.0);
        onFx(layout::flushForTest);
        assertThat(read(tablet, Scope.DISPLAY, "s.h.side")).isNull();
    }


    @Test
    void aSideTakenOutRightBehindADragIsBackAtTheDraggedSize()
    {
        showWithSide();

        onFx(() -> {
            split.setDividerPosition(0, 380.0 / 1200);
            split.layout();
        });
        double dragged = onFx(() -> first.getWidth());
        assertThat(dragged).isGreaterThan(340.0);
        onFx(() -> {
            split.getItems().remove(first);
            split.layout();
            split.getItems().addFirst(first);
        });
        settle();
        onFx(split::layout);
        settle();
        onFx(layout::flushForTest);

        assertThat(onFx(() -> first.getWidth())).isBetween(dragged - 1, dragged + 1);
        assertThat(Double.parseDouble(read(tablet, Scope.DISPLAY, "s.h.side"))).isBetween(dragged - 1, dragged + 1);
    }


    /** In a window, the pulse lays the new divider out behind the after-layout check. */
    @Test
    void aSideCollapsedInAWindowIsBackAtItsSizeAndFilesNone() throws InterruptedException
    {
        Stage stage = onFx(() -> {
            second.setMinWidth(400);
            split = new SplitPane(first, second);
            layout = SplitLayout.forDisplay(tablet, "w", split).side(first, SplitLayout.Side.START, 200, 450, 300)
                    .install();
            Stage window = new Stage();
            window.setScene(new Scene(split, 1200, 600));
            window.show();
            return window;
        });
        try {
            Thread.sleep(500);
            onFx(() -> split.getItems().remove(first));
            Thread.sleep(300);
            onFx(() -> split.getItems().addFirst(first));
            Thread.sleep(800);

            assertThat(onFx(() -> first.getWidth())).isBetween(299.0, 301.0);
            assertThat(read(tablet, Scope.DISPLAY, "w.h.side")).isNull();
        } finally {
            onFx(stage::hide);
        }
    }


    @Test
    void aNarrowingByAGrownNeighbourIsNotFiled()
    {
        showWithSide();

        onFx(() -> {
            second.setMinWidth(950);
            split.layout();
        });
        settle();
        onFx(layout::flushForTest);

        assertThat(onFx(() -> first.getWidth())).isLessThan(260.0);
        assertThat(read(tablet, Scope.DISPLAY, "s.h.side")).isNull();

        onFx(() -> second.setMinWidth(400));
        drag(250.0 / 1200);
        settle();
        drag(230.0 / 1200);
        assertThat(Double.parseDouble(read(tablet, Scope.DISPLAY, "s.h.side"))).isBetween(220.0, 231.0);
    }


    @Test
    void aDividerMovedByAGrownNeighbourIsNotFiled()
    {
        showWithDivider();

        onFx(() -> {
            second.setMinWidth(600);
            split.layout();
        });
        settle();
        onFx(layout::flushForTest);

        assertThat(onFx(() -> split.getDividerPositions()[0])).isLessThan(0.3);
        assertThat(read(tablet, Scope.DISPLAY, "d.h.0")).isNull();
    }


    @Test
    void aDragBehindReplacedItemsIsFiled()
    {
        showWithDivider();

        onFx(() -> {
            split.getItems().setAll(first, new Region());
            split.layout();
        });
        settle();
        drag(0.3);

        assertThat(Double.parseDouble(read(tablet, Scope.DISPLAY, "d.h.0"))).isBetween(0.29, 0.31);
    }


    @Test
    void aDragWhileAnItemIsTakenOutKeepsThePositionsOfAllItems()
    {
        Region third = new Region();
        onFx(() -> {
            show(800);
            split.getItems().add(third);
            split.layout();
            layout = SplitLayout.forDisplay(tablet, "d", split).install();
        });
        settle();
        onFx(() -> {
            split.setDividerPositions(0.2, 0.6);
            split.layout();
            layout.flushForTest();
        });
        String filed = read(tablet, Scope.DISPLAY, "d.h.0");
        assertThat(filed).isNotNull();

        onFx(() -> split.getItems().remove(third));
        settle();
        drag(0.5);
        assertThat(read(tablet, Scope.DISPLAY, "d.h.0")).isEqualTo(filed);

        onFx(() -> split.getItems().add(third));
        settle();
        assertThat(onFx(() -> split.getDividerPositions())).containsExactly(new double[]{0.2, 0.6}, within(0.01));
    }


    @Test
    void aSplitFilledBehindTheInstallationHasItsStoredPositions()
    {
        onFx(() -> {
            tablet.setStringProperty(Scope.DISPLAY, "d.h.0", "0.3");
            show(800);
            split.getItems().clear();
            layout = SplitLayout.forDisplay(tablet, "d", split).install();
        });
        settle();

        onFx(() -> {
            split.getItems().add(first);
            split.getItems().add(second);
        });
        settle();
        assertThat(onFx(() -> split.getDividerPositions()[0])).isBetween(0.29, 0.31);

        drag(0.6);
        assertThat(Double.parseDouble(read(tablet, Scope.DISPLAY, "d.h.0"))).isBetween(0.59, 0.61);
    }


    @Test
    void aSideResizedOutsideTheSplitIsNoDrag()
    {
        showWithSide();
        onFx(() -> split.getItems().remove(first));
        settle();

        onFx(() -> {
            first.resize(222, 600);
            layout.flushForTest();
        });

        assertThat(read(tablet, Scope.DISPLAY, "s.h.side")).isNull();
    }
}
