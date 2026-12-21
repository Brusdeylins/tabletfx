/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.RejectedExecutionException;
import javafx.geometry.Rectangle2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The window placements of two window groups stay apart: each {@link DisplaySupport} owns its persistence
 * manager, so a flush of one group never writes a window of the other into its store, and the shutdown of one
 * group leaves the other one saving.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class ConfigurationPersistenceGroupTest
{

    private static final String SECTION = "tab.set1.win1";


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    /* The window win1 of display setup set1, normal at 1792 × 1048. */
    private static ConfigurationPersistenceManager.WindowConfiguration window()
    {
        return new ConfigurationPersistenceManager.WindowConfiguration(
                "set1", "win1", new WindowPlacement(new Rectangle2D(100, 100, 1792, 1048), false, false));
    }


    @Test
    void eachGroupWritesItsOwnWindowsOnly_andOutlivesTheShutdownOfAnother()
    {
        InMemoryConfigStore storeA = new InMemoryConfigStore();
        InMemoryConfigStore storeB = new InMemoryConfigStore();
        LayoutStore layoutA = new LayoutStore(storeA);
        LayoutStore layoutB = new LayoutStore(storeB);
        DisplaySupport groupA = onFx(() -> new DisplaySupport());
        DisplaySupport groupB = onFx(() -> new DisplaySupport());
        try {
            groupA.persistence().scheduleWindowConfigSave(window(), layoutA);

            groupB.persistence().flushPendingConfigurations(layoutB);
            assertThat(storeB.getStringProperty(SECTION, "width", "NONE"))
                    .as("group B's flush leaves group A's window alone").isEqualTo("NONE");

            groupA.persistence().flushPendingConfigurations(layoutA);
            assertThat(storeA.getStringProperty(SECTION, "width", "NONE"))
                    .as("group A's flush writes its window into its own store").isEqualTo("1792");

            /* off the FX thread: the shutdown waits for the DisplayMonitor and the persistence threads to end */
            groupA.shutdown();

            assertThatThrownBy(() -> groupA.persistence().scheduleWindowConfigSave(window(), layoutA))
                    .as("the shutdown of a group ends its own persistence manager")
                    .isInstanceOf(RejectedExecutionException.class);

            assertThatCode(() -> groupB.persistence().scheduleWindowConfigSave(window(), layoutB))
                    .as("group A's shutdown leaves group B's executor running").doesNotThrowAnyException();
            assertThat(groupB.persistence().getPendingConfigurationCount()).isEqualTo(1);
            groupB.persistence().flushPendingConfigurations(layoutB);
            assertThat(storeB.getStringProperty(SECTION, "width", "NONE")).isEqualTo("1792");
        } finally {
            groupA.shutdown();
            groupB.shutdown();
        }
    }
}
