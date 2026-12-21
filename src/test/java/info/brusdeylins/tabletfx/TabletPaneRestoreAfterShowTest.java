/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import javafx.scene.Scene;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The primary window restores its group behind its first show, never against the hidden stage: the
 * show runs CSS and layout over the whole scene graph at once, so an application restored before it would load that
 * single pass. The startup observer counts the applications already in place at the show.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class TabletPaneRestoreAfterShowTest
{
    /* FX event-queue rounds that let a queued restore start and step through one application */
    private static final int ROUNDS = 10;

    private final InMemoryConfigStore props = new InMemoryConfigStore();

    /* the host's startup trace: the applications in place at the show */
    private final AtomicLong atShow = new AtomicLong();
    private final StartupObserver observer = new StartupObserver() {
        @Override
        public void tabletAtShow()
        {
            atShow.incrementAndGet();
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
            pane.getSupport().shutdown();
        });
    }


    /** A primary window whose persisted layout lists one application, on a stage that is not shown yet. */
    private void attachToHiddenStage()
    {
        onFx(() -> {
            pane = new TabletPane(new TabletEnvironment("test", Color.BLACK, props, new PlainTabApp.Factory(), null,
                    observer, null, null));
            String displayId = "set" + pane.getAppPropertyManager()
                    .getDisplayIdForHash(pane.getSupport().getLastDisplaySetupHash());
            props.setStringProperty("tab", "set-ids", displayId);
            props.setStringProperty("tab." + displayId, "win-ids", "win1");
            props.setStringProperty("tab", "app-ids", "app1");
            props.setStringProperty("tab." + displayId + ".win1", "app-ids", "app1");
            props.setStringProperty("tab.app1", "app-type", "chart");
            props.setStringProperty("tab.app1", "title", "Chart ES");
            stage = new Stage();
            stage.setScene(new Scene(pane));
        });
    }


    /* the titles of the application tabs — the skin adds its plus tab once the window shows */
    private List<String> applicationTitles()
    {
        return onFx(() -> pane.getTabs().stream()
                .filter((tab) -> tab.getUserData() instanceof Tablet)
                .map(Tab::getText)
                .toList());
    }


    /* every task queued on the FX thread before each round has run */
    private static void drainFx()
    {
        for (int round = 0; round < ROUNDS; round++)
            onFx(() -> {
            });
    }


    @Test
    void nothingRestoresAgainstTheHiddenStageAndTheRestoreFollowsTheShow()
    {
        attachToHiddenStage();
        drainFx();
        assertThat(applicationTitles()).as("no application before the show").isEmpty();

        long atShowBefore = atShow.get();
        onFx(stage::show);
        drainFx();

        assertThat(atShow.get() - atShowBefore)
                .as("the show met no restored application").isZero();
        assertThat(applicationTitles()).as("the restore ran behind the show").containsExactly("Chart ES");
    }


    @Test
    void theTraceCountsTheApplicationsInPlaceAtTheShow()
    {
        attachToHiddenStage();
        onFx(() -> pane.openApplication("help", "Help"));

        long atShowBefore = atShow.get();
        onFx(stage::show);

        assertThat(atShow.get() - atShowBefore).isEqualTo(1);
    }
}
