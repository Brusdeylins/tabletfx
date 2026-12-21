/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * Two primary windows, each with its own support and one secondary window: every group lists exactly its own
 * two windows — no window list is shared across the JVM. Closing a primary window closes each of its windows
 * once.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class TabletPaneWindowGroupTest
{

    /* An app counting how often it was deinitialised. */
    private static final class CountingApp extends AbstractTablet
    {
        private final AtomicInteger deinits = new AtomicInteger();


        @Override
        public void createUI(Tab tab)
        {
            tab.setContent(new Label("content"));
        }


        @Override
        public void onInit()
        {
        }


        @Override
        public void onDeinit(boolean appGettingDestroyed)
        {
            deinits.incrementAndGet();
        }


        @Override
        public void onDisplayChange()
        {
        }
    }


    private static final TabletFactory COUNTING = new TabletFactory() {
        @Override
        public Tablet createApplicationInstance(String applicationType)
        {
            return new CountingApp();
        }


        @Override
        public Node createApplicationIcon(String applicationType)
        {
            return new Label(applicationType);
        }
    };


    /* Every primary window a test created — its support runs a monitor thread until it is shut down. */
    private final List<TabletPane> primaries = new CopyOnWriteArrayList<>();


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void shutdownSupports()
    {
        for (TabletPane primary : primaries)
            primary.getSupport().shutdown();
    }


    private TabletPane newPrimary(TabletFactory factory)
    {
        TabletPane pane = new TabletPane(new TabletEnvironment(
                "test", Color.BLACK, new InMemoryConfigStore(), factory, null, null, null, null));
        primaries.add(pane);
        return pane;
    }


    @Test
    void everyGroupListsExactlyItsOwnWindows()
    {
        onFx(() -> {
            TabletPane first = newPrimary(new PlainTabApp.Factory());
            TabletPane second = newPrimary(new PlainTabApp.Factory());
            TabletPane firstSecondary = first.newSecondaryPane("win2");
            TabletPane secondSecondary = second.newSecondaryPane("win2");

            assertThat(first.getSupport()).isNotSameAs(second.getSupport());
            assertThat(first.windows()).containsExactly(first, firstSecondary);
            assertThat(second.windows()).containsExactly(second, secondSecondary);
            assertThat(firstSecondary.windows()).containsExactly(first, firstSecondary);
        });
    }


    @Test
    void aSecondaryWindowSavesItsPlacementThroughTheManagerOfItsGroup()
    {
        TabletPane first = onFx(() -> newPrimary(new PlainTabApp.Factory()));
        TabletPane secondary = onFx(() -> first.newSecondaryPane("win2"));
        ConfigurationPersistenceManager groupManager = first.getSupport().persistence();

        onFx(() -> {
            Stage stage = new Stage();
            stage.setX(100);
            stage.setY(100);
            stage.setWidth(640);
            stage.setHeight(480);
            secondary.placement().attach(stage);
            secondary.placement().saveSoon();
        });

        assertThat(secondary.getSupport().persistence()).isSameAs(groupManager);
        assertThat(groupManager.getPendingConfigurationCount())
                .as("the placement of the secondary window is pending in its group's manager")
                .isEqualTo(1);
    }


    @Test
    void aClosingSecondaryWindowLeavesItsGroup()
    {
        onFx(() -> {
            TabletPane first = newPrimary(new PlainTabApp.Factory());
            TabletPane closing = first.newSecondaryPane("win2");
            TabletPane staying = first.newSecondaryPane("win3");

            closing.fireWindowClosingEventsForTest(true);

            assertThat(first.windows()).containsExactly(first, staying);
        });
    }


    @Test
    void closingThePrimaryWindowClosesItselfAndEverySecondaryOnce()
    {
        TabletPane primary = onFx(() -> newPrimary(COUNTING));
        TabletPane secondary = onFx(() -> primary.newSecondaryPane("win2"));
        CountingApp primaryApp = onFx(() -> (CountingApp) primary.openApplication("chart", "primary"));
        CountingApp secondaryApp = onFx(() -> (CountingApp) secondary.openApplication("chart", "secondary"));
        onFx(() -> {
            new Stage().setScene(new Scene(primary));
            new Stage().setScene(new Scene(secondary));
        });

        onFx(() -> primary.fireWindowClosingEventsForTest(false));

        // The secondary window closes in a deferred FX task; each barrier runs behind one more of them
        for (int pulse = 0; pulse < 3; pulse++)
            onFx(() -> {
            });

        assertThat(primaryApp.deinits)
                .as("the primary window closes once, not again as a member of its group")
                .hasValue(1);
        assertThat(secondaryApp.deinits).as("the secondary window closes once").hasValue(1);
        assertThat(onFx(() -> primary.windows())).containsExactly(primary);
    }


    @Test
    void aSecondaryWindowClosedByTheQuitRequestClosesOnce()
    {
        TabletPane primary = onFx(() -> newPrimary(COUNTING));
        TabletPane secondary = onFx(() -> primary.newSecondaryPane("win2"));
        CountingApp primaryApp = onFx(() -> (CountingApp) primary.openApplication("chart", "primary"));
        CountingApp secondaryApp = onFx(() -> (CountingApp) secondary.openApplication("chart", "secondary"));
        Stage secondaryStage = onFx(() -> {
            new Stage().setScene(new Scene(primary));
            Stage stage = new Stage();
            stage.setScene(new Scene(secondary));
            return stage;
        });

        // Cmd+Q: the primary closes first and marks the group exiting, then the toolkit asks the secondary to close
        onFx(() -> {
            primary.fireWindowClosingEventsForTest(false);
            secondaryStage.fireEvent(new WindowEvent(secondaryStage, WindowEvent.WINDOW_CLOSE_REQUEST));
        });

        // The primary's deferred close of the secondary runs behind the request; each barrier runs behind one more task
        for (int pulse = 0; pulse < 3; pulse++)
            onFx(() -> {
            });

        assertThat(primaryApp.deinits).as("the primary window closes once").hasValue(1);
        assertThat(secondaryApp.deinits)
                .as("the secondary window closes once, not again in the primary's deferred close")
                .hasValue(1);
    }
}
