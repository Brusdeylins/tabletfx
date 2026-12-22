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
import java.util.function.Consumer;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * The placement of one window, apart from any tab pane: a window without an entry opens normal at 800 × 600, a
 * maximized entry gets its normal bounds before it maximizes, a reapply after a display change brings an
 * off-screen window onto a screen and persists a corrected entry at once, and no save is scheduled while saving
 * is suspended, the configuration frozen or a display change in its grace window.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class WindowPlacementTrackerTest
{

    /* The serialized-write timeout of the managers built here, shorter than that of a window group. */
    private static final long TIMEOUT_MS = 300;

    /* Bounds far left of and above every screen. */
    private static final Rectangle2D OFF_SCREEN = new Rectangle2D(-100000, -100000, 640, 480);


    /* A tracker of win1 on a support of its own, writing through a manager of its own. */
    private record Fixture(
            LayoutStore layout,
            DisplaySupport support,
            ConfigurationPersistenceManager manager,
            WindowPlacementTracker tracker) {
    }


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    private static Fixture fixture()
    {
        LayoutStore layout = new LayoutStore(new InMemoryConfigStore());
        DisplaySupport support = onFx(DisplaySupport::new);
        ConfigurationPersistenceManager manager = new ConfigurationPersistenceManager(TIMEOUT_MS);
        return new Fixture(layout, support, manager, new WindowPlacementTracker("win1", layout, support, manager));
    }


    private static void dispose(Fixture fixture)
    {
        fixture.manager().shutdown();
        fixture.support().shutdown();
    }


    @Test
    void withoutAnEntryTheWindowOpensNormalAt800x600()
    {
        Fixture fixture = fixture();
        try {
            List<Object> opened = onFx(() -> {
                Stage stage = new Stage();
                stage.setMaximized(true);
                fixture.tracker().restore(stage, "set1");
                return List.<Object>of(stage.getWidth(), stage.getHeight(), stage.isMaximized(),
                        stage.isFullScreen(), stage.isIconified());
            });

            assertThat(opened).containsExactly(800.0, 600.0, false, false, false);
        } finally {
            dispose(fixture);
        }
    }


    @Test
    void aMaximizedEntryGetsItsNormalBoundsBeforeItMaximizes()
    {
        Fixture fixture = fixture();
        try {
            Rectangle2D visual = onFx(() -> Screen.getPrimary().getVisualBounds());
            Rectangle2D normal = new Rectangle2D(
                    Math.floor(visual.getMinX()) + 40,
                    Math.floor(visual.getMinY()) + 40,
                    Math.floor(visual.getWidth() / 2),
                    Math.floor(visual.getHeight() / 2));
            fixture.manager().persistWindowConfigurationNow(
                    new ConfigurationPersistenceManager.WindowConfiguration(
                            "set1", "win1", new WindowPlacement(normal, true, false)),
                    fixture.layout());

            List<String> changes = onFx(() -> {
                Stage stage = new Stage();
                List<String> seen = new ArrayList<>();
                stage.widthProperty().addListener((obs, oldWidth, width) -> seen.add("width=" + width.intValue()));
                stage.maximizedProperty().addListener((obs, oldMax, maximized) -> seen.add("maximized=" + maximized));
                fixture.tracker().restore(stage, "set1");
                return seen;
            });

            assertThat(changes).containsExactly("width=" + (int) normal.getWidth(), "maximized=true");
        } finally {
            dispose(fixture);
        }
    }


    /* Whether {@code bounds} intersect one of the screens connected now. FX thread only. */
    private static boolean onAScreen(Rectangle2D bounds)
    {
        return Screen.getScreens().stream().map(Screen::getBounds).anyMatch(bounds::intersects);
    }


    private static Rectangle2D boundsOf(Stage stage)
    {
        return new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
    }


    @Test
    void withoutAnEntryTheReapplyMovesAnOffScreenWindowOntoAScreenAtItsSize()
    {
        Fixture fixture = fixture();
        try {
            List<Object> reapplied = onFx(() -> {
                Stage stage = new Stage();
                stage.setX(OFF_SCREEN.getMinX());
                stage.setY(OFF_SCREEN.getMinY());
                stage.setWidth(OFF_SCREEN.getWidth());
                stage.setHeight(OFF_SCREEN.getHeight());
                fixture.tracker().reapply(stage, "set1", () -> {
                });
                return List.<Object>of(onAScreen(boundsOf(stage)), stage.getWidth(), stage.getHeight());
            });

            assertThat(reapplied).containsExactly(true, OFF_SCREEN.getWidth(), OFF_SCREEN.getHeight());
        } finally {
            dispose(fixture);
        }
    }


    @Test
    void anOffScreenEntryIsReappliedOnAScreenAndTheCorrectionPersistedAtOnce()
    {
        Fixture fixture = fixture();
        try {
            fixture.manager().persistWindowConfigurationNow(
                    new ConfigurationPersistenceManager.WindowConfiguration(
                            "set1", "win1", new WindowPlacement(OFF_SCREEN, false, false)),
                    fixture.layout());

            Rectangle2D reapplied = onFx(() -> {
                Stage stage = new Stage();
                fixture.tracker().reapply(stage, "set1", () -> {
                });
                return boundsOf(stage);
            });

            /* the shutdown drains the executor, so the correction written through it has landed */
            fixture.manager().shutdown();
            WindowPlacement persisted = ConfigurationPersistenceManager
                    .readPlacement(fixture.layout().getConfigStore(), "set1", "win1");

            assertThat(onFx(() -> onAScreen(reapplied))).isTrue();
            assertThat(persisted).isEqualTo(new WindowPlacement(reapplied, false, false));
        } finally {
            dispose(fixture);
        }
    }


    /* Whether a save of an attached window is scheduled after {@code block} was applied to the fixture. */
    private static boolean scheduledAfter(Consumer<Fixture> block)
    {
        Fixture fixture = fixture();
        try {
            onFx(() -> {
                Stage stage = new Stage();
                stage.setX(100);
                stage.setY(100);
                stage.setWidth(640);
                stage.setHeight(480);
                fixture.tracker().attach(stage);
                block.accept(fixture);
                fixture.tracker().saveSoon();
            });
            return fixture.manager().getPendingConfigurationCount() > 0;
        } finally {
            dispose(fixture);
        }
    }


    @Test
    void aSaveIsScheduledUnlessSomethingHoldsItBack()
    {
        assertThat(scheduledAfter((fixture) -> {
        })).as("nothing").isTrue();
        assertThat(scheduledAfter((fixture) -> fixture.tracker().suspend(true))).as("suspended").isFalse();
        assertThat(scheduledAfter((fixture) -> fixture.support().freezeConfiguration())).as("frozen").isFalse();
        assertThat(scheduledAfter((fixture) -> fixture.support().markDisplayChange())).as("display change")
                .isFalse();
    }


    /** A tab opened amid the zoom animation: its bounds are not the ones the window returns to. */
    @Test
    void aSaveWhileTheWindowStillMovesTakesNoPlacement()
    {
        Fixture fixture = fixture();
        try {
            onFx(() -> {
                Stage stage = new Stage();
                fixture.tracker().attach(stage);
                stage.setWidth(700);
                fixture.tracker().saveSoon();
            });
            fixture.manager().flushPendingConfigurations(fixture.layout());

            assertThat(fixture.layout().getConfigStore().toString()).doesNotContain("win1");
        } finally {
            dispose(fixture);
        }
    }
}
