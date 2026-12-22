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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link SplitLayout} without a side, on a laid-out {@link SplitPane}: a stored position wins over the default, a
 * missing one falls back, a non-finite one falls back to the default, a user drag is filed, a drag ending at the
 * stored position writes nothing, and a programmatic apply is never filed as the user's.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class SplitLayoutDividerTest
{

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


    /* A laid-out two-item split inside a scene, so divider positions are honoured, not clamped away — FX thread. */
    private void layOut()
    {
        split = new SplitPane(new Region(), new Region());
        new Scene(split, 800, 600);
        split.applyCss();
        split.layout();
    }


    /* The user's drag, in position terms — FX thread. */
    private void drag(double position)
    {
        split.setDividerPosition(0, position);
        split.layout();
    }


    @Test
    void aStoredPositionWinsOverTheDefault_andNothingIsFiledByTheApply()
    {
        onFx(() -> {
            tablet.setStringProperty(Scope.DISPLAY, "help.split.h.0", "0.35");
            layOut();
            layout = SplitLayout.forDisplay(tablet, "help.split", split).dividers(0.22).install();
        });
        settle(); // the apply gate releases on the next pulse

        assertThat(onFx(() -> split.getDividerPositions()[0])).isCloseTo(0.35, within(0.01));
        onFx(() -> layout.flushForTest());
        assertThat(read(tablet, Scope.CLASS, "help.split.h.0")).as("a restored position is no user drag").isNull();
    }


    @Test
    void withoutAStoredPositionTheDefaultApplies()
    {
        onFx(() -> {
            layOut();
            SplitLayout.forDisplay(tablet, "help.split", split).dividers(0.22).install();
        });

        assertThat(onFx(() -> split.getDividerPositions()[0])).isCloseTo(0.22, within(0.01));
    }


    @Test
    void aDragIsFiledUnderTheDividerIndex_inDisplayAndClass()
    {
        onFx(() -> {
            layOut();
            layout = SplitLayout.forDisplay(tablet, "editor.split.left", split).dividers(0.18).install();
        });
        settle(); // gate released
        onFx(() -> {
            drag(0.6);
            layout.flushForTest();
        });

        assertThat(Double.parseDouble(read(tablet, Scope.DISPLAY, "editor.split.left.h.0"))).isCloseTo(0.6,
                within(0.01));
        assertThat(read(tablet, Scope.CLASS, "editor.split.left.h.0"))
                .isEqualTo(read(tablet, Scope.DISPLAY, "editor.split.left.h.0"));
    }


    @Test
    void aStoredNaNOrInfinityFallsBackToTheDefault()
    {
        for (String corrupt : new String[]{"NaN", "Infinity", "-Infinity"}) {
            onFx(() -> {
                tablet.setStringProperty(Scope.DISPLAY, "help.split.h.0", corrupt);
                layOut();
                SplitLayout.forDisplay(tablet, "help.split", split).dividers(0.22).install();
            });

            assertThat(onFx(() -> split.getDividerPositions()[0])).as(corrupt).isCloseTo(0.22, within(0.01));
        }
    }


    @Test
    void aDragEndingAtTheStoredPositionWritesNothing()
    {
        onFx(() -> {
            layOut();
            layout = SplitLayout.forDisplay(tablet, "editor.split.left", split).dividers(0.18).install();
        });
        settle();
        host.clearBatches();
        onFx(() -> {
            drag(0.6);
            layout.flushForTest();
        });
        assertThat(host.batches()).as("the drag is filed").isEqualTo(1);

        onFx(() -> {
            drag(0.4);
            drag(Double.parseDouble(tablet.getStringProperty(Scope.DISPLAY, "editor.split.left.h.0", null)));
            layout.flushForTest();
        });

        assertThat(host.batches()).as("the gesture back to the filed position is not written again").isEqualTo(1);
    }


    /*
     * Three widgets, tabs A and B: A drags one divider of its own layout after B dragged both — CLASS holds A's whole
     * layout then, never B's first divider under A's second one.
     */
    @Test
    void classHoldsTheWholeLayoutOfTheLastDrag()
    {
        AbstractTablet tabB = host.open();
        SplitPane splitA = onFx(() -> layOutThree());
        SplitLayout layoutA = onFx(() -> SplitLayout.forDisplay(tablet, "widget.split", splitA).install());
        SplitPane splitB = onFx(() -> layOutThree());
        SplitLayout layoutB = onFx(() -> SplitLayout.forDisplay(tabB, "widget.split", splitB).install());
        settle(); // the apply gates release
        double[] ownA = dragAll(splitA, layoutA, 0.3, 0.6);
        dragAll(splitB, layoutB, 0.7, 0.85);

        double[] nowA = onFx(() -> {
            splitA.setDividerPosition(1, 0.5);
            splitA.layout();
            layoutA.flushForTest();
            return splitA.getDividerPositions();
        });

        assertThat(nowA[0]).as("A's first divider kept: only the second one changed").isEqualTo(ownA[0]);
        assertThat(read(tabB, Scope.CLASS, "widget.split.h.0")).isEqualTo(Double.toString(ownA[0]));
        assertThat(read(tabB, Scope.CLASS, "widget.split.h.1")).isEqualTo(Double.toString(nowA[1]));
    }


    /* A laid-out three-item split — FX thread. */
    private static SplitPane layOutThree()
    {
        SplitPane three = new SplitPane(new Region(), new Region(), new Region());
        new Scene(three, 800, 600);
        three.applyCss();
        three.layout();
        return three;
    }


    /* The user's drag of both dividers, filed right away; answers the positions. */
    private static double[] dragAll(SplitPane three, SplitLayout layout, double first, double second)
    {
        return onFx(() -> {
            three.setDividerPositions(first, second);
            three.layout();
            layout.flushForTest();
            return three.getDividerPositions();
        });
    }


    @Test
    void applyAgainRestoresTheDisplaysPositionAfterADrag()
    {
        onFx(() -> {
            tablet.setStringProperty(Scope.DISPLAY, "widget.split.h.0", "0.3");
            layOut();
            layout = SplitLayout.forDisplay(tablet, "widget.split", split).install();
        });
        settle();
        onFx(() -> {
            drag(0.8);
            tablet.setStringProperty(Scope.DISPLAY, "widget.split.h.0", "0.45"); // what the OTHER display had filed
            layout.apply(); // onDisplayChange
            split.layout();
        });

        assertThat(onFx(() -> split.getDividerPositions()[0])).isCloseTo(0.45, within(0.01));
    }
}
