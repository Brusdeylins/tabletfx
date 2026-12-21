/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.scene.Scene;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A tab opened in a window is listed in that window of the current display setup, so the next start restores it
 * there — on an empty store as on a filled one — and its place among the window's tabs survives the restart, too.
 * Every start is a new primary window over the store loaded from the same file.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class TabletPaneTabListPersistenceTest
{
    /* FX event-queue rounds that let a queued restore run all of its steps */
    private static final int ROUNDS = 40;

    @TempDir
    Path workDir;

    private final List<TabletPane> primaries = new ArrayList<>();
    private final List<Stage> stages = new ArrayList<>();


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void closeWindows()
    {
        onFx(() -> {
            stages.forEach(Stage::hide);
            primaries.forEach((pane) -> pane.getSupport().shutdown());
        });

        /* the closing of a restored secondary window is queued — its save must land before the directory goes */
        drainFx();
    }


    /** A start: the store loaded from the working directory and a primary window on a stage, not shown yet. */
    private TabletPane start()
    {
        return onFx(() -> {
            FileConfigStore store = new FileConfigStore(workDir, null);
            store.load();
            TabletPane pane = new TabletPane(new TabletEnvironment("test", Color.BLACK, store,
                    new PlainTabApp.Factory(), null, null, null, null));
            primaries.add(pane);
            stages.add(stageOf(pane));
            return pane;
        });
    }


    /* a stage carrying the pane — with it the pane listens to its tabs */
    private static Stage stageOf(TabletPane pane)
    {
        Stage stage = new Stage();
        stage.setScene(new Scene(pane));
        return stage;
    }


    /** The end of a start: the group's pending saves land in the file. */
    private static void stop(TabletPane pane)
    {
        onFx(() -> pane.getSupport().shutdown());
    }


    /** A second start whose window shows and restores its saved layout. */
    private TabletPane restart()
    {
        TabletPane pane = start();
        onFx(() -> stages.getLast().show());
        drainFx();
        return pane;
    }


    /* every task queued on the FX thread before each round has run */
    private static void drainFx()
    {
        for (int round = 0; round < ROUNDS; round++)
            onFx(() -> {
            });
    }


    /** Persists one window (win1) of the given display setup listing app1 (chart) — or no application. */
    private static void persistLayout(TabletPane pane, String displayId, boolean withChart)
    {
        ConfigStore store = pane.getAppPropertyManager().getPropertyManager();
        store.setStringProperty("tab", "set-ids", displayId);
        store.setStringProperty("tab." + displayId, "win-ids", "win1");
        if (withChart) {
            store.setStringProperty("tab", "app-ids", "app1");
            store.setIntProperty("tab", "max-app-id", 1);
            store.setStringProperty("tab." + displayId + ".win1", "app-ids", "app1");
            store.setStringProperty("tab.app1", "app-type", "chart");
            store.setStringProperty("tab.app1", "title", "Chart ES");
        }
        store.save();
    }


    /* the titles of the application tabs of a window — a shown window carries the plus tab, too */
    private static List<String> titles(TabletPane pane)
    {
        return onFx(() -> pane.getTabs().stream()
                .filter((tab) -> tab.getUserData() instanceof Tablet)
                .map(Tab::getText)
                .toList());
    }


    /* the window of the group with the given id */
    private static TabletPane window(TabletPane primary, String windowId)
    {
        return onFx(() -> primary.windows().stream()
                .filter((pane) -> pane.getWindowId().equals(windowId))
                .findFirst()
                .orElseThrow());
    }


    @Test
    void aTabOpenedInTheMainWindowOfAnEmptyStoreIsRestoredAtTheNextStart()
    {
        TabletPane first = start();
        onFx(() -> first.openApplication("help", "Hello"));
        stop(first);

        assertThat(titles(restart())).containsExactly("Hello");
    }


    /** A second setup lists the chart, too: the new tab goes into the current setup only. */
    @Test
    void aTabOpenedInTheMainWindowOfAFilledStoreIsRestoredBehindTheExistingTabs()
    {
        TabletPane first = start();
        onFx(() -> {
            String displayId = RestoreFixture.displayId(first);
            persistLayout(first, displayId, true);
            ConfigStore store = first.getAppPropertyManager().getPropertyManager();
            store.setStringProperty("tab", "set-ids", displayId + ",set9");
            store.setStringProperty("tab.set9", "win-ids", "win1");
            store.setStringProperty("tab.set9.win1", "app-ids", "app1");
            store.save();
            first.openApplication("help", "Help");
        });
        stop(first);

        TabletPane second = restart();
        assertThat(titles(second)).containsExactly("Chart ES", "Help");
        assertThat(second.getAppPropertyManager().getPropertyManager().getStringProperty("tab.set9.win1", "app-ids",
                null)).as("the other setup unchanged").isEqualTo("app1");
    }


    /** The setup was linked while no tab was open, so only another setup is listed: a new tab lists it. */
    @Test
    void aTabOpenedUnderAnUnlistedSetupIsRestoredAndTheOtherSetupKeepsItsLayout()
    {
        TabletPane first = start();
        onFx(() -> {
            persistLayout(first, "set9", true);
            first.openApplication("help", "Help");
        });
        stop(first);

        TabletPane second = restart();
        assertThat(titles(second)).as("the new tab, then the tab only the other setup lists")
                .containsExactly("Help", "Chart ES");
        ConfigStore store = second.getAppPropertyManager().getPropertyManager();
        assertThat(store.getStringProperty("tab", "set-ids", null)).contains("set9");
        assertThat(store.getStringProperty("tab.set9", "win-ids", null)).isEqualTo("win1");
        assertThat(store.getStringProperty("tab.set9.win1", "app-ids", null)).as("the other setup unchanged")
                .isEqualTo("app1");
    }


    @Test
    void aTabOpenedInASecondaryWindowIsRestoredInThatWindowOnly()
    {
        TabletPane first = start();
        onFx(() -> {
            TabletPane secondary = first.newSecondaryPane("win2");
            stages.add(stageOf(secondary));
            secondary.openApplication("help", "Help");
        });
        stop(first);

        TabletPane second = restart();
        assertThat(titles(window(second, "win2"))).containsExactly("Help");
        assertThat(titles(second)).as("not in the main window").isEmpty();
    }


    @Test
    void aReorderingOfTheTabsSurvivesTheRestart()
    {
        TabletPane first = start();
        onFx(() -> {
            persistLayout(first, RestoreFixture.displayId(first), false);
            first.openApplication("chart", "A");
            first.openApplication("help", "B");
            first.openApplication("chart", "C");
            FXCollections.sort(first.getTabs(), Comparator.comparing(Tab::getText).reversed());
        });
        stop(first);

        assertThat(titles(restart())).containsExactly("C", "B", "A");
    }


    @Test
    void aTabOpenedBeforeTheRestoreRunsIsNotBuiltTwice()
    {
        TabletPane first = start();
        onFx(() -> persistLayout(first, RestoreFixture.displayId(first), true));
        stop(first);

        TabletPane second = start();
        onFx(() -> {
            stages.getLast().show();
            second.openApplication("help", "Help");
        });
        drainFx();

        assertThat(titles(second)).containsExactly("Chart ES", "Help");
        stop(second);

        assertThat(titles(restart())).as("the tab opened before the restore stays listed")
                .containsExactly("Chart ES", "Help");
    }


    /** Opened before the restore, the tab is in place: the tab only another setup lists goes behind it, as listed. */
    @Test
    void aTabOpenedBeforeTheRestoreKeepsItsPlaceBeforeATabOfAnotherSetup()
    {
        TabletPane first = start();
        onFx(() -> persistLayout(first, "set9", true));
        stop(first);

        TabletPane second = start();
        onFx(() -> {
            stages.getLast().show();
            second.openApplication("help", "Help");
        });
        drainFx();
        List<String> shown = titles(second);
        stop(second);

        assertThat(shown).containsExactly("Help", "Chart ES");
        assertThat(titles(restart())).as("the order shown before").isEqualTo(shown);
    }


    /** A drag within the header area removes the tab and adds it at its new place — an addition, no permutation. */
    @Test
    void aTabMovedByRemovingAndAddingItSurvivesTheRestart()
    {
        TabletPane first = start();
        onFx(() -> {
            persistLayout(first, RestoreFixture.displayId(first), false);
            first.openApplication("chart", "A");
            first.openApplication("help", "B");
            first.openApplication("chart", "C");
            Tab tabA = first.getTabs().getFirst();
            first.getTabs().remove(tabA);
            first.getTabs().add(tabA);
        });
        stop(first);

        assertThat(titles(restart())).containsExactly("B", "C", "A");
    }


    /** A display change freezes the configuration: a reordering meanwhile is no order of the current setup. */
    @Test
    void aReorderingWhileTheConfigurationIsFrozenIsNotPersisted()
    {
        TabletPane first = start();
        onFx(() -> {
            persistLayout(first, RestoreFixture.displayId(first), false);
            first.openApplication("chart", "A");
            first.openApplication("help", "B");
            first.openApplication("chart", "C");
            first.getSupport().freezeConfiguration();
            FXCollections.sort(first.getTabs(), Comparator.comparing(Tab::getText).reversed());
        });
        stop(first);

        assertThat(titles(restart())).containsExactly("A", "B", "C");
    }
}
