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
import static org.assertj.core.api.Assertions.within;

import info.brusdeylins.tabletfx.TabletConfig.Scope;
import java.util.function.UnaryOperator;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link SplitLayout} choosing the orientation by the split's own shape:
 * {@code stackBelowAspect(1.2)} with a hysteresis of ±5 % (side by side down to 1.14, stacked up to 1.26, by hand),
 * stacked as well where the minima do not fit side by side (Help: tree 200 + divider + reading area 400 > 550). Each
 * orientation keeps its own drag, bounds follow the axis, and neither a switch nor {@code apply()} writes anything.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class SplitLayoutOrientationTest
{

    private static final double PIXEL = 0.5;

    private SplitLayoutHost host;
    private AbstractTablet tablet;
    private SplitPane split;
    private Region side;
    private Region content;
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


    /* A laid-out side | content split of the given size, kept by the layout the builder configures. */
    private void install(double width, double height, double contentMin, SplitLayout.Side position,
            UnaryOperator<SplitLayout.Builder> configure)
    {
        onFx(() -> {
            side = new Region();
            content = new Region();
            content.setMinWidth(contentMin);
            split = new SplitPane(side, content);
            new Scene(split, width, height);
            split.applyCss();
            split.resize(width, height);
            split.layout();
            layout = configure.apply(SplitLayout.forDisplay(tablet, "help.sidebar", split)
                    .side(side, position, 200, 450, 300)).install();
        });
        settle();
    }


    /* The window resizes the split; the layout decides behind its after-layout checks. */
    private void resize(double width, double height)
    {
        onFx(() -> {
            split.resize(width, height);
            split.layout();
        });
        settle();
    }


    private Orientation orientation()
    {
        return onFx(() -> split.getOrientation());
    }


    private double sideSize()
    {
        return onFx(() -> split.getOrientation() == Orientation.HORIZONTAL ? side.getWidth() : side.getHeight());
    }


    /* True where the side lies right of resp. below the content. */
    private boolean sideAtEnd()
    {
        return onFx(() -> split.getOrientation() == Orientation.HORIZONTAL
                ? side.localToScene(0, 0).getX() > content.localToScene(0, 0).getX()
                : side.localToScene(0, 0).getY() > content.localToScene(0, 0).getY());
    }


    /* The user's drag of the END side to px along the split's axis, filed right away; answers the side size. */
    private double dragEndSide(double px)
    {
        return onFx(() -> {
            double length = split.getOrientation() == Orientation.HORIZONTAL ? split.getWidth() : split.getHeight();
            split.setDividerPosition(0, (length - px) / length);
            split.layout();
            layout.flushForTest();
            return split.getOrientation() == Orientation.HORIZONTAL ? side.getWidth() : side.getHeight();
        });
    }


    @Test
    void sideBySideAt1600x600_stackedAt600x900_andTheDraggedWidthReturns()
    {
        install(1600, 600, 0, SplitLayout.Side.END, (b) -> b.stackBelowAspect(1.2));

        assertThat(orientation()).isEqualTo(Orientation.HORIZONTAL);
        assertThat(sideAtEnd()).as("side right").isTrue();
        double dragged = dragEndSide(380);
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.h.side")).isEqualTo(Long.toString(Math.round(dragged)));

        resize(600, 900);
        assertThat(orientation()).isEqualTo(Orientation.VERTICAL);
        assertThat(sideAtEnd()).as("side below").isTrue();
        assertThat(sideSize()).as("stacked default").isCloseTo(300.0, within(PIXEL));

        resize(1600, 600);
        assertThat(orientation()).isEqualTo(Orientation.HORIZONTAL);
        assertThat(sideSize()).as("the dragged width returns").isCloseTo(dragged, within(1.0));
    }


    /* A switch inside the quiet period: the drag was made side by side and is filed there, never under stacked. */
    @Test
    void aSwitchDuringTheQuietPeriodFilesTheDragUnderTheOldOrientation()
    {
        install(1600, 600, 0, SplitLayout.Side.END, (b) -> b.stackBelowAspect(1.2));

        long dragged = Math.round(onFx(() -> {
            split.setDividerPosition(0, (1600.0 - 380) / 1600);
            split.layout();
            double px = side.getWidth();
            split.resize(600, 900); // the window, at once: no flush, the save still waits
            split.layout();
            return px;
        }));
        settle();
        sleep(800); // longer than the quiet period: a save left running would have filed by now
        settle();

        assertThat(orientation()).isEqualTo(Orientation.VERTICAL);
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.h.side")).isEqualTo(Long.toString(dragged));
        assertThat(read(tablet, Scope.CLASS, "help.sidebar.h.side")).isEqualTo(Long.toString(dragged));
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.v.side")).as("stacked untouched").isNull();
        assertThat(read(tablet, Scope.CLASS, "help.sidebar.v.side")).as("stacked untouched").isNull();
    }


    /* The first decision takes the bare threshold: 1.17 < 1.2 stacks, although a later one keeps down to 1.14. */
    @Test
    void theFirstDecisionTakesTheBareThreshold()
    {
        install(1404, 1200, 0, SplitLayout.Side.END, (b) -> b.stackBelowAspect(1.2));

        assertThat(orientation()).as("1.17 at install").isEqualTo(Orientation.VERTICAL);
    }


    /* Help's order: installed on a split without a size and without a skin; the first size decides. */
    @Test
    void installedUnsizedTheFirstSizeDecides()
    {
        onFx(() -> {
            side = new Region();
            content = new Region();
            split = new SplitPane(side, content);
            layout = SplitLayout.forDisplay(tablet, "help.sidebar", split)
                    .side(side, SplitLayout.Side.END, 200, 450, 300).stackBelowAspect(1.2).install();
            new Scene(split, 600, 900);
            split.applyCss();
        });
        resize(600, 900);
        assertThat(orientation()).isEqualTo(Orientation.VERTICAL);
        assertThat(sideSize()).isCloseTo(300.0, within(PIXEL));

        resize(1600, 600);
        assertThat(orientation()).isEqualTo(Orientation.HORIZONTAL);
        assertThat(sideSize()).isCloseTo(300.0, within(PIXEL));
    }


    @Test
    void theOrientationKeepsWithinFivePercentOfTheThreshold()
    {
        install(1600, 600, 0, SplitLayout.Side.END, (b) -> b.stackBelowAspect(1.2));

        resize(1380, 1200); // 1.15 >= 1.14
        assertThat(orientation()).as("side by side at 1.15").isEqualTo(Orientation.HORIZONTAL);
        resize(1000, 1000); // 1.0 < 1.14
        assertThat(orientation()).isEqualTo(Orientation.VERTICAL);
        resize(1500, 1200); // 1.25 < 1.26
        assertThat(orientation()).as("stacked at 1.25").isEqualTo(Orientation.VERTICAL);
        resize(1600, 1200); // 1.33 >= 1.26
        assertThat(orientation()).isEqualTo(Orientation.HORIZONTAL);
    }


    @Test
    void withoutAThresholdTheArrangementStaysAtEverySize()
    {
        install(1600, 600, 0, SplitLayout.Side.END, UnaryOperator.identity());

        for (double[] size : new double[][]{{600, 900}, {700, 1400}, {1600, 600}}) {
            resize(size[0], size[1]);
            assertThat(orientation()).as("%s x %s", size[0], size[1]).isEqualTo(Orientation.HORIZONTAL);
            assertThat(sideAtEnd()).as("side right").isTrue();
        }
    }


    @Test
    void aStackedSplitWithoutAThresholdStaysStacked()
    {
        onFx(() -> {
            split = new SplitPane(new Region(), new Region());
            split.setOrientation(Orientation.VERTICAL);
            new Scene(split, 600, 900);
            split.applyCss();
            split.layout();
            SplitLayout.forDisplay(tablet, "widget.split", split).install();
            split.resize(2000, 400);
            split.layout();
        });
        settle();

        assertThat(orientation()).isEqualTo(Orientation.VERTICAL);
    }


    /* Help: tree min 200 + divider + reading area 400 > 550 although 550/300 = 1.83 is above the threshold. */
    @Test
    void whereTheMinimaDoNotFitSideBySideTheSplitStacks()
    {
        install(900, 300, 400, SplitLayout.Side.START, (b) -> b.stackBelowAspect(1.2));
        assertThat(orientation()).as("900 x 300").isEqualTo(Orientation.HORIZONTAL);

        resize(550, 300);
        assertThat(orientation()).as("550 x 300").isEqualTo(Orientation.VERTICAL);
        assertThat(sideAtEnd()).as("tree on top").isFalse();

        resize(900, 300);
        assertThat(orientation()).as("900 x 300 again").isEqualTo(Orientation.HORIZONTAL);
    }


    /*
     * Help as built: the split, installed before it has a size, is the center of a BorderPane, and the window sizes
     * the root — a split that floored its width at the minima side by side would never see 550 px.
     */
    @Test
    void helpInABorderPaneStacksAt550x300_andUnstacksAt900x300()
    {
        BorderPane root = onFx(() -> {
            side = new Region();
            content = new Region();
            content.setMinWidth(400);
            split = new SplitPane(side, content);
            layout = SplitLayout.forDisplay(tablet, "help.sidebar", split)
                    .side(side, SplitLayout.Side.START, 200, 450, 300).stackBelowAspect(1.2).install();
            BorderPane pane = new BorderPane(split);
            new Scene(pane, 550, 300);
            pane.applyCss();
            pane.resize(550, 300);
            pane.layout();
            return pane;
        });
        settle();
        assertThat(onFx(() -> split.getWidth())).as("the window's width, not the minima's").isCloseTo(550.0,
                within(PIXEL));
        assertThat(orientation()).as("550 x 300 at install").isEqualTo(Orientation.VERTICAL);

        for (double width : new double[]{900, 550, 900}) {
            onFx(() -> {
                root.resize(width, 300);
                root.layout();
            });
            settle();
            assertThat(onFx(() -> split.getWidth())).as("split at %s x 300", width).isCloseTo(width, within(PIXEL));
            assertThat(orientation()).as("%s x 300", width)
                    .isEqualTo(width == 900 ? Orientation.HORIZONTAL : Orientation.VERTICAL);
        }
    }


    @Test
    void stackedTheSameBoundsApplyAsHeight_andEachSwitchBoundsTheNewAxis()
    {
        install(1600, 600, 0, SplitLayout.Side.END, (b) -> b.stackBelowAspect(1.2));
        assertThat(onFx(() -> new double[]{side.getMinWidth(), side.getMaxWidth(), side.getMinHeight(),
                side.getMaxHeight()})).containsExactly(200, 450, Region.USE_COMPUTED_SIZE, Region.USE_COMPUTED_SIZE);

        resize(600, 900);
        assertThat(onFx(() -> new double[]{side.getMinWidth(), side.getMaxWidth(), side.getMinHeight(),
                side.getMaxHeight()})).containsExactly(Region.USE_COMPUTED_SIZE, Region.USE_COMPUTED_SIZE, 200, 450);
        assertThat(dragEndSide(500)).as("a drag stops at 450").isCloseTo(450.0, within(PIXEL));
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.v.side")).isEqualTo("450");
        assertThat(dragEndSide(100)).as("and at 200").isCloseTo(200.0, within(PIXEL));
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.v.side")).isEqualTo("200");

        resize(1600, 600);
        assertThat(onFx(() -> side.getMinWidth())).isEqualTo(200);
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.h.side")).as("side by side untouched").isNull();
    }


    @Test
    void stackedSideBoundsApplyWhileStacked()
    {
        install(600, 900, 0, SplitLayout.Side.END, (b) -> b.stackedSide(100, 250, 150).stackBelowAspect(1.2));

        assertThat(orientation()).isEqualTo(Orientation.VERTICAL);
        assertThat(sideSize()).isCloseTo(150.0, within(PIXEL));
        assertThat(onFx(() -> new double[]{side.getMinHeight(), side.getMaxHeight()})).containsExactly(100, 250);

        resize(1600, 600);
        assertThat(sideSize()).isCloseTo(300.0, within(PIXEL));
    }


    @Test
    void neitherASwitchNorApplyWritesAnything()
    {
        install(1600, 600, 0, SplitLayout.Side.END, (b) -> b.stackBelowAspect(1.2));
        host.clearBatches();

        resize(600, 900);
        resize(1600, 600);
        onFx(() -> layout.apply());
        resize(600, 900);
        onFx(() -> layout.apply());
        sleep(800); // longer than the quiet period: a started save would have filed by now
        settle();

        assertThat(host.batches()).isZero();
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.h.side")).isNull();
        assertThat(read(tablet, Scope.DISPLAY, "help.sidebar.v.side")).isNull();
    }


    /* Without a side: three items, the fractions of each orientation kept apart. */
    @Test
    void dividerFractionsAreKeptPerOrientation()
    {
        onFx(() -> {
            split = new SplitPane(new Region(), new Region(), new Region());
            new Scene(split, 1600, 600);
            split.applyCss();
            split.resize(1600, 600);
            split.layout();
            layout = SplitLayout.forDisplay(tablet, "editor.split", split).stackBelowAspect(1.2).install();
        });
        settle();
        double[] sideBySide = dragDividers(0.2, 0.5);

        resize(600, 900);
        assertThat(orientation()).isEqualTo(Orientation.VERTICAL);
        assertThat(onFx(() -> split.getDividerPositions())).as("stacked defaults: equal division")
                .containsExactly(new double[]{1.0 / 3, 2.0 / 3}, within(0.01));
        double[] stacked = dragDividers(0.4, 0.8);

        resize(1600, 600);
        assertThat(onFx(() -> split.getDividerPositions())).containsExactly(sideBySide, within(0.01));
        resize(600, 900);
        assertThat(onFx(() -> split.getDividerPositions())).containsExactly(stacked, within(0.01));
        assertThat(Double.parseDouble(read(tablet, Scope.DISPLAY, "editor.split.h.1"))).isCloseTo(0.5, within(0.01));
        assertThat(Double.parseDouble(read(tablet, Scope.DISPLAY, "editor.split.v.1"))).isCloseTo(0.8, within(0.01));
    }


    /* The user's drag of both dividers, filed right away; answers the positions. */
    private double[] dragDividers(double first, double second)
    {
        settle(); // the restore gate releases
        return onFx(() -> {
            split.setDividerPositions(first, second);
            split.layout();
            layout.flushForTest();
            return split.getDividerPositions();
        });
    }
}
