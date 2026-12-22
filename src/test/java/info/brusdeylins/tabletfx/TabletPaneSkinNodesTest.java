/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static info.brusdeylins.tabletfx.WindowGroupHost.drainFx;
import static org.assertj.core.api.Assertions.assertThat;

import info.brusdeylins.tabletfx.WindowGroupHost.RecordingTablet;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;


/**
 * The nodes of the JavaFX tab bar that {@link TabletPaneSkin} finds by their style class: the header area, the
 * headers in it and the overflow button. A JavaFX version that renames one of them breaks the drag and drop of tabs
 * or the overflow menu, so each test checks what the skin attached to the node in a shown window.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class TabletPaneSkinNodesTest
{
    private TabletPane pane;
    private Stage stage;


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    /** A shown window with two tablets and the plus tab. */
    @BeforeEach
    void showWindow()
    {
        onFx(() -> {
            pane = new TabletPane(new TabletEnvironment("test", Color.BLACK, new InMemoryConfigStore(),
                    new PlainTablet.Factory(), null, null, null, null));
            stage = new Stage();
            stage.setScene(new Scene(pane, 600, 400));
            stage.show();
        });
        drainFx();
        onFx(() -> {
            pane.openTablet("chart", "Chart");
            pane.openTablet("help", "Help");
        });
        drainFx();
    }


    @AfterEach
    void closeWindow()
    {
        onFx(() -> {
            stage.hide();
            pane.getSupport().shutdown();
        });
    }


    private Node node(String selector)
    {
        Node node = pane.lookup(selector);
        assertThat(node).as("node %s of the JavaFX tab bar", selector).isNotNull();
        return node;
    }


    @Test
    void theHeaderAreaTakesATabDraggedOverIt()
    {
        onFx(() -> {
            Node headerArea = node(".tab-header-area");

            assertThat(headerArea.getOnDragOver()).isNotNull();
            assertThat(headerArea.getOnDragDropped()).isNotNull();
        });
    }


    @Test
    void everyTabHeaderCanBeDragged()
    {
        onFx(() -> {
            List<Node> headers = ((Parent) node(".headers-region")).getChildrenUnmodifiable();

            assertThat(headers).as("two tablets and the plus tab").hasSize(3);
            assertThat(headers).allSatisfy((header) -> assertThat(header.getOnDragDetected()).isNotNull());
        });
    }


    /** The menu of the framework, not the one of JavaFX, which lists the plus tab, too. */
    @Test
    void theOverflowButtonListsTheTabletsWithoutThePlusTab()
    {
        onFx(() -> {
            clickOverflowButton();
            assertOverflowMenuLists("Chart", "Help");
        });
    }


    /** A plain tab of the host has no tablet a new window could be restored with. */
    @Test
    void aTabWithoutATabletDoesNotLeaveItsWindow()
    {
        onFx(() -> {
            Tab plain = new Tab("plain");
            pane.getTabs().addFirst(plain);
            pane.getSupport().setSourceTabPane(pane);
            pane.getSupport().setDraggedTab(plain);

            TabTearOff.tearOff(pane, 100, 100);

            assertThat(pane.getTabs()).contains(plain);
            assertThat(pane.windows()).containsExactly(pane);
        });
    }


    /** The content of a tab may have tabs, and so an overflow button, of its own. */
    @Test
    void theOverflowMenuBelongsToTheTabBarOfTheWindow()
    {
        RecordingTablet nesting = new RecordingTablet() {
            @Override
            public void createUI(Tab tab)
            {
                tab.setContent(new TabPane(new Tab("inner")));
            }
        };
        closeWindow();
        WindowGroupHost host = new WindowGroupHost();
        host.open(nesting);
        host.show();
        pane = host.pane;
        stage = host.stage;

        onFx(() -> {
            clickOverflowButton();
            assertOverflowMenuLists("Chart");
        });
    }


    private void clickOverflowButton()
    {
        Node headerArea = pane.getChildrenUnmodifiable().stream()
                .filter((child) -> child.getStyleClass().contains("tab-header-area")).findFirst().orElseThrow();
        headerArea.lookup(".tab-down-button").getOnMouseClicked()
                .handle(new MouseEvent(MouseEvent.MOUSE_CLICKED, 0, 0, 0, 0,
                        MouseButton.PRIMARY, 1, false, false, false, false, true, false, false, true, false, true,
                        null));
    }


    private static void assertOverflowMenuLists(String... titles)
    {
        List<ContextMenu> menus = Window.getWindows().stream()
                .filter(ContextMenu.class::isInstance).map(ContextMenu.class::cast).toList();
        assertThat(menus).hasSize(1);
        assertThat(menus.getFirst().getItems()).extracting(MenuItem::getText).containsExactly(titles);
        menus.getFirst().hide();
    }


    /** JavaFX selects the plus tab then: nobody clicked it. */
    @Test
    void closingATabBesideADisabledOneOpensNoPlusMenu()
    {
        onFx(() -> {
            pane.getSelectionModel().select(0);
            pane.getTabs().get(1).setDisable(true);
            pane.closeTablet(pane.tabletOf(pane.getTabs().getFirst()));
        });
        drainFx();

        onFx(() -> {
            assertThat(pane.getSelectionModel().getSelectedItem().getText()).isEqualTo("Help");
            assertThat(Window.getWindows()).noneMatch(ContextMenu.class::isInstance);
        });
    }
}
