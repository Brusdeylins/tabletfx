/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;


/**
 * The placement of a window on display: the one of another display setup reaches a fullscreen or maximized window, a
 * short absence of a screen moves no window for good, and a quit the host asks the user about keeps the fullscreen
 * state.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class WindowPlacementOnDisplayTest
{
    private static final Duration PATIENCE = Duration.ofSeconds(12);

    private WindowGroupHost host;
    private Rectangle2D here;
    private Rectangle2D there;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @BeforeEach
    void bounds()
    {
        Rectangle2D visual = onFx(() -> Screen.getPrimary().getVisualBounds());
        double x = Math.floor(visual.getMinX());
        double y = Math.floor(visual.getMinY());
        here = new Rectangle2D(x + 60, y + 60, 500, 400);
        there = new Rectangle2D(x + 200, y + 150, 640, 420);
    }


    @AfterEach
    void closeWindow()
    {
        onFx(() -> {
            host.stage.setOnCloseRequest(null);
            host.stage.setFullScreen(false);
        });
        host.close();
    }


    private void await(String what, BooleanSupplier condition) throws InterruptedException
    {
        long end = System.nanoTime() + PATIENCE.toNanos();
        while (!onFx(condition::getAsBoolean)) {
            assertThat(System.nanoTime() < end).as(what + ", the window: " + onFx(this::state)).isTrue();
            Thread.sleep(50);
        }
    }


    private String state()
    {
        Stage stage = host.stage;
        return stage.getX() + "," + stage.getY() + " " + stage.getWidth() + "x" + stage.getHeight() + " maximized "
                + stage.isMaximized() + " fullscreen " + stage.isFullScreen();
    }


    private void persist(String displayId, WindowPlacement placement)
    {
        host.pane.getSupport().persistence().persistWindowConfigurationNow(
                new ConfigurationPersistenceManager.WindowConfiguration(displayId, "win1", placement),
                host.pane.getLayoutStore());
    }


    private static boolean fillsScreen(Stage stage)
    {
        Rectangle2D visual = Screen.getPrimary().getVisualBounds();
        return stage.getWidth() >= visual.getWidth() - 8 && stage.getHeight() >= visual.getHeight() - 8;
    }


    /* What the window is saved with now. The macOS toolkit reports no reliable bounds after un-maximizing. */
    private WindowPlacement saved(TabletPane pane, Stage stage)
    {
        onFx(() -> pane.placement().persistNow(stage));
        return ConfigurationPersistenceManager.readPlacement(host.store, host.currentDisplayId(), pane.getWindowId());
    }


    private boolean at(Rectangle2D bounds)
    {
        Stage stage = host.stage;
        return Math.abs(stage.getX() - bounds.getMinX()) < 2 && Math.abs(stage.getY() - bounds.getMinY()) < 2
                && Math.abs(stage.getWidth() - bounds.getWidth()) < 2
                && Math.abs(stage.getHeight() - bounds.getHeight()) < 2;
    }


    /* A window shown with {@code now} takes over the placement {@code next} of another setup. */
    private void take(WindowPlacement now, WindowPlacement next) throws InterruptedException
    {
        host = new WindowGroupHost();
        persist(host.currentDisplayId(), now);
        persist("set77", next);
        host.show();
        Thread.sleep(2500);
        CountDownLatch done = new CountDownLatch(1);
        onFx(() -> {
            host.pane.placement().suspend(true);
            host.pane.placement().reapply(host.stage, "set77", done::countDown);
        });
        assertThat(done.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
    }


    @Test
    @EnabledOnOs(OS.MAC)
    void aMaximizedWindowTakesTheNormalPlaceOfAnotherSetup() throws InterruptedException
    {
        take(new WindowPlacement(here, true, false), new WindowPlacement(there, false, false));

        await("normal bounds of the new setup", () -> at(there));
        assertThat(onFx(() -> host.stage.isMaximized())).isFalse();
    }


    @Test
    @EnabledOnOs(OS.MAC)
    void aMaximizedWindowStaysMaximizedOverTheNormalBoundsOfAnotherSetup() throws InterruptedException
    {
        take(new WindowPlacement(here, true, false), new WindowPlacement(there, true, false));

        await("filling the screen", () -> fillsScreen(host.stage));
        Thread.sleep(1000);
        assertThat(saved(host.pane, host.stage)).isEqualTo(new WindowPlacement(there, true, false));
    }


    @Test
    @EnabledOnOs(OS.MAC)
    void aFullscreenWindowStaysFullscreenOverTheNormalBoundsOfAnotherSetup() throws InterruptedException
    {
        take(new WindowPlacement(here, false, true), new WindowPlacement(there, false, true));

        await("fullscreen", () -> host.stage.isFullScreen()
                && host.stage.getWidth() >= Screen.getPrimary().getBounds().getWidth());
        Thread.sleep(1500);
        onFx(() -> host.stage.setFullScreen(false));
        await("normal bounds of the new setup", () -> at(there));
    }


    /** A secondary window is on display before its placement is restored. */
    @Test
    @EnabledOnOs(OS.MAC)
    void aMaximizedSecondaryWindowIsRestoredOverItsNormalBounds() throws InterruptedException
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        host.pane.getSupport().persistence().persistWindowConfigurationNow(
                new ConfigurationPersistenceManager.WindowConfiguration(displayId, "win2",
                        new WindowPlacement(there, true, false)),
                host.pane.getLayoutStore());
        onFx(() -> {
            host.store.setStringProperty("tab.app1", "app-type", "chart");
            host.pane.getLayoutStore().addTabletID(displayId, "win2", "app1");
        });
        host.show();
        Stage second = (Stage) onFx(() -> host.pane.windows().get(1).getScene().getWindow());

        await("filling the screen", () -> fillsScreen(second));
        Thread.sleep(1000);
        assertThat(saved(onFx(() -> host.pane.windows().get(1)), second))
                .isEqualTo(new WindowPlacement(there, true, false));
    }


    /** The window is not open yet when the setup it is fullscreen in comes back. */
    @Test
    @EnabledOnOs(OS.MAC)
    void aSecondaryWindowReopenedInFullscreenCoversItsScreen() throws InterruptedException
    {
        host = new WindowGroupHost().show();
        String displayId = host.displayId("second");
        String moving = host.open(new WindowGroupHost.RecordingTablet()).getId();
        host.pane.getSupport().persistence().persistWindowConfigurationNow(
                new ConfigurationPersistenceManager.WindowConfiguration(displayId, "win2",
                        new WindowPlacement(there, false, true)),
                host.pane.getLayoutStore());
        onFx(() -> host.pane.getLayoutStore().moveTabletID(displayId, "win1", "win2", moving));

        onFx(() -> host.changeDisplays("second"));
        await("the second window", () -> host.pane.windows().size() == 2);

        // no longer than needed: the toolkit may report the real screens anew, and the group follows them
        Stage second = (Stage) onFx(() -> host.pane.windows().get(1).getScene().getWindow());
        await("the second window covers its screen", () -> second.isFullScreen()
                && second.getWidth() >= Screen.getPrimary().getBounds().getWidth());
        onFx(() -> second.setFullScreen(false));
    }


    /** The screens are back before the monitor thread confirms their change, or even looks. */
    @Test
    void aShortAbsenceOfAScreenLeavesTheWindowsInTheirPlace() throws InterruptedException
    {
        host = new WindowGroupHost();
        persist(host.currentDisplayId(), new WindowPlacement(here, false, false));
        host.show();
        host.open(new WindowGroupHost.RecordingTablet());
        Thread.sleep(1000);
        DisplaySupport support = host.pane.getSupport();
        String setup = support.getLastDisplaySetupHash();

        onFx(() -> {
            support.displaySetupChanged(new DisplaySupport.DisplaySnapshot(List.of(), "for a moment"));
            host.stage.setX(there.getMinX());
            host.stage.setY(there.getMinY());
            support.displaySetupChanged(new DisplaySupport.DisplaySnapshot(List.of(), setup));
            assertThat(support.isConfigurationFrozen()).isTrue();
        });

        await("back in place", () -> at(here) && !support.isConfigurationFrozen());
        assertThat(support.getLastDisplaySetupHash()).isEqualTo(setup);
    }


    /** Cmd+Q in fullscreen: the toolkit leaves it, then asks; the host asks the user, who agrees after a while. */
    @Test
    void aQuitTheHostAsksTheUserAboutKeepsTheFullscreenState() throws InterruptedException
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        Rectangle2D screen = onFx(() -> Screen.getPrimary().getBounds());
        onFx(() -> {
            host.stage = new Stage();
            host.stage.setScene(new Scene(host.pane));
            host.pane.placement().applyPlacement(host.stage, new WindowPlacement(here, false, false));
            host.stage.setFullScreen(true);
            set(screen);
            host.stage.setOnCloseRequest(Event::consume);
        });
        Thread.sleep(1000);
        onFx(() -> {
            host.stage.setFullScreen(false);
            host.stage.fireEvent(new WindowEvent(host.stage, WindowEvent.WINDOW_CLOSE_REQUEST));
            set(here);
        });
        Thread.sleep(1000);

        onFx(() -> host.pane.prepareExit((ready) -> {
        }));
        WindowGroupHost.drainFx();

        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win1"))
                .isEqualTo(new WindowPlacement(here, false, true));
    }


    /** The same with a real fullscreen exit, whose nested event loop outlasts the settling of a window. */
    @Test
    @EnabledOnOs(OS.MAC)
    void aQuitOutOfRealFullscreenKeepsTheFullscreenState() throws InterruptedException
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        persist(displayId, new WindowPlacement(here, false, true));
        host.show();
        await("fullscreen", () -> host.stage.isFullScreen()
                && host.stage.getWidth() >= Screen.getPrimary().getBounds().getWidth());
        Thread.sleep(2500);
        onFx(() -> {
            host.stage.setOnCloseRequest(Event::consume);
            host.stage.setFullScreen(false);
            host.stage.fireEvent(new WindowEvent(host.stage, WindowEvent.WINDOW_CLOSE_REQUEST));
        });
        Thread.sleep(1500);

        onFx(() -> host.pane.prepareExit((ready) -> {
        }));
        WindowGroupHost.drainFx();

        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win1"))
                .isEqualTo(new WindowPlacement(here, false, true));
    }


    /** The user keeps the application open and moves the window: the later exit saves that place. */
    @Test
    void aWindowMovedAfterARefusedQuitIsSavedWhereItIs() throws InterruptedException
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        Rectangle2D screen = onFx(() -> Screen.getPrimary().getBounds());
        onFx(() -> {
            host.stage = new Stage();
            host.stage.setScene(new Scene(host.pane));
            host.pane.placement().applyPlacement(host.stage, new WindowPlacement(here, false, true));
            set(screen);
            host.stage.setOnCloseRequest(Event::consume);
        });
        Thread.sleep(1000);
        onFx(() -> {
            host.stage.setFullScreen(false);
            host.stage.fireEvent(new WindowEvent(host.stage, WindowEvent.WINDOW_CLOSE_REQUEST));
            set(here);
        });
        Thread.sleep(1000);
        onFx(() -> set(there));
        Thread.sleep(1000);

        onFx(() -> host.pane.prepareExit((ready) -> {
        }));
        WindowGroupHost.drainFx();

        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win1"))
                .isEqualTo(new WindowPlacement(there, false, false));
    }


    /** The user keeps the application open and works on in the window as it is: the quit is history. */
    @Test
    void anExitLongAfterARefusedQuitSavesTheWindowAsItIs() throws Exception
    {
        host = new WindowGroupHost();
        String displayId = host.currentDisplayId();
        Rectangle2D screen = onFx(() -> Screen.getPrimary().getBounds());
        onFx(() -> {
            host.stage = new Stage();
            host.stage.setScene(new Scene(host.pane));
            host.pane.placement().applyPlacement(host.stage, new WindowPlacement(here, false, true));
            set(screen);
            host.stage.setOnCloseRequest(Event::consume);
        });
        Thread.sleep(1000);
        onFx(() -> {
            host.stage.setFullScreen(false);
            host.stage.fireEvent(new WindowEvent(host.stage, WindowEvent.WINDOW_CLOSE_REQUEST));
            set(here);
        });
        Thread.sleep(1000);
        Field asked = WindowPlacementTracker.class.getDeclaredField("quitAskedAt");
        asked.setAccessible(true);
        asked.setLong(host.pane.placement(), System.nanoTime() - Duration.ofMinutes(3).toNanos());

        onFx(() -> host.pane.prepareExit((ready) -> {
        }));
        WindowGroupHost.drainFx();

        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win1"))
                .isEqualTo(new WindowPlacement(here, false, false));
    }


    /** The toolkit can block for good when it closes a fullscreen window while another one repaints. */
    @Test
    @EnabledOnOs(OS.MAC)
    void aFullscreenWindowLosingItsLastTabClosesWhileAnotherOneRepaints() throws InterruptedException
    {
        host = new WindowGroupHost().show();
        WindowGroupHost.RecordingTablet moved = new WindowGroupHost.RecordingTablet();
        TabletPane second = host.openSecondary("win2", moved);
        Stage stage = (Stage) onFx(() -> second.getScene().getWindow());
        repaint();
        onFx(() -> stage.setFullScreen(true));
        Thread.sleep(2500);

        CountDownLatch closed = new CountDownLatch(1);
        Platform.runLater(() -> {
            second.getTabs().remove(moved.getTab());
            second.checkEmptyAndClose();
            closed.countDown();
        });

        assertThat(closed.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).as("closed").isTrue();
        assertThat(onFx(stage::isShowing)).isFalse();
    }


    /** A secondary window in fullscreen closes with the primary one and is fullscreen again on the next start. */
    @Test
    @EnabledOnOs(OS.MAC)
    void aFullscreenSecondaryWindowClosesWithThePrimaryOne() throws InterruptedException
    {
        host = new WindowGroupHost().show();
        String displayId = host.currentDisplayId();
        TabletPane second = host.openSecondary("win2", new WindowGroupHost.RecordingTablet());
        Stage stage = (Stage) onFx(() -> second.getScene().getWindow());
        repaint();
        onFx(() -> stage.setFullScreen(true));
        Thread.sleep(2500);
        assertThat(onFx(stage::isFullScreen)).isTrue();

        CountDownLatch closed = new CountDownLatch(1);
        Platform.runLater(() -> {
            host.stage.hide();
            Platform.runLater(closed::countDown);
        });

        assertThat(closed.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).as("closed").isTrue();
        await("the second window closes", () -> !stage.isShowing());
        assertThat(ConfigurationPersistenceManager.readPlacement(host.store, displayId, "win2").fullscreen()).isTrue();
    }


    /* Keeps the primary window busy with repainting. */
    private void repaint()
    {
        onFx(() -> {
            FadeTransition fade = new FadeTransition(javafx.util.Duration.millis(300), host.pane);
            fade.setToValue(0.5);
            fade.setAutoReverse(true);
            fade.setCycleCount(Animation.INDEFINITE);
            fade.play();
        });
    }


    /** The monitors of a dock appear one by one: the next change comes while the window still leaves fullscreen. */
    @Test
    @EnabledOnOs(OS.MAC)
    void aSecondPlacingWhileTheWindowLeavesFullscreenWins() throws InterruptedException
    {
        host = new WindowGroupHost();
        persist(host.currentDisplayId(), new WindowPlacement(here, false, true));
        persist("set77", new WindowPlacement(new Rectangle2D(here.getMinX() + 300, here.getMinY() + 200, 700, 450),
                false, false));
        persist("set78", new WindowPlacement(there, false, false));
        host.show();
        await("fullscreen", () -> host.stage.isFullScreen()
                && host.stage.getWidth() >= Screen.getPrimary().getBounds().getWidth());
        Thread.sleep(2500);

        WindowPlacementTracker placement = host.pane.placement();
        List<String> events = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        onFx(() -> {
            placement.suspend(true);
            Platform.runLater(() -> {
                events.add("second placing");
                placement.reapply(host.stage, "set78", () -> {
                    events.add("in place " + at(there));
                    done.countDown();
                });
            });
            placement.reapply(host.stage, "set77", () -> events.add("overtaken"));
            events.add("first placing left");
        });

        assertThat(done.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        Thread.sleep(1500);
        assertThat(events).containsExactly("second placing", "first placing left", "in place true");
        assertThat(onFx(() -> at(there))).as(onFx(this::state)).isTrue();
    }


    private void set(Rectangle2D bounds)
    {
        host.stage.setX(bounds.getMinX());
        host.stage.setY(bounds.getMinY());
        host.stage.setWidth(bounds.getWidth());
        host.stage.setHeight(bounds.getHeight());
    }
}
