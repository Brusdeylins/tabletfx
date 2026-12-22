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
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * Two primary windows, each with its own support and one secondary window: every group lists exactly its own
 * two windows — no window list is shared across the JVM.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class TabletPaneWindowGroupTest
{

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


    private TabletPane newPrimary()
    {
        TabletPane pane = new TabletPane(new TabletEnvironment(
                "test", Color.BLACK, new InMemoryConfigStore(), new PlainTablet.Factory(), null, null, null, null));
        primaries.add(pane);
        return pane;
    }


    @Test
    void everyGroupListsExactlyItsOwnWindows()
    {
        onFx(() -> {
            TabletPane first = newPrimary();
            TabletPane second = newPrimary();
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
        TabletPane first = onFx(() -> newPrimary());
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
}
