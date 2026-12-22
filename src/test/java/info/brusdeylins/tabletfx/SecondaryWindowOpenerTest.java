/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * What {@link SecondaryWindowOpener} gives a new window: the host's scene fill, else the fill of the scene the window
 * opens from, and the icons of that window. A window that does not open leaves its group.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class SecondaryWindowOpenerTest
{

    /* Every primary window a test created — its support runs a monitor thread until it is shut down. */
    private final List<TabletPane> primaries = new CopyOnWriteArrayList<>();

    /* Every window a test opened — hidden again, so no stage outlives its test. */
    private final List<Stage> opened = new CopyOnWriteArrayList<>();


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void cleanUp()
    {
        onFx(() -> opened.forEach(Stage::hide));
        for (TabletPane primary : primaries)
            primary.getSupport().shutdown();
    }


    /* Opens a secondary window of a primary pane with the given host fill, from a source scene filled BLUE. */
    private Paint openedSceneFill(Supplier<Paint> sceneFill)
    {
        return onFx(() -> {
            TabletFactory factory = new PlainTablet.Factory();
            TabletEnvironment environment = new TabletEnvironment(
                    "test", Color.BLACK, new InMemoryConfigStore(), factory, null, null, sceneFill, null);
            TabletPane primary = new TabletPane(environment);
            primaries.add(primary);
            Scene source = new Scene(new Label("source"), Color.BLUE);

            Stage stage = SecondaryWindowOpener.open(primary.newSecondaryPane("win2"), source, (shown) -> {
            });
            opened.add(stage);
            return stage.getScene().getFill();
        });
    }


    @Test
    void theHostsFillIsTheFillOfTheOpenedScene()
    {
        assertThat(openedSceneFill(() -> Color.RED)).isEqualTo(Color.RED);
    }


    @Test
    void withoutHostFillTheOpenedSceneTakesTheFillOfTheSourceScene()
    {
        assertThat(openedSceneFill(null)).isEqualTo(Color.BLUE);
    }


    @Test
    void aNewWindowTakesTheIconsOfTheWindowItOpensFrom()
    {
        WindowGroupHost host = new WindowGroupHost().show();
        try {
            Image icon = new WritableImage(16, 16);
            onFx(() -> host.stage.getIcons().add(icon));
            TabletPane secondary = host.openSecondary("win2", new WindowGroupHost.RecordingTablet());

            assertThat(onFx(() -> List.copyOf(((Stage) secondary.getScene().getWindow()).getIcons())))
                    .containsExactly(icon);
        } finally {
            host.close();
        }
    }


    /** An empty window left in the group would swallow the tabs of the next display change. */
    @Test
    void aWindowThatDoesNotOpenLeavesTheGroup()
    {
        WindowGroupHost host = new WindowGroupHost().show();
        try {
            onFx(() -> {
                TabletPane failing = host.pane.newSecondaryPane("win2");

                assertThatThrownBy(() -> SecondaryWindowOpener.open(failing, host.pane.getScene(), (stage) -> {
                    opened.add(stage);
                    throw new IllegalStateException("no place");
                })).hasMessage("no place");

                assertThat(host.pane.windows()).containsExactly(host.pane);
                assertThat(opened.getFirst().isShowing()).isFalse();
            });
        } finally {
            host.close();
        }
    }
}
