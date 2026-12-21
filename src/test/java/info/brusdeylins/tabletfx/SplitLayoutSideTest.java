/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static info.brusdeylins.tabletfx.SplitLayoutHost.read;
import static info.brusdeylins.tabletfx.SplitLayoutHost.settle;
import static info.brusdeylins.tabletfx.SplitLayoutHost.sleep;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import info.brusdeylins.tabletfx.TabletConfig.Scope;
import java.util.concurrent.TimeUnit;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link SplitLayout} with a side, fixed side by side, on a laid-out {@link SplitPane} — the Help values: the side
 * starts at its default or stored width clamped to 200..450, a drag is filed clamped, and a window resize keeps the
 * side's pixel width — narrower only while the reading area would drop below 400 px — without filing anything. A
 * drag is filed once, in DISPLAY and CLASS in one batch; display setups and windows keep their own widths, and a
 * new tab starts with its type's last drag.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class SplitLayoutSideTest
{

    /** The pixel width the side keeps — the layout snaps to whole pixels. */
    private static final double PIXEL = 0.5;

    /** The reading area's minimum width. */
    private static final double READING_MIN = 400.0;

    private static final String KEY = "help.sidebar.h.side";

    private SplitLayoutHost host;
    private AbstractTablet app;
    private SplitPane split;
    private Region side;
    private SplitLayout layout;


    @BeforeEach
    void open()
    {
        host = new SplitLayoutHost();
    }


    @AfterEach
    void close()
    {
        host.close();
    }


    /* A fresh tablet with a laid-out split of 1200 px (side | reading area of at least 400 px), kept by a layout. */
    private void keep(int stored)
    {
        app = host.open();
        onFx(() -> {
            if (stored > 0)
                app.setStringProperty(Scope.DISPLAY, KEY, Integer.toString(stored));
            install();
        });
        settle();
    }


    /* Lays out a fresh split on the current tablet and installs the Help layout on it — FX thread. */
    private void install()
    {
        side = new Region();
        Region content = new Region();
        content.setMinWidth(READING_MIN);
        split = new SplitPane(side, content);
        new Scene(split, 1200, 600);
        split.applyCss();
        resize(1200);
        layout = SplitLayout.forDisplay(app, "help.sidebar", split).side(side, SplitLayout.Side.START, 200, 450, 300)
                .install();
    }


    /* The window resizes the split — FX thread. */
    private void resize(double width)
    {
        split.resize(width, 600);
        split.layout();
    }


    /* The user's drag, in divider terms: the side's right edge to px — FX thread. */
    private void drag(double px)
    {
        split.setDividerPosition(0, px / split.getWidth());
        split.layout();
    }


    private double sideWidth()
    {
        return onFx(() -> side.getWidth());
    }


    private Integer filed()
    {
        String value = read(app, Scope.DISPLAY, KEY);
        return value == null ? null : Integer.valueOf(value);
    }


    /* The side width at which the reading area keeps exactly its minimum, divider read as the production does. */
    private double narrowedSide()
    {
        return onFx(() -> {
            Insets insets = split.getInsets();
            double dividerWidth = 0.0;
            for (Node child : split.getChildrenUnmodifiable())
                if (child.getStyleClass().contains("split-pane-divider") && child instanceof Region divider)
                    dividerWidth = divider.prefWidth(-1);
            return split.getWidth() - insets.getLeft() - insets.getRight() - dividerWidth - READING_MIN;
        });
    }


    /* Waits until the quiet period filed a width, at most 10 s. */
    private void awaitWrite()
    {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (filed() == null && System.nanoTime() < deadline)
            sleep(50);
    }


    @Test
    void withoutAStoredWidthTheSideStartsAt300_andNothingIsFiled()
    {
        keep(0);

        assertThat(sideWidth()).isCloseTo(300.0, within(PIXEL));
        onFx(() -> layout.flushForTest());
        assertThat(filed()).as("the default is no user drag").isNull();
    }


    @Test
    void aDragIsClampedTo450And200_andFiled()
    {
        keep(0);

        onFx(() -> {
            drag(500);
            layout.flushForTest();
        });
        assertThat(sideWidth()).isCloseTo(450.0, within(PIXEL));
        assertThat(filed()).isEqualTo(450);

        onFx(() -> {
            drag(100);
            layout.flushForTest();
        });
        assertThat(sideWidth()).isCloseTo(200.0, within(PIXEL));
        assertThat(filed()).isEqualTo(200);
    }


    @Test
    void aDragIsFiledOnceAfterTheQuietPeriod_inDisplayAndClass_inOneBatch()
    {
        keep(0);
        host.clearBatches();

        onFx(() -> drag(380));
        awaitWrite();
        sleep(800); // longer than the quiet period: a second save would have filed by now

        assertThat(filed()).isEqualTo((int) Math.round(sideWidth())).isBetween(370, 380);
        assertThat(read(app, Scope.CLASS, KEY)).isEqualTo(Integer.toString(filed()));
        assertThat(read(app, Scope.INSTANCE, KEY)).isNull();
        assertThat(host.batches()).as("both scopes, one batch").isEqualTo(1);
    }


    /* A fresh tab's gesture away from its default and back: the size in effect, never the tab's own — no write. */
    @Test
    void aGestureEndingAtTheDefaultWidthWritesNothing()
    {
        keep(0);
        host.clearBatches();

        double back = onFx(() -> {
            double start = split.getDividerPositions()[0];
            drag(350);
            split.setDividerPosition(0, start);
            split.layout();
            return side.getWidth();
        });
        assertThat(back).as("back at the default").isCloseTo(300.0, within(PIXEL));
        onFx(() -> layout.flushForTest());

        assertThat(host.batches()).isZero();
        assertThat(filed()).isNull();
        assertThat(read(app, Scope.CLASS, KEY)).isNull();
    }


    @Test
    void aWindowResizeKeepsTheSideWidth_andFilesNothing()
    {
        keep(0);

        for (double width : new double[]{2000, 900}) {
            onFx(() -> resize(width));
            settle();
            assertThat(sideWidth()).as("split %s px", width).isCloseTo(300.0, within(PIXEL));
        }
        sleep(800); // longer than the quiet period: a started save would have filed by now
        onFx(() -> layout.flushForTest());
        assertThat(filed()).isNull();
    }


    @Test
    void whereTheReadingAreaWouldDropBelow400TheSideNarrowsFirst_andReturnsOnceThereIsRoom()
    {
        keep(0);

        onFx(() -> resize(650));
        settle();
        assertThat(sideWidth()).as("the reading area keeps exactly its minimum").isCloseTo(narrowedSide(),
                within(PIXEL));

        onFx(() -> resize(500));
        settle();
        assertThat(sideWidth()).as("not below its own minimum").isCloseTo(200.0, within(PIXEL));

        onFx(() -> resize(1200));
        settle();
        assertThat(sideWidth()).isCloseTo(300.0, within(PIXEL));
        sleep(800);
        assertThat(filed()).as("neither the narrowing nor the return is a drag").isNull();
    }


    /* A window shrinking inside the quiet period: the drag is filed as dragged, then the side narrows. */
    @Test
    void aResizeDuringTheQuietPeriodFilesTheDraggedWidth_andNarrowsOnceFiled()
    {
        keep(0);

        int dragged = (int) Math.round(onFx(() -> {
            drag(380);
            return side.getWidth();
        }));
        onFx(() -> resize(650));
        settle();
        awaitWrite();
        settle();

        assertThat(filed()).isEqualTo(dragged);
        assertThat(sideWidth()).as("the reading area keeps its minimum after the save").isCloseTo(narrowedSide(),
                within(PIXEL));
    }


    /* The same below the split's total minimum: the side drops to its own minimum, the drag stays filed. */
    @Test
    void aResizeBelowTheTotalMinimumDuringTheQuietPeriodNarrowsTheSideTo200_andFilesTheDraggedWidth()
    {
        keep(0);

        int dragged = (int) Math.round(onFx(() -> {
            drag(380);
            return side.getWidth();
        }));
        onFx(() -> resize(500));
        settle();
        awaitWrite();
        settle();

        assertThat(filed()).isEqualTo(dragged);
        assertThat(sideWidth()).as("not below its own minimum").isCloseTo(200.0, within(PIXEL));
        onFx(() -> resize(1200));
        settle();
        assertThat(sideWidth()).as("the drag returns once there is room").isCloseTo(dragged, within(1.0));
    }


    @Test
    void aStoredWidthIsRestored_andOneOutside200To450IsClamped()
    {
        keep(380);
        assertThat(sideWidth()).isCloseTo(380.0, within(PIXEL));

        keep(999);
        assertThat(sideWidth()).isCloseTo(450.0, within(PIXEL));

        keep(100);
        assertThat(sideWidth()).isCloseTo(200.0, within(PIXEL));
        assertThat(read(app, Scope.CLASS, KEY)).as("a clamp on load is no drag").isNull();
    }


    @Test
    void applyAfterADisplayChangeRestoresThatDisplaysWidth_andFilesNothing()
    {
        keep(0);

        onFx(() -> {
            app.setStringProperty(Scope.DISPLAY, KEY, "410"); // what the OTHER display had filed
            layout.apply(); // onDisplayChange
        });

        assertThat(sideWidth()).isCloseTo(410.0, within(PIXEL));
        sleep(800);
        onFx(() -> layout.flushForTest());
        assertThat(read(app, Scope.CLASS, KEY)).as("a restore is no drag").isNull();
    }


    /* A display change inside the quiet period: the old display's drag is never filed under the new one. */
    @Test
    void applyDropsADragStillInItsQuietPeriod()
    {
        keep(0);

        onFx(() -> {
            drag(380);
            app.setStringProperty(Scope.DISPLAY, KEY, "410"); // what the OTHER display had filed
            layout.apply(); // onDisplayChange
        });
        sleep(800);
        settle();

        assertThat(filed()).isEqualTo(410);
        assertThat(read(app, Scope.CLASS, KEY)).isNull();
        assertThat(sideWidth()).isCloseTo(410.0, within(PIXEL));
    }


    /* Display setups A and B, windows 1 and 2: each keeps its own drag, the latest drag starts an empty one. */
    @Test
    void twoDisplaySetupsAndTwoWindowsKeepTheirOwnWidths()
    {
        keep(0);
        String display = onFx(() -> app.getDisplayId());
        String window = onFx(() -> app.getWindowId());
        int onA = dragTo(380);

        onFx(() -> {
            app.setDisplayAndWindowId("setb", window);
            layout.apply();
        });
        assertThat(sideWidth()).as("display B starts with the type's last drag").isCloseTo(onA, within(PIXEL));
        int onB = dragTo(250);

        onFx(() -> {
            app.setDisplayAndWindowId(display, "window2");
            layout.apply();
        });
        assertThat(sideWidth()).as("window 2 starts with the type's last drag").isCloseTo(onB, within(PIXEL));
        dragTo(420);

        onFx(() -> {
            app.setDisplayAndWindowId(display, window);
            layout.apply();
        });
        assertThat(sideWidth()).as("display A, window 1").isCloseTo(onA, within(PIXEL));
        onFx(() -> {
            app.setDisplayAndWindowId("setb", window);
            layout.apply();
        });
        assertThat(sideWidth()).as("display B, window 1").isCloseTo(onB, within(PIXEL));
    }


    /* A drag on the current tablet, filed right away; answers the filed width. */
    private int dragTo(double px)
    {
        settle();
        onFx(() -> {
            drag(px);
            layout.flushForTest();
        });
        return filed();
    }


    @Test
    void aNewTabWithoutItsOwnWidthStartsWithItsTypesLastDrag_withoutEitherWith300()
    {
        keep(0);
        assertThat(sideWidth()).isCloseTo(300.0, within(PIXEL));
        onFx(() -> app.setStringProperty(Scope.CLASS, KEY, "380")); // the type's last drag

        keep(0);

        assertThat(filed()).as("the new tab has no width of its own").isNull();
        assertThat(sideWidth()).isCloseTo(380.0, within(PIXEL));
    }


    @Test
    void installRejectsAnInvalidConfiguration()
    {
        AbstractTablet tablet = host.open();
        onFx(() -> {
            Region a = new Region();
            Region b = new Region();
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(b, new Region()))
                    .side(a, SplitLayout.Side.START, 200, 450, 300).install()).as("side not an item")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one of exactly two");
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a))
                    .side(a, SplitLayout.Side.START, 200, 450, 300).install()).as("one item")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one of exactly two");
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a, b, new Region()))
                    .side(a, SplitLayout.Side.START, 200, 450, 300).install()).as("three items")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one of exactly two");
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a, b))
                    .side(a, SplitLayout.Side.START, 0, 450, 300).install()).as("min 0")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("got 0..450");
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a, b))
                    .side(a, SplitLayout.Side.START, 500, 450, 300).install()).as("min above max")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("got 500..450");
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a, b))
                    .side(a, SplitLayout.Side.START, 200, 450, 300).stackedSide(300, 100, 200).install())
                    .as("stacked min above max").isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("got 300..100");
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a, b))
                    .stackedSide(100, 300, 200).install()).as("stacked bounds without a side")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("stacked bounds need a side");
            assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a, b)).dividers(0.3)
                    .side(a, SplitLayout.Side.START, 200, 450, 300).install()).as("divider defaults with a side")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("divider defaults");
            for (double threshold : new double[]{Double.NaN, -1.0, 0.0, Double.POSITIVE_INFINITY})
                assertThatThrownBy(() -> SplitLayout.forDisplay(tablet, "k", new SplitPane(a, b))
                        .stackBelowAspect(threshold).install()).as("threshold %s", threshold)
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("positive, finite threshold, got " + threshold);
        });
    }


    @Test
    void theSideMovesToItsPosition()
    {
        AbstractTablet tablet = host.open();
        onFx(() -> {
            Region a = new Region();
            Region b = new Region();
            SplitPane pane = new SplitPane(a, b);
            SplitLayout.forDisplay(tablet, "k", pane).side(a, SplitLayout.Side.END, 200, 450, 300).install();
            assertThat(pane.getItems()).containsExactly(b, a);
        });
    }
}
