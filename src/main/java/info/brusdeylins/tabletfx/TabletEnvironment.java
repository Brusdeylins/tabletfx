/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;

/**
 * What the host hands a {@link TabletPane} at start; the secondary windows of its group inherit it.
 *
 * @param windowTitle     the title of every window, null for the framework's default title
 * @param dragColor       the color of the drag shadow, null for light blue
 * @param configStore     the store of the windows, display setups, tab order and tablet configurations
 * @param factory         the factory of the tablets
 * @param plusMenuEntries the entries of the plus tab's menu, null for none
 * @param startupObserver the observer of the start, null for {@link StartupObserver#NONE}
 * @param sceneFill       the fill of a secondary window's scene, null for the fill of the window it opens from
 * @param locale          the language of the framework's own texts, null for English
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public record TabletEnvironment(
        String windowTitle,
        Color dragColor,
        ConfigStore configStore,
        TabletFactory factory,
        List<PlusMenuEntry> plusMenuEntries,
        StartupObserver startupObserver,
        Supplier<Paint> sceneFill,
        Locale locale) {

    /** Checks the required parts and fills the defaults of the optional ones. */
    public TabletEnvironment {
        if (configStore == null) {
            throw new IllegalArgumentException("Config store must not be NULL.");
        }

        if (factory == null) {
            throw new IllegalArgumentException("Application Factory must not be NULL.");
        }

        dragColor = dragColor != null ? dragColor : Color.LIGHTBLUE;
        plusMenuEntries = plusMenuEntries != null ? List.copyOf(plusMenuEntries) : List.of();
        startupObserver = startupObserver != null ? startupObserver : StartupObserver.NONE;
        locale = locale != null ? locale : Locale.ENGLISH;
    }
}
