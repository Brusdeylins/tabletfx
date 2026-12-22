/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import javafx.css.PseudoClass;
import javafx.geometry.Side;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.Shape;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;


/**
 * The look of the plus tab: its icon has the text color of the tab, so it stays visible in every theme, and the
 * default theme draws no box around it.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class PlusTabLookTest
{

    private TabletPane pane;
    private Scene scene;

    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @BeforeEach
    void show()
    {
        onFx(() -> {
            pane = new TabletPane(
                    TabletEnvironment.builder(new InMemoryConfigStore(), new PlainTablet.Factory()).build());
            scene = new Scene(pane, 400, 300);
            pane.applyCss();
        });
        // the skin adds the plus tab on the next pulse
        onFx(() -> {
            pane.getTabs().addFirst(new Tab("other"));
            pane.getSelectionModel().selectFirst();
        });
    }


    @AfterEach
    void shutdownSupport()
    {
        pane.getSupport().shutdown();
    }


    private void layout()
    {
        pane.applyCss();
        pane.layout();
    }


    @Test
    void theIconFollowsTheTextColorOfItsTab()
    {
        onFx(() -> {
            scene.getStylesheets().add("data:text/css,.plus-tab .tab-label { -fx-text-fill: red; }");
            layout();

            Label label = (Label) pane.lookup(".plus-tab .tab-label");
            Shape icon = (Shape) label.getGraphic();
            assertThat(icon.getFill()).isEqualTo(Color.RED);
            assertThat(icon.getLayoutBounds().getWidth()).isEqualTo(18);
            assertThat(icon.getLayoutBounds().getHeight()).isEqualTo(18);
        });
    }


    @Test
    void theDefaultThemeDrawsNoBoxAroundThePlus()
    {
        onFx(() -> {
            for (Side side : Side.values()) {
                pane.setSide(side);
                layout();

                assertThat(((Region) pane.lookup(".plus-tab")).getBackground().getFills())
                        .as("plus tab, side %s", side)
                        .allSatisfy((fill) -> assertThat(fill.getFill()).isEqualTo(Color.TRANSPARENT));
                assertThat(((Region) pane.lookup(".tab:selected")).getBackground().getFills())
                        .as("other tab, side %s", side)
                        .anySatisfy((fill) -> assertThat(fill.getFill()).isNotEqualTo(Color.TRANSPARENT));
            }
        });
    }


    /** The only tab of a window is the selected one, which the default theme draws with another color. */
    @Test
    void theOnlyTabIsGreyUnderTheMouse()
    {
        onFx(() -> {
            pane.getTabs().removeFirst();
            Region plus = (Region) pane.lookup(".plus-tab");
            layout();
            assertThat(plus.getBackground().getFills()).allSatisfy(
                    (fill) -> assertThat(fill.getFill()).isEqualTo(Color.TRANSPARENT));

            plus.pseudoClassStateChanged(PseudoClass.getPseudoClass("hover"), true);
            layout();

            assertThat(pane.getSelectionModel().getSelectedItem().getStyleClass()).contains("plus-tab");
            assertThat(plus.getBackground().getFills()).anySatisfy(
                    (fill) -> assertThat(((Color) fill.getFill()).getOpacity()).isBetween(0.2, 0.3));
        });
    }
}
