/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The staggered restore ({@link LayoutRestorer.RestoreRun}): one tablet per
 * pulse, in the persisted order, with the persisted titles and icons and the first tab selected —
 * the same window the one-shot restore produced — and the property saves of the whole restore held
 * in ONE batch. The pulses are driven by hand, so "one per pulse" is observed, not assumed.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class LayoutRestorerStaggerTest
{

    private final InMemoryConfigStore props = new InMemoryConfigStore();
    private final Deque<Runnable> pulses = new ArrayDeque<>();
    private TabletPane pane;
    private String displayId;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    /* Off the FX thread: the shutdown waits for the DisplayMonitor thread to end */
    @AfterEach
    void shutdownGroup()
    {
        pane.getSupport().shutdown();
    }


    /** A primary window over the store as it is — nothing persisted yet unless written afterwards. */
    private void createPane()
    {
        onFx(() -> {
            pane = new TabletPane(new TabletEnvironment("test", Color.BLACK, props, new PlainTablet.Factory(), null,
                    null, null, null));
        });
        props.batchEvents.clear();
    }


    /** One window (win1) of the current display setup listing app1 (chart), app2 (help), app3 (chart). */
    private void persistLayout()
    {
        createPane();
        onFx(() -> {
            displayId = RestoreFixture.displayId(pane);
            props.setStringProperty("tab", "set-ids", displayId);
            props.setStringProperty("tab." + displayId, "win-ids", "win1");
            props.setStringProperty("tab", "app-ids", "app1,app2,app3");
            props.setStringProperty("tab." + displayId + ".win1", "app-ids", "app1,app2,app3");
            props.setStringProperty("tab.app1", "app-type", "chart");
            props.setStringProperty("tab.app1", "title", "Chart ES");
            props.setStringProperty("tab.app2", "app-type", "help");
            props.setStringProperty("tab.app2", "title", "Help");
            props.setStringProperty("tab.app3", "app-type", "chart");
            props.setStringProperty("tab.app3", "title", "Chart NQ");
        });
        props.batchEvents.clear();
    }


    /** Starts the restore of {@link #pane} with the pulses queued for this test to run by hand. */
    private LayoutRestorer.RestoreRun restore(TabletFactory factory)
    {
        return onFx(() -> LayoutRestorer.restoreWindowsAndTablets(pane, factory, pulses::add));
    }


    /** Runs the next queued pulse on the FX thread — the restore must have queued one. */
    private void runPulse()
    {
        Runnable pulse = onFx(() -> pulses.poll());
        assertThat(pulse).as("a restore step is queued for the next pulse").isNotNull();
        onFx(pulse);
    }


    /** Runs every pulse the restore still queues, until it queues none. */
    private void runRemainingPulses()
    {
        while (!pulses.isEmpty())
            runPulse();
    }


    /** One tablet per pulse, persisted order, titles and icons; the last step selects the first tab. */
    @Test
    void restoresOneTabletPerPulseInThePersistedOrder()
    {
        persistLayout();
        LayoutRestorer.RestoreRun run = restore(new PlainTablet.Factory());

        assertThat(onFx(() -> pane.getTabs().size())).as("nothing restored inside the calling pulse").isZero();
        runPulse();
        assertThat(onFx(() -> pane.getTabs().size())).as("one tablet per pulse").isEqualTo(1);
        runPulse();
        assertThat(onFx(() -> pane.getTabs().size())).isEqualTo(2);
        runPulse();
        assertThat(onFx(() -> pane.getTabs().size())).isEqualTo(3);

        /* TabPane auto-selects the first tab added — move the selection so only the restore can bring it back */
        onFx(() -> pane.getSelectionModel().select(1));
        runRemainingPulses();

        assertThat(run.isFinished()).isTrue();
        assertThat(onFx(() -> pane.getTabs().stream().map(Tab::getText).toList()))
                .as("persisted order and titles").containsExactly("Chart ES", "Help", "Chart NQ");
        assertThat(onFx(() -> pane.getTabs().stream().map((t) -> ((Label) t.getGraphic()).getText()).toList()))
                .as("icons by type").containsExactly("chart", "help", "chart");
        assertThat(onFx(() -> pane.getSelectionModel().getSelectedIndex())).as("the first tab selected").isZero();
    }


    /** The first tab of a secondary window closes while the others still wait for their pulse. */
    @Test
    void aWindowEmptyForAMomentStaysOpenForTheRestOfItsTabs()
    {
        persistLayout();
        onFx(() -> {
            props.setStringProperty("tab." + displayId, "win-ids", "win1,win2");
            props.removeProperty("tab." + displayId + ".win1", "app-ids");
            props.setStringProperty("tab." + displayId + ".win2", "app-ids", "app1,app2,app3");
        });
        restore(new PlainTablet.Factory());
        while (onFx(() -> pane.windows().size()) < 2)
            runPulse();
        TabletPane second = onFx(() -> pane.windows().get(1));
        runPulse();
        onFx(() -> pane.closeTablet(second.tabletOf(second.getTabs().getFirst())));

        runRemainingPulses();

        assertThat(onFx(() -> second.getTabs().stream().map(Tab::getText).filter((title) -> title != null
                && !title.isEmpty()).toList())).containsExactly("Help", "Chart NQ");
        assertThat(props.getStringProperty("tab", "app-ids", null)).isEqualTo("app2,app3");
        onFx(() -> second.getScene().getWindow().hide());
    }


    /** Every save of the restore lands between exactly one batch begin and one batch end. */
    @Test
    void theWholeRestoreSavesInsideOneBatch()
    {
        persistLayout();
        /* an orphaned tablet the restore purges — unchanged types and titles are not written again */
        onFx(() -> {
            props.setStringProperty("tab", "app-ids", "app1,app2,app3,app4");
            props.setStringProperty("tab.app4", "app-type", "chart");
        });
        props.batchEvents.clear();
        restore(new PlainTablet.Factory());
        runRemainingPulses();

        List<String> events = props.batchEvents;
        assertThat(events).as("the restore did save (the purge of the orphaned tablet)").contains("save");
        assertThat(events.getFirst()).as("the batch opens before any save").isEqualTo("begin");
        assertThat(events.getLast()).as("and closes after the last one").isEqualTo("end");
        /* the purge nests its own batch — the restore's is the one outermost batch, every save inside it */
        int depth = 0;
        int outermost = 0;
        for (String event : events) {
            switch (event) {
                case "begin" -> {
                    if (depth++ == 0)
                        outermost++;
                }
                case "end" -> depth--;
                default -> assertThat(depth).as("a save inside the batch").isPositive();
            }
        }
        assertThat(outermost).as("one outermost batch").isEqualTo(1);
        assertThat(depth).as("every batch closed").isZero();
    }


    /**
     * Closing the window right after the start writes back the configuration exactly as it was read
     * — no tablet, type, title or window list lost or altered (the geometry needs a stage and
     * is no part of it here).
     */
    @Test
    void closingRightAfterTheRestoreWritesBackWhatWasRead()
    {
        persistLayout();
        String read = onFx(() -> props.toString());
        restore(new PlainTablet.Factory());
        runRemainingPulses();

        onFx(() -> pane.fireWindowClosingEventsForTest(false));

        assertThat(props.batchEvents).as("closing writes").endsWith("save");
        assertThat(onFx(() -> props.toString())).as("the configuration as it was read").isEqualTo(read);
    }


    /** A failing tablet costs only its own tab: the others restore in order, inside the one batch. */
    @Test
    void aFailingTabletLeavesTheOthersRestoredInOrder()
    {
        persistLayout();
        LayoutRestorer.RestoreRun run = restore(new PlainTablet.Factory("help"));
        runRemainingPulses();

        assertThat(run.isFinished()).isTrue();
        assertThat(onFx(() -> pane.getTabs().stream().map(Tab::getText).toList()))
                .as("the failing middle tablet skipped, the rest in order")
                .containsExactly("Chart ES", "Chart NQ");
        assertThat(props.batchEvents.getLast()).isEqualTo("end");
        assertThat(props.batchEvents).filteredOn("begin"::equals).hasSize(1);
        assertThat(props.batchEvents).filteredOn("end"::equals).hasSize(1);
    }


    /** Nothing persisted: the run ends on its first pulse and still closes the batch it opened. */
    @Test
    void anEmptyConfigurationFinishesOnTheFirstPulse()
    {
        createPane();
        LayoutRestorer.RestoreRun run = restore(new PlainTablet.Factory());
        runPulse();

        assertThat(run.isFinished()).isTrue();
        assertThat(pulses).as("no further pulse queued").isEmpty();
        assertThat(onFx(() -> pane.getTabs().size())).isZero();
        assertThat(props.batchEvents.getLast()).isEqualTo("end");
        assertThat(props.batchEvents).filteredOn("begin"::equals).hasSize(1);
        assertThat(props.batchEvents).filteredOn("end"::equals).hasSize(1);
    }


    /**
     * Closing the window mid-restore ends the run: the batch closes (its owed write lands ahead of
     * the closing one) and the tablets not restored yet stay persisted for the next start.
     */
    @Test
    void aCancelledRunClosesItsBatchAndKeepsTheRestPersisted()
    {
        persistLayout();
        LayoutRestorer.RestoreRun run = restore(new PlainTablet.Factory());
        runPulse();
        onFx(run::cancel);
        runRemainingPulses();

        assertThat(onFx(() -> pane.getTabs().size())).isEqualTo(1);
        assertThat(props.batchEvents.getLast()).isEqualTo("end");
        assertThat(props.batchEvents).filteredOn("end"::equals).hasSize(1);
        assertThat(props.getStringProperty("tab", "app-ids", "")).isEqualTo("app1,app2,app3");
        assertThat(props.getStringProperty("tab." + displayId + ".win1", "app-ids", ""))
                .as("the window list decides the next start").isEqualTo("app1,app2,app3");
    }


    /** A class missing at run time is an Error, no Exception. */
    @Test
    void aTabletWithAMissingClassLeavesTheOthersRestored()
    {
        persistLayout();
        TabletFactory plain = new PlainTablet.Factory();
        LayoutRestorer.RestoreRun run = restore(new TabletFactory() {
            @Override
            public Tablet createTablet(String type)
            {
                if (type.equals("help"))
                    throw new NoClassDefFoundError("missing");
                return plain.createTablet(type);
            }


            @Override
            public Node createIcon(String type)
            {
                return plain.createIcon(type);
            }


            @Override
            public boolean isRegistered(String type)
            {
                return plain.isRegistered(type);
            }
        });
        runRemainingPulses();

        assertThat(run.isFinished()).isTrue();
        assertThat(onFx(() -> pane.getTabs().stream().map(Tab::getText).toList()))
                .containsExactly("Chart ES", "Chart NQ");
    }
}
