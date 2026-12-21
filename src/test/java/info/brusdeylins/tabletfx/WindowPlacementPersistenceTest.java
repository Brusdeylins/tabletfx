/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.paint.Color;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * A window left normal at 1792 × 1048, then maximized and closed: the closing write keeps the normal
 * size apart from the maximized state, in one save, and the restore sets the normal size before it
 * maximizes — so leaving the maximized state returns to 1792 × 1048.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class WindowPlacementPersistenceTest
{

    /* The owner's 49" screen: 5120 × 1440 points, visual bounds without menu bar and dock 5120 × 1368. */
    private static final List<Rectangle2D> SCREEN = List.of(new Rectangle2D(0, 25, 5120, 1368));

    private static final String PREFIX = "tab.set1.win1";

    /* The serialized-write timeout of the managers the tests build themselves. */
    private static final long TIMEOUT_MS = 300;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    /* The sequence "normal 1792 → maximized (5120) → close" as the window reports it. */
    private static WindowPlacement normalThenMaximized()
    {
        Rectangle2D normal = new Rectangle2D(100, 100, 1792, 1048);
        WindowPlacement left = WindowPlacement
                .of(new WindowPlacement(normal, false, false), normal, false, false, false, SCREEN);
        return WindowPlacement.of(left, new Rectangle2D(0, 25, 5120, 1368), true, false, false, SCREEN);
    }


    /* Normal bounds on the primary screen at half its size, so they never fill it on any machine. */
    private static Rectangle2D halfOfThePrimaryScreen(Rectangle2D visual)
    {
        return new Rectangle2D(
                Math.floor(visual.getMinX()) + 40,
                Math.floor(visual.getMinY()) + 40,
                Math.floor(visual.getWidth() / 2),
                Math.floor(visual.getHeight() / 2));
    }


    private static void setBounds(Stage stage, Rectangle2D bounds)
    {
        stage.setX(bounds.getMinX());
        stage.setY(bounds.getMinY());
        stage.setWidth(bounds.getWidth());
        stage.setHeight(bounds.getHeight());
    }


    /*
     * The placement the closing of the primary window writes: its pane in a scene on an unshown stage, left
     * normal at {@code normal}, then brought into its closing state by {@code arrange}, which settles — the
     * closing write drops a change within the settle.
     */
    private static WindowPlacement closedPlacement(Rectangle2D normal, Consumer<Stage> arrange)
            throws InterruptedException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        TabletPane pane = onFx(() -> newPrimary(props));
        onFx(() -> {
            Stage stage = new Stage();
            stage.setScene(new Scene(pane));
            pane.placement().applyPlacement(stage, new WindowPlacement(normal, false, false));
            arrange.accept(stage);
        });
        settled();
        onFx(() -> pane.fireWindowClosingEventsForTest(false));
        return ConfigurationPersistenceManager.readPlacement(props, displayIdOf(pane), "win1");
    }


    /* A primary pane of a window group of its own, writing into {@code props}. */
    private static TabletPane newPrimary(InMemoryConfigStore props)
    {
        return new TabletPane(new TabletEnvironment("test", Color.BLACK, props, new PlainTabApp.Factory(), null, null,
                null, null));
    }


    /* The display ID the window group of {@code pane} writes its placements under. */
    private static String displayIdOf(TabletPane pane)
    {
        return onFx(() -> "set" + pane.getAppPropertyManager()
                .getDisplayIdForHash(pane.getSupport().getLastDisplaySetupHash()));
    }


    /*
     * Puts {@code pane} on an unshown stage, normal at {@code normal}, then fullscreen as macOS reports it: with
     * the bounds of its screen.
     */
    private static Stage inFullscreen(TabletPane pane, Rectangle2D normal, Rectangle2D screen)
    {
        Stage stage = new Stage();
        stage.setScene(new Scene(pane));
        pane.placement().applyPlacement(stage, new WindowPlacement(normal, false, false));
        stage.setFullScreen(true);
        setBounds(stage, screen);
        return stage;
    }


    /* Leaves fullscreen as macOS reports it during the exit transition: the screen bounds stay for a while. */
    private static void leaveFullscreen(Stage stage, Rectangle2D screen)
    {
        stage.setFullScreen(false);
        setBounds(stage, screen);
    }


    /* Waits until the window settle (500 ms) of every window ended, then for one more FX task. */
    private static void settled() throws InterruptedException
    {
        Thread.sleep(1000);
        onFx(() -> {
        });
    }


    /* Persists a window configuration at once through a manager of its own, which is ended afterwards. */
    private static void persistNow(ConfigurationPersistenceManager.WindowConfiguration config, LayoutStore appProps)
    {
        ConfigurationPersistenceManager persistence = new ConfigurationPersistenceManager(TIMEOUT_MS);
        try {
            persistence.persistWindowConfigurationNow(config, appProps);
        } finally {
            persistence.shutdown();
        }
    }


    /* An app property manager whose every write waits for {@code release} — it stalls the persistence executor. */
    private static LayoutStore stalledUntil(
            CountDownLatch release, InMemoryConfigStore props)
    {
        return new LayoutStore(props) {
            @Override
            public ConfigStore getPropertyManager()
            {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return super.getPropertyManager();
            }
        };
    }


    @Test
    void closingWritesTheNormalSizeAndTheMaximizedStateInOneSave() throws ConfigNotFoundException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();

        persistNow(new ConfigurationPersistenceManager.WindowConfiguration("set1", "win1", normalThenMaximized()),
                new LayoutStore(props));

        assertThat(props.getIntProperty(PREFIX, "width")).isEqualTo(1792);
        assertThat(props.getIntProperty(PREFIX, "height")).isEqualTo(1048);
        assertThat(props.getIntProperty(PREFIX, "x")).isEqualTo(100);
        assertThat(props.getIntProperty(PREFIX, "y")).isEqualTo(100);
        assertThat(props.getBooleanProperty(PREFIX, "maximized")).isTrue();
        assertThat(props.getBooleanProperty(PREFIX, "fullscreen")).isFalse();
        assertThat(props.batchEvents).containsExactly("save");
    }


    @Test
    void closingAMaximizedWindowThatFillsItsScreenKeepsTheNormalSize() throws InterruptedException
    {
        Rectangle2D visual = onFx(() -> Screen.getPrimary().getVisualBounds());
        Rectangle2D normal = halfOfThePrimaryScreen(visual);

        /* the flag first: the bounds an unshown stage reports stay those set last */
        WindowPlacement written = closedPlacement(normal, (stage) -> {
            stage.setMaximized(true);
            setBounds(stage, visual);
        });

        assertThat(written).isEqualTo(new WindowPlacement(normal, true, false));
    }


    @Test
    void closingWithAStuckMaximizedFlagAtANormalSizeWritesNormal() throws InterruptedException
    {
        Rectangle2D normal = halfOfThePrimaryScreen(onFx(() -> Screen.getPrimary().getVisualBounds()));
        Rectangle2D resized = new Rectangle2D(
                normal.getMinX() + 20, normal.getMinY() + 20, normal.getWidth(), normal.getHeight());

        WindowPlacement written = closedPlacement(normal, (stage) -> {
            stage.setMaximized(true);
            setBounds(stage, resized);
        });

        assertThat(written).isEqualTo(new WindowPlacement(resized, false, false));
    }


    @Test
    void closingDropsADebouncedSaveStillPendingForTheWindow()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        LayoutStore appProps = new LayoutStore(props);
        ConfigurationPersistenceManager persistence = new ConfigurationPersistenceManager(TIMEOUT_MS);
        WindowPlacement stale = new WindowPlacement(new Rectangle2D(0, 25, 5120, 1368), false, false);
        try {
            persistence.scheduleWindowConfigSave(
                    new ConfigurationPersistenceManager.WindowConfiguration("set7", "win7", stale), appProps);
            int pending = persistence.getPendingConfigurationCount();
            persistence.persistWindowConfigurationNow(
                    new ConfigurationPersistenceManager.WindowConfiguration("set7", "win7", normalThenMaximized()),
                    appProps);

            assertThat(persistence.getPendingConfigurationCount()).isEqualTo(pending - 1);
        } finally {
            persistence.shutdown();
        }
    }


    @Test
    void theShutdownFlushSavesAllPendingWindowsOnce() throws ConfigNotFoundException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        LayoutStore appProps = new LayoutStore(props);
        ConfigurationPersistenceManager persistence = new ConfigurationPersistenceManager(TIMEOUT_MS);
        try {
            persistence.scheduleWindowConfigSave(
                    new ConfigurationPersistenceManager.WindowConfiguration("set8", "win8", normalThenMaximized()),
                    appProps);
            persistence.scheduleWindowConfigSave(
                    new ConfigurationPersistenceManager.WindowConfiguration("set8", "win9", normalThenMaximized()),
                    appProps);

            persistence.flushPendingConfigurations(appProps);

            assertThat(persistence.getPendingConfigurationCount()).isZero();
        } finally {
            persistence.shutdown();
        }
        assertThat(props.getIntProperty("tab.set8.win8", "width")).isEqualTo(1792);
        assertThat(props.getIntProperty("tab.set8.win9", "width")).isEqualTo(1792);
        assertThat(props.batchEvents).containsExactly("save");
    }


    @Test
    void theCooldownOfAReorganizationDoesNotHoldTheShutdown() throws ConfigNotFoundException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        LayoutStore appProps = new LayoutStore(props);
        ConfigurationPersistenceManager persistence = new ConfigurationPersistenceManager(TIMEOUT_MS);
        long waited;
        try {
            for (int i = 0; i < 3; i++)
                persistence.scheduleWindowConfigSave(
                        new ConfigurationPersistenceManager.WindowConfiguration("set1", "win1", normalThenMaximized()),
                        appProps);
            assertThat(persistence.isReorganizationInProgress()).as("three changes in a second").isTrue();
            persistence.flushPendingConfigurations(appProps);

            long start = System.nanoTime();
            persistence.shutdown();
            waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        } finally {
            /* idempotent: ends the manager also when an assertion above failed */
            persistence.shutdown();
        }

        assertThat(waited).as("the 3 s cooldown writes nothing and is not waited for").isLessThan(TIMEOUT_MS);
        assertThat(props.getIntProperty(PREFIX, "width")).as("the flushed placement").isEqualTo(1792);
    }


    @Test
    void aWriteBehindAStalledOneIsQueuedWithoutWaitingAndBothLandInOrder() throws ConfigNotFoundException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        CountDownLatch release = new CountDownLatch(1);
        LayoutStore stalled = stalledUntil(release, props);
        ConfigurationPersistenceManager persistence = new ConfigurationPersistenceManager(TIMEOUT_MS);
        WindowPlacement first = new WindowPlacement(new Rectangle2D(100, 100, 1792, 1048), false, false);
        WindowPlacement last = new WindowPlacement(new Rectangle2D(100, 100, 1600, 1000), false, false);
        try {
            long start = System.nanoTime();
            persistence.persistWindowConfigurationNow(
                    new ConfigurationPersistenceManager.WindowConfiguration("set1", "win1", first), stalled);
            long firstWait = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            start = System.nanoTime();
            persistence.persistWindowConfigurationNow(
                    new ConfigurationPersistenceManager.WindowConfiguration("set1", "win1", last), stalled);
            long lastWait = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertThat(firstWait).as("the stalled write is waited for up to the timeout")
                    .isGreaterThanOrEqualTo(TIMEOUT_MS);
            assertThat(lastWait).as("the next write is queued without waiting").isLessThan(TIMEOUT_MS / 2);
        } finally {
            release.countDown();
            persistence.shutdown();
        }

        assertThat(props.getIntProperty(PREFIX, "width")).as("the last write wins").isEqualTo(1600);
        assertThat(props.batchEvents).containsExactly("save", "save");
    }


    @Test
    void afterTheShutdownAWriteRunsInline() throws ConfigNotFoundException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        ConfigurationPersistenceManager persistence = new ConfigurationPersistenceManager(TIMEOUT_MS);
        persistence.shutdown();

        persistence.persistWindowConfigurationNow(
                new ConfigurationPersistenceManager.WindowConfiguration("set1", "win1", normalThenMaximized()),
                new LayoutStore(props));

        assertThat(props.getIntProperty(PREFIX, "width")).isEqualTo(1792);
        assertThat(props.batchEvents).containsExactly("save");
    }


    @Test
    void theRestoreSetsTheNormalSizeBeforeItMaximizes()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        persistNow(new ConfigurationPersistenceManager.WindowConfiguration("set1", "win1", normalThenMaximized()),
                new LayoutStore(props));
        WindowPlacement saved = ConfigurationPersistenceManager.readPlacement(props, "set1", "win1");

        List<String> changes = onFx(() -> {
            TabletPane pane = new TabletPane(new TabletEnvironment("test", Color.BLACK, props,
                    new PlainTabApp.Factory(), null, null, null, null));
            Stage stage = new Stage();
            List<String> seen = new ArrayList<>();
            stage.widthProperty().addListener((obs, oldWidth, width) -> seen.add("width=" + width.intValue()));
            stage.maximizedProperty().addListener((obs, oldMaximized, maximized) -> seen.add("maximized=" + maximized));
            pane.placement().applyPlacement(stage, saved);
            return seen;
        });

        assertThat(saved).isEqualTo(normalThenMaximized());
        assertThat(changes).containsExactly("width=1792", "maximized=true");
    }


    @Test
    void attachingTheStageRestoresThePlacementOfTheCurrentDisplaySetup()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();

        /* display setups 1 to 4 exist already, so the current one is linked as a later one, not set1 */
        props.setIntProperty("tab", "max-set-id", 4);
        Rectangle2D normal = halfOfThePrimaryScreen(onFx(() -> Screen.getPrimary().getVisualBounds()));
        TabletPane pane = onFx(
                () -> new TabletPane(new TabletEnvironment("test", Color.BLACK, props, new PlainTabApp.Factory(), null,
                        null, null, null)));
        String displayId = onFx(() -> "set" + pane.getAppPropertyManager()
                .getDisplayIdForHash(pane.getSupport().getLastDisplaySetupHash()));
        try {
            pane.getSupport().persistence().persistWindowConfigurationNow(
                    new ConfigurationPersistenceManager.WindowConfiguration(
                            displayId, "win1", new WindowPlacement(normal, false, false)),
                    pane.getAppPropertyManager());

            /* setting the scene on the stage registers the stage listeners, which restore the placement */
            List<Double> size = onFx(() -> {
                Stage stage = new Stage();
                stage.setScene(new Scene(pane));
                return List.of(stage.getWidth(), stage.getHeight());
            });

            assertThat(displayId).isNotEqualTo("set1");
            assertThat(size).containsExactly(normal.getWidth(), normal.getHeight());
        } finally {
            /* off the FX thread: the shutdown waits for the DisplayMonitor thread to end */
            pane.getSupport().shutdown();
        }
    }


    @Test
    void exitingThroughTheHostKeepsTheFullscreenOfEveryWindow() throws InterruptedException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        Rectangle2D screen = onFx(() -> Screen.getPrimary().getBounds());
        Rectangle2D normal = halfOfThePrimaryScreen(onFx(() -> Screen.getPrimary().getVisualBounds()));
        TabletPane primary = onFx(() -> newPrimary(props));
        TabletPane secondary = onFx(() -> primary.newSecondaryPane("win2"));
        List<Stage> stages = onFx(
                () -> List.of(inFullscreen(primary, normal, screen), inFullscreen(secondary, normal, screen)));
        settled();

        /* An application exit starts, the host takes every stage out of fullscreen, the primary window closes */
        onFx(() -> {
            primary.getSupport().markExiting();
            stages.forEach((stage) -> leaveFullscreen(stage, screen));
            primary.fireWindowClosingEventsForTest(false);
        });

        /* the secondary window closes in a deferred FX task: the barrier runs behind it */
        String displayId = displayIdOf(primary);
        WindowPlacement fullscreen = new WindowPlacement(normal, false, true);
        assertThat(ConfigurationPersistenceManager.readPlacement(props, displayId, "win1")).isEqualTo(fullscreen);
        assertThat(ConfigurationPersistenceManager.readPlacement(props, displayId, "win2")).isEqualTo(fullscreen);
    }


    @Test
    void aCloseRequestRightAfterTheSystemLeftFullscreenKeepsTheFullscreen() throws InterruptedException
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        Rectangle2D screen = onFx(() -> Screen.getPrimary().getBounds());
        Rectangle2D normal = halfOfThePrimaryScreen(onFx(() -> Screen.getPrimary().getVisualBounds()));
        TabletPane primary = onFx(() -> newPrimary(props));
        Stage stage = onFx(() -> inFullscreen(primary, normal, screen));
        settled();

        /* Cmd+Q: the toolkit leaves fullscreen first, then asks the window to close — within the settle */
        onFx(() -> {
            leaveFullscreen(stage, screen);
            stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
        });

        assertThat(ConfigurationPersistenceManager.readPlacement(props, displayIdOf(primary), "win1"))
                .isEqualTo(new WindowPlacement(normal, false, true));
    }


    @Test
    void aCloseRequestToASecondaryWindowWhileTheGroupExitsKeepsItsLayout()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        TabletPane primary = onFx(() -> newPrimary(props));
        TabletPane secondary = onFx(() -> primary.newSecondaryPane("win2"));
        Stage stage = onFx(() -> {
            Stage secondaryStage = new Stage();
            secondaryStage.setScene(new Scene(secondary));
            return secondaryStage;
        });
        String appId = onFx(() -> secondary.openApplication("chart", "Chart").getApplicationId());
        String displayId = displayIdOf(primary);

        /* Cmd+Q: the primary window started the exit, then the toolkit asks the secondary window to close */
        onFx(() -> {
            primary.getSupport().markExiting();
            stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
        });

        LayoutStore layout = primary.getAppPropertyManager();
        assertThat(onFx(() -> layout.getApplicationIDs(displayId, "win2"))).containsExactly(appId);
        assertThat(onFx(() -> layout.getWindowIDs(displayId))).contains("win2");
    }


    @Test
    void prepareExitMarksTheGroupExitingAndReportsReadyOnce() throws InterruptedException
    {
        TabletPane primary = onFx(() -> newPrimary(new InMemoryConfigStore()));
        TabletPane secondary = onFx(() -> primary.newSecondaryPane("win2"));
        List<Boolean> reports = new ArrayList<>();

        onFx(() -> primary.prepareExit(reports::add));

        /* past the 2 s cap: a second report would land here */
        Thread.sleep(2500);
        onFx(() -> {
        });
        assertThat(onFx(() -> primary.getSupport().isExiting())).isTrue();
        assertThat(onFx(() -> List.copyOf(reports))).containsExactly(true);

        /* the check comes first, so the secondary window rejects off the FX thread, too */
        assertThatThrownBy(() -> secondary.prepareExit((ready) -> {
        })).isInstanceOf(IllegalStateException.class);
    }


    @Test
    void aDamagedHeightCountsAsNoPlacement()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        props.setIntProperty(PREFIX, "x", 100);
        props.setIntProperty(PREFIX, "y", 100);
        props.setIntProperty(PREFIX, "width", 1792);
        props.setIntProperty(PREFIX, "height", -1048);

        assertThat(ConfigurationPersistenceManager.readPlacement(props, "set1", "win1")).isNull();
    }
}
