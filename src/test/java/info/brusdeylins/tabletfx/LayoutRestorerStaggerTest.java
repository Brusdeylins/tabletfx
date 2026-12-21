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
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The staggered restore ({@link LayoutRestorer.RestoreRun}): one application per
 * pulse, in the persisted order, with the persisted titles and icons and the first tab selected —
 * the same window the one-shot restore produced — and the property saves of the whole restore held
 * in ONE batch. The pulses are driven by hand, so "one per pulse" is observed, not assumed.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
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


    /** A primary window over the store as it is — nothing persisted yet unless written afterwards. */
    private void createPane()
    {
        onFx(() -> {
            pane = new TabletPane(new TabletEnvironment("test", Color.BLACK, props, new PlainTabApp.Factory(), null,
                    null, null, null));
        });
        props.batchEvents.clear();
    }


    /** One window (win1) of the current display setup listing app1 (chart), app2 (help), app3 (chart). */
    private void persistLayout()
    {
        createPane();
        onFx(() -> {
            displayId = "set" + pane.getAppPropertyManager()
                    .getDisplayIdForHash(pane.getSupport().getLastDisplaySetupHash());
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
        return onFx(() -> LayoutRestorer.restoreWindowsAndApplications(pane, factory, pulses::add));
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


    /** One application per pulse, persisted order, titles and icons; the last step selects the first tab. */
    @Test
    void restoresOneApplicationPerPulseInThePersistedOrder()
    {
        persistLayout();
        LayoutRestorer.RestoreRun run = restore(new PlainTabApp.Factory());

        assertThat(onFx(() -> pane.getTabs().size())).as("nothing restored inside the calling pulse").isZero();
        runPulse();
        assertThat(onFx(() -> pane.getTabs().size())).as("one application per pulse").isEqualTo(1);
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


    /** Every save of the restore lands between exactly one batch begin and one batch end. */
    @Test
    void theWholeRestoreSavesInsideOneBatch()
    {
        persistLayout();
        /* an orphaned application the restore purges — unchanged types and titles are not written again */
        onFx(() -> {
            props.setStringProperty("tab", "app-ids", "app1,app2,app3,app4");
            props.setStringProperty("tab.app4", "app-type", "chart");
        });
        props.batchEvents.clear();
        restore(new PlainTabApp.Factory());
        runRemainingPulses();

        List<String> events = props.batchEvents;
        assertThat(events).as("the restore did save (the purge of the orphaned application)").contains("save");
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
     * — no application, type, title or window list lost or altered (the geometry needs a stage and
     * is no part of it here).
     */
    @Test
    void closingRightAfterTheRestoreWritesBackWhatWasRead()
    {
        persistLayout();
        String read = onFx(() -> props.toJsonString());
        restore(new PlainTabApp.Factory());
        runRemainingPulses();

        onFx(() -> pane.fireWindowClosingEventsForTest(false));

        assertThat(props.batchEvents).as("closing writes").endsWith("save");
        assertThat(onFx(() -> props.toJsonString())).as("the configuration as it was read").isEqualTo(read);
    }


    /** A failing application costs only its own tab: the others restore in order, inside the one batch. */
    @Test
    void aFailingApplicationLeavesTheOthersRestoredInOrder()
    {
        persistLayout();
        LayoutRestorer.RestoreRun run = restore(new PlainTabApp.Factory("help"));
        runRemainingPulses();

        assertThat(run.isFinished()).isTrue();
        assertThat(onFx(() -> pane.getTabs().stream().map(Tab::getText).toList()))
                .as("the failing middle application skipped, the rest in order")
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
        LayoutRestorer.RestoreRun run = restore(new PlainTabApp.Factory());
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
     * the closing one) and the applications not restored yet stay persisted for the next start.
     */
    @Test
    void aCancelledRunClosesItsBatchAndKeepsTheRestPersisted()
    {
        persistLayout();
        LayoutRestorer.RestoreRun run = restore(new PlainTabApp.Factory());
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
}
