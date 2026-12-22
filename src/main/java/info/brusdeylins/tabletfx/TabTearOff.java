/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.stage.Screen;

/**
 * Tears the dragged tab off into a window of its own — the drop landed outside the window it came from.
 * FX thread only.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class TabTearOff
{

    // Logger
    private static final Logger log = System.getLogger(TabTearOff.class.getName());

    // The size of the torn-off window
    private static final double WINDOW_WIDTH = 800;
    private static final double WINDOW_HEIGHT = 600;


    private TabTearOff()
    {
    }


    /**
     * Removes the dragged tab from its tab pane, opens a new window at the drop position and hands the tab
     * over into it.
     *
     * @param source  the tab pane the tab was dragged from
     * @param screenX the screen x of the drop
     * @param screenY the screen y of the drop
     */
    static void tearOff(TabletPane source, double screenX, double screenY)
    {
        DisplaySupport support = source.getSupport();

        Tab tab = support.getDraggedTab();
        if (tab == null)
            return;

        // Closed or moved while it was dragged: only the window it came from tears it off
        TabletPane sourceTabPane = support.getSourceTabPane();
        if (sourceTabPane == null || tab.getTabPane() != sourceTabPane)
            return;

        // A tab without a tablet stays where it is: no configuration could restore its window
        if (source.tabletOf(tab) == null) {
            log.log(Level.WARNING, "tearOff: the tab holds no tablet, it stays in its window");
            return;
        }

        // JavaFX resets SplitPane divider positions when a node is re-parented into a fresh Stage
        // (JDK-8092863): the new scene's first layout pass is treated as a resize and overrides the
        // positions. Snapshot them now (still laid out in the source window) and reassert after the
        // new window has shown and settled.
        Map<SplitPane, double[]> savedDividers = new IdentityHashMap<>();
        if (tab.getContent() != null)
            for (Node splitNode : tab.getContent().lookupAll(".split-pane"))
                // a SplitLayout keeps the pixel size of its side on its own, the old fraction would count as a drag
                if (splitNode instanceof SplitPane sp && !sp.getProperties().containsKey(SplitLayout.class))
                    savedDividers.put(sp, sp.getDividerPositions());

        // The window it came from stays open until the tab has arrived, so the tab can return to it
        int index = sourceTabPane.getTabs().indexOf(tab);
        boolean suspended = sourceTabPane.suspendAutoClose(true);
        try {
            // Remove the tab from the source TabPane
            sourceTabPane.takeOff(tab);

            // Create and SHOW the new window while it is still empty, THEN hand the dragged tab over.
            // This way the tab's content is re-parented into a live, on-screen scene and lays out against
            // real viewport dimensions — exactly like opening a tablet through the + button. Adding it while
            // the pane is still scene-less leaves virtualized content (e.g. RichTextFX) un-measured, which
            // renders as white gaps and non-filling regions until the tab is dragged back.
            TabletPane newTabPane = source.newSecondaryPane("win" + source.getLayoutStore().getNextWindowID());

            // the new window opens at the drop position, kept on the screen under the pointer
            List<Screen> screens = Screen.getScreensForRectangle(screenX, screenY, 1, 1);
            Screen screen = screens.isEmpty() ? Screen.getPrimary() : screens.getFirst();
            Point2D origin = windowOrigin(screenX, screenY, screen.getVisualBounds());
            SecondaryWindowOpener.openAt(
                    newTabPane,
                    source.getScene(),
                    origin.getX(),
                    origin.getY(),
                    (stage) -> {
                        stage.setWidth(WINDOW_WIDTH);
                        stage.setHeight(WINDOW_HEIGHT);
                    });

            // Hand the tab over into the now-live scene, then move its configuration across
            newTabPane.getTabs().add(tab);
            newTabPane.getSelectionModel().select(tab);
            newTabPane.moveTabConfigFromPane(tab, source);
        } catch (RuntimeException e) {
            log.log(Level.ERROR, "tearOff: the new window failed, a tab without a window returns to its old one", e);
            if (tab.getTabPane() == null) {
                sourceTabPane.getTabs().add(Math.min(index, sourceTabPane.getTabs().size()), tab);
                sourceTabPane.getSelectionModel().select(tab);
            }
        } finally {
            sourceTabPane.suspendAutoClose(suspended);
        }

        // Once the new window has settled, reassert the captured divider positions (JavaFX resets
        // them on re-parent, JDK-8092863) and re-run a layout pass so re-parented canvases / anchored
        // content refill the new window. Two pulses cover nested SplitPanes, which re-drift after the
        // first.
        Node content = tab.getContent();
        Runnable settle = () -> {
            savedDividers.forEach((sp, pos) -> sp.setDividerPositions(pos));
            if (content instanceof Parent parent)
                parent.requestLayout();
        };
        Platform.runLater(() -> {
            settle.run();
            Platform.runLater(settle);
        });

        // Check if the source TabPane is empty and close the window
        sourceTabPane.checkEmptyAndClose();
    }


    /**
     * The top-left corner of the torn-off window: up-left of the drop position, so the pointer lands on its tab
     * bar, clamped into the visual bounds of the screen under the pointer — screens left of or above the primary
     * one have negative coordinates.
     *
     * @param screenX the screen x of the drop
     * @param screenY the screen y of the drop
     * @param visual  the visual bounds of the screen under the pointer
     * @return the screen position of the new window
     */
    static Point2D windowOrigin(double screenX, double screenY, Rectangle2D visual)
    {
        return new Point2D(
                Math.max(visual.getMinX(), Math.min(screenX - 20, visual.getMaxX() - WINDOW_WIDTH)),
                Math.max(visual.getMinY(), Math.min(screenY - 50, visual.getMaxY() - WINDOW_HEIGHT)));
    }
}
