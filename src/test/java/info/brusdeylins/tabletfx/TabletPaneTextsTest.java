/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.concurrent.CopyOnWriteArrayList;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * The framework's own texts of a {@link TabletPane}: the default window title when the host names none, the plus
 * menu's text without entries, and the language switch of {@link TabletPane#setLocale(Locale)}, which reaches every
 * window of the group. The German texts come from the test bundle {@code tabletfx_de.properties}.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class TabletPaneTextsTest
{

    /* Every primary window a test created — its support runs a monitor thread until it is shut down. */
    private final List<TabletPane> primaries = new CopyOnWriteArrayList<>();


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @AfterEach
    void shutdownSupports()
    {
        for (TabletPane primary : primaries)
            primary.getSupport().shutdown();
    }


    private TabletPane newPrimary(String windowTitle)
    {
        TabletFactory factory = new PlainTablet.Factory();
        TabletEnvironment environment = new TabletEnvironment(
                windowTitle, Color.BLACK, new InMemoryConfigStore(), factory, null, null, null, null);
        TabletPane pane = new TabletPane(environment);
        primaries.add(pane);
        return pane;
    }


    /* The text of the shipped (English) bundle — what a host without a locale and without a title sees. */
    private static String english(String key)
    {
        return ResourceBundle.getBundle("info.brusdeylins.tabletfx.i18n.tabletfx", Locale.ENGLISH,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES))
                .getString(key);
    }


    private static String emptyPlusMenuText(TabletPane pane)
    {
        return pane.getPlusTabContextMenu().getItems().getFirst().getText();
    }


    @Test
    void theWindowTitleIsTheHostsOrElseTheEnglishDefault()
    {
        onFx(() -> {
            assertThat(newPrimary("Host title").getWindowTitle()).isEqualTo("Host title");
            assertThat(english("window.title")).isNotBlank();
            assertThat(newPrimary(null).getWindowTitle()).isEqualTo(english("window.title"));
        });
    }


    @Test
    void thePlusMenuWithoutEntriesHasOneItemNamingNoDefinition()
    {
        onFx(() -> {
            TabletPane pane = newPrimary(null);

            assertThat(pane.getPlusTabContextMenu().getItems()).hasSize(1);
            assertThat(emptyPlusMenuText(pane)).isEqualTo("not defined");
        });
    }


    /** Switched in any window, for the windows open and the ones opened later. */
    @Test
    void theLanguageIsTheOneOfTheWholeGroup()
    {
        onFx(() -> {
            TabletPane primary = newPrimary(null);
            TabletPane secondary = primary.newSecondaryPane("win2");

            primary.setLocale(Locale.GERMAN);

            assertThat(emptyPlusMenuText(primary)).isEqualTo("nicht definiert");
            assertThat(emptyPlusMenuText(secondary)).isEqualTo("nicht definiert");
            assertThat(secondary.getWindowTitle()).isEqualTo("TabletFX Fenster");
            assertThat(emptyPlusMenuText(primary.newSecondaryPane("win3"))).as("opened later")
                    .isEqualTo("nicht definiert");

            secondary.setLocale(Locale.ENGLISH);

            assertThat(emptyPlusMenuText(primary)).as("switched in a secondary window").isEqualTo("not defined");
        });
    }


    @Test
    void aNullLocaleSwitchesTheWholeGroupBackToEnglish()
    {
        onFx(() -> {
            TabletPane primary = newPrimary(null);
            TabletPane secondary = primary.newSecondaryPane("win2");
            primary.setLocale(Locale.GERMAN);

            primary.setLocale(null);

            assertThat(emptyPlusMenuText(secondary)).isEqualTo("not defined");
            assertThat(secondary.getWindowTitle()).isEqualTo(english("window.title"));
        });
    }


    /** Java itself falls back to the language of the system, whose translation exists here. */
    @Test
    void aLanguageWithoutTranslationShowsEnglishOnAGermanSystem()
    {
        Locale system = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMAN);
            onFx(() -> {
                TabletPane pane = newPrimary(null);
                assertThat(emptyPlusMenuText(pane)).isEqualTo("not defined");
                pane.setLocale(Locale.FRENCH);
                assertThat(emptyPlusMenuText(pane)).isEqualTo("not defined");
                pane.setLocale(Locale.GERMANY);
                assertThat(emptyPlusMenuText(pane)).isEqualTo("nicht definiert");
            });
        } finally {
            Locale.setDefault(system);
        }
    }
}
