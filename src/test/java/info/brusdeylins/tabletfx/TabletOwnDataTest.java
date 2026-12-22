/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import info.brusdeylins.tabletfx.TabletConfig.Scope;
import info.brusdeylins.tabletfx.WindowGroupHost.RecordingTablet;
import java.io.IOException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;


/**
 * What a tablet keeps for itself beside its UI: its properties, its title and its FXML files.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class TabletOwnDataTest
{
    private WindowGroupHost host;
    private RecordingTablet tablet;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @BeforeEach
    void open()
    {
        host = new WindowGroupHost().show();
        tablet = host.open(new RecordingTablet());
    }


    @AfterEach
    void close()
    {
        host.close();
    }


    @Test
    void theKeysOfTheFrameworkAreNotTheTablets()
    {
        onFx(() -> {
            assertThatThrownBy(() -> tablet.setStringProperty(Scope.INSTANCE, "title", "mine"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("title");
            assertThatThrownBy(() -> tablet.removeProperty(Scope.INSTANCE, "app-type"))
                    .isInstanceOf(IllegalArgumentException.class);
            tablet.setStringProperty(Scope.CLASS, "title", "shared");
            assertThat(tablet.getStringProperty(Scope.CLASS, "title", null)).isEqualTo("shared");
        });
        assertThat(host.store.getStringProperty("tab." + tablet.getId(), "title", null)).isEqualTo("Chart");
    }


    @Test
    void anEmptyTitleIsBackAfterARestart()
    {
        onFx(() -> tablet.setTitle(null));

        WindowGroupHost restarted = new WindowGroupHost((store) -> {
            store.setStringProperty("tab." + tablet.getId(), "app-type", "chart");
            store.setStringProperty("tab." + tablet.getId(), "title",
                    host.store.getStringProperty("tab." + tablet.getId(), "title", null));
        });
        RecordingTablet restored = new RecordingTablet();
        String displayId = restarted.currentDisplayId();
        onFx(() -> restarted.pane.getLayoutStore().addTabletID(displayId, "win1", tablet.getId()));
        restarted.prepare(restored);
        restarted.show();
        String title = onFx(restored::getTitle);
        restarted.close();

        assertThat(title).isEmpty();
    }


    @Test
    void aMissingFxmlFileIsNamed()
    {
        for (String path : new String[]{"missing.fxml", "/info/brusdeylins/tabletfx/missing.fxml"})
            assertThatThrownBy(() -> tablet.loadFXML(path)).isInstanceOf(IOException.class)
                    .hasMessageContaining(path);
    }


    @Test
    void aClosedTabletHearsNoVisibility()
    {
        onFx(() -> host.stage.hide());
        int calls = tablet.calls.size();

        onFx(() -> {
            host.pane.takeOff(tablet.getTab());
            tablet.refreshTabShown();
        });

        assertThat(tablet.calls).hasSize(calls).last().isEqualTo("onDeinit");
    }
}
