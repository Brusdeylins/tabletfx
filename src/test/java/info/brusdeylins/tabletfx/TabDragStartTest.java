/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import info.brusdeylins.tabletfx.WindowGroupHost.RecordingTablet;
import java.util.List;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The start of a tab drag takes a picture of the tab and leaves the window as it is, however the host has set it up.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.1
 */
class TabDragStartTest
{
    private final WindowGroupHost host = new WindowGroupHost();


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void closeWindows()
    {
        host.close();
    }


    /* JavaFX takes the size of a scene set into a showing, sized window as not initialized */
    private void showInWindowAlreadyShowing(Region root)
    {
        onFx(() -> {
            host.stage = new Stage();
            host.stage.setWidth(900);
            host.stage.setHeight(700);
            host.stage.show();
            host.stage.setScene(new Scene(root));
        });
        WindowGroupHost.drainFx();
        host.open(new RecordingTablet());
        WindowGroupHost.drainFx();
    }


    private static List<Double> sizes(TabletPane window)
    {
        Scene scene = window.getScene();
        Region root = (Region) scene.getRoot();
        return List.of(scene.getWidth(), scene.getHeight(), root.getWidth(), root.getHeight(), window.getWidth(),
                window.getHeight());
    }


    /* The toolkit refuses the drag itself outside a real mouse gesture, after the picture was taken */
    private static void startDrag(TabletPane window)
    {
        onFx(() -> {
            Node header = window.lookup(".tab");
            catchThrowable(() -> Event.fireEvent(header, new MouseEvent(MouseEvent.DRAG_DETECTED, 5, 5, 5, 5,
                    MouseButton.PRIMARY, 1, false, false, false, false, true, false, false, false, false, false,
                    null)));
        });
        WindowGroupHost.drainFx();
    }


    @Test
    void theContentKeepsItsSizeInAWindowThatShowedBeforeItsScene()
    {
        showInWindowAlreadyShowing(host.pane);
        List<Double> before = onFx(() -> sizes(host.pane));
        assertThat(before).allMatch((size) -> size > 500);

        startDrag(host.pane);

        assertThat(host.pane.getSupport().getDraggedTab()).as("the drag began").isNotNull();
        assertThat(onFx(() -> sizes(host.pane))).isEqualTo(before);
    }


    @Test
    void aRootOfTheHostKeepsItsSizeAndItsSizeLimits()
    {
        BorderPane root = onFx(() -> new BorderPane(host.pane));
        onFx(() -> {
            root.setMinSize(1000, 800);
            root.setPrefSize(1100, 900);
            root.setMaxSize(1200, 1000);
        });
        showInWindowAlreadyShowing(root);
        List<Double> before = onFx(() -> sizes(host.pane));
        assertThat(before).allMatch((size) -> size > 500);

        startDrag(host.pane);

        assertThat(onFx(() -> sizes(host.pane))).isEqualTo(before);
        assertThat(List.of(root.getMinWidth(), root.getPrefWidth(), root.getMaxWidth()))
                .containsExactly(1000.0, 1100.0, 1200.0);
        assertThat(List.of(root.getMinHeight(), root.getPrefHeight(), root.getMaxHeight()))
                .containsExactly(800.0, 900.0, 1000.0);
    }


    /* Its size cannot be held, so the drag goes without a picture */
    @Test
    void aRootWithABoundPreferredSizeKeepsItsSize()
    {
        BorderPane root = onFx(() -> new BorderPane(host.pane));
        onFx(() -> root.prefWidthProperty().bind(new SimpleDoubleProperty(300)));
        showInWindowAlreadyShowing(root);
        List<Double> before = onFx(() -> sizes(host.pane));

        startDrag(host.pane);

        assertThat(host.pane.getSupport().getDraggedTab()).as("the drag began").isNotNull();
        assertThat(onFx(() -> sizes(host.pane))).isEqualTo(before);
    }


    @Test
    void theContentOfASecondaryWindowKeepsItsSize()
    {
        host.show();
        TabletPane secondary = host.openSecondary("win2", new RecordingTablet());
        onFx(() -> {
            secondary.getScene().getWindow().setWidth(900);
            secondary.getScene().getWindow().setHeight(700);
        });
        WindowGroupHost.drainFx();
        List<Double> before = onFx(() -> sizes(secondary));

        startDrag(secondary);

        assertThat(onFx(() -> sizes(secondary))).isEqualTo(before);
    }
}
