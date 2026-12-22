/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.paint.Paint;
import javafx.stage.Stage;

/**
 * Opens the window of a secondary tab pane — the one place for its stage, its scene and their styling, the
 * "show first, size afterwards" order and the deferred layout pass. FX thread only.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class SecondaryWindowOpener
{

    private SecondaryWindowOpener()
    {
    }


    /**
     * Shows {@code pane} in a new window, then places it.
     *
     * @param pane   the tab pane of the new window
     * @param source the scene of the originating window (may be null early in startup)
     * @param place  sizes and positions the showing stage
     * @return the stage of the new window
     * @throws RuntimeException when the window does not open; it has left the group then
     */
    static Stage open(TabletPane pane, Scene source, Consumer<Stage> place)
    {
        return open(pane, source, new Stage(), place);
    }


    /**
     * Shows {@code pane} in a new window at the screen position {@code x}, {@code y}, then places it.
     *
     * @param pane   the tab pane of the new window
     * @param source the scene of the originating window (may be null early in startup)
     * @param x      the screen x of the new window
     * @param y      the screen y of the new window
     * @param place  sizes the showing stage
     * @return the stage of the new window
     */
    static Stage openAt(TabletPane pane, Scene source, double x, double y, Consumer<Stage> place)
    {
        Stage stage = new Stage();
        stage.setX(x);
        stage.setY(y);
        return open(pane, source, stage, place);
    }


    /* Shows and places the window; one that fails is hidden and leaves the group before the exception goes on. */
    private static Stage open(TabletPane pane, Scene source, Stage stage, Consumer<Stage> place)
    {
        try {
            show(pane, source, stage);
            place.accept(stage);
        } catch (RuntimeException e) {
            // no window without a tab may stay behind, on screen or in the group, where tabs would move into it
            stage.hide();
            pane.getSupport().removeWindow(pane);
            throw e;
        }

        // Settle pass: the programmatic post-show resize can leave the content layout one pulse behind the
        // final size — e.g. the editor minimap not at the right edge until a manual resize
        Platform.runLater(() -> Platform.runLater(pane::requestLayout));
        return stage;
    }


    /* Gives the stage its scene, styling, title and icons and shows it. */
    private static void show(TabletPane pane, Scene source, Stage stage)
    {
        // Like the main window, the scene is created WITHOUT an explicit size and the STAGE is sized instead
        // — a fixed-size scene pins the macOS render surface to its creation size (layout grows on resize,
        // the rendering does not)
        Scene scene = new Scene(pane);
        adoptSceneStyling(scene, source, pane.environment().sceneFill());
        stage.setScene(scene);
        stage.setTitle(pane.getWindowTitle());
        if (source != null && source.getWindow() instanceof Stage sourceStage)
            stage.getIcons().setAll(sourceStage.getIcons());

        // Show FIRST, size AFTERWARDS: sizing a still-hidden stage never reaches the scene on macOS — the
        // scene stays at the root's preferred size until a NATIVE resize arrives. Sizing the SHOWING stage
        // produces exactly that native resize, so the scene follows.
        stage.show();
    }


    /**
     * Applies the shared window styling to a freshly created secondary-window scene: scene-level stylesheets
     * from the source window plus the host's fill, else the source window's. The fill shows for one pulse at the
     * leading edge during a live resize (the root lays out one pulse behind the scene) — with the default white
     * fill that flashes as white bands; a host fill tracking its theme keeps the flash invisible.
     *
     * @param target    the scene of the new window
     * @param source    the scene of the originating window (may be null early in startup)
     * @param sceneFill the host's fill (may be null)
     */
    private static void adoptSceneStyling(Scene target, Scene source, Supplier<Paint> sceneFill)
    {
        if (source != null) {
            target.setUserAgentStylesheet(source.getUserAgentStylesheet());
            target.getStylesheets().setAll(source.getStylesheets());
        }
        if (sceneFill != null)
            target.setFill(sceneFill.get());
        else if (source != null)
            target.setFill(source.getFill());
    }
}
