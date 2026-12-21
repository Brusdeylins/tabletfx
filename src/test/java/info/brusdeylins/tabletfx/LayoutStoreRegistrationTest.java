/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * The window lists of {@link LayoutStore} per display setup: an application is registered in the one
 * window it opens in, and a display change that keeps it in its window lists it there for the new setup — the
 * layouts of the other setups stay as they are.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class LayoutStoreRegistrationTest
{

    /** Two setups, each with win1; app1 is listed by set1 only. */
    private static InMemoryConfigStore twoSetups()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        props.setStringProperty("tab", "set-ids", "set1,set2");
        props.setStringProperty("tab.set1", "win-ids", "win1");
        props.setStringProperty("tab.set2", "win-ids", "win1");
        props.setStringProperty("tab", "app-ids", "app1");
        props.setStringProperty("tab.set1.win1", "app-ids", "app1");
        return props;
    }


    @Test
    void aNewApplicationIsListedInItsWindowOfItsSetupOnly()
    {
        InMemoryConfigStore props = twoSetups();

        new LayoutStore(props).addApplicationID("set1", "win2", "app2");

        assertThat(props.getStringProperty("tab", "app-ids", null)).isEqualTo("app1,app2");
        assertThat(props.getStringProperty("tab.set1.win2", "app-ids", null)).isEqualTo("app2");
        assertThat(props.getStringProperty("tab.set1.win1", "app-ids", null)).isEqualTo("app1");
        assertThat(props.getStringProperty("tab.set2.win1", "app-ids", null)).as("the other setup unchanged")
                .isNull();
    }


    @Test
    void aMoveWithinTheSameWindowListsTheApplicationForASetupThatDidNotListIt()
    {
        InMemoryConfigStore props = twoSetups();

        new LayoutStore(props).moveApplicationID("set2", "win1", "win1", "app1");

        assertThat(props.getStringProperty("tab.set2.win1", "app-ids", null)).isEqualTo("app1");
        assertThat(props.getStringProperty("tab.set1.win1", "app-ids", null)).isEqualTo("app1");
    }
}
