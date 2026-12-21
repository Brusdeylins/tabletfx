/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Whether a tab is on display: selected in its pane AND its window not minimised — a minimised window
 * shows none of its tabs, so its charts load behind the shown ones.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class AbstractTabletTabShownTest
{

    /* An app recording every visibility delivered to it. */
    private static final class RecordingApp extends AbstractTablet
    {
        private final List<Boolean> deliveries = new ArrayList<>();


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
        }


        @Override
        public void onDisplayChange()
        {
        }


        @Override
        protected void onTabShownChanged(boolean shown)
        {
            deliveries.add(shown);
        }
    }


    private static final TabletFactory RECORDING = new TabletFactory() {
        @Override
        public Tablet createApplicationInstance(String applicationType)
        {
            return new RecordingApp();
        }


        @Override
        public Node createApplicationIcon(String applicationType)
        {
            return new Label(applicationType);
        }
    };


    private TabletPane pane;
    private Stage stage;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void closeWindow()
    {
        onFx(() -> {
            if (stage != null)
                stage.hide();
            if (pane != null)
                pane.getSupport().shutdown();
        });
    }


    @Test
    void aTabIsShownOnlyWhileSelected_inAWindowNotMinimised()
    {
        assertThat(AbstractTablet.tabShown(true, false)).isTrue();
        assertThat(AbstractTablet.tabShown(true, true)).isFalse();
        assertThat(AbstractTablet.tabShown(false, false)).isFalse();
        assertThat(AbstractTablet.tabShown(false, true)).isFalse();
    }


    /* The pane's stage listener turns minimise and restore into one delivery each, to the selected tab only. */
    @Test
    void minimisingTheWindowHidesItsSelectedTab_onceAndOnlyIt()
    {
        onFx(() -> {
            pane = new TabletPane(new TabletEnvironment("test", Color.BLACK, new InMemoryConfigStore(), RECORDING, null,
                    null, null, null));
            /* the window is set but never shown: setIconified only sets the property without a peer */
            stage = new Stage();
            stage.setScene(new Scene(pane));

            /* init delivers the unselected state, the selection on adding the tab the shown one */
            RecordingApp shown = (RecordingApp) pane.openApplication("chart", "Chart");
            assertThat(shown.deliveries).containsExactly(false, true);
            RecordingApp behind = (RecordingApp) pane.openApplication("chart", "Behind");
            pane.getSelectionModel().select(shown.getTab());
            assertThat(shown.deliveries).last().isEqualTo(true);
            assertThat(behind.deliveries).last().isEqualTo(false);
            shown.deliveries.clear();
            behind.deliveries.clear();

            stage.setIconified(true);
            assertThat(shown.deliveries).as("minimised: the selected tab hides once").containsExactly(false);

            /* no change, no delivery: the same state again, a direct re-derivation, a selection behind the minimise */
            stage.setIconified(true);
            shown.refreshTabShown();
            behind.refreshTabShown();
            pane.getSelectionModel().select(behind.getTab());
            pane.getSelectionModel().select(shown.getTab());
            assertThat(shown.deliveries).containsExactly(false);

            stage.setIconified(false);
            assertThat(shown.deliveries).as("restored: the selected tab shows once").containsExactly(false, true);
            assertThat(behind.deliveries).as("the tab behind never shows").isEmpty();
        });
    }
}
