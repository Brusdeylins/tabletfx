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
import java.util.function.Supplier;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * The fill of the scene {@link SecondaryWindowOpener} gives a new window: the host's fill supplier first, else the
 * fill of the scene the window opens from.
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
            TabletFactory factory = new PlainTabApp.Factory();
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
}
