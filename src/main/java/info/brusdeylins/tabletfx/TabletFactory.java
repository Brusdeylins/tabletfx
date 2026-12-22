/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import javafx.scene.Node;

/**
 * Creates the tablets and their icons by type. {@link TabletRegistry} is the ready-made one.
 *
 * @author Matthias Brusdeylins
 */
public interface TabletFactory
{

    /**
     * Creates a fresh tablet.
     *
     * <p>
     * The tab bar opens no tab for a {@code null} one.
     *
     * @param type the type of the tablet
     * @return the tablet, or {@code null} for none
     */
    Tablet createTablet(String type);


    /**
     * Creates an icon for the tablet's tab or its entry in the plus tab's menu.
     *
     * @param type the type of the tablet
     * @return the icon, or {@code null} for none — the tab and the +-menu entry then
     *         show no graphic, as for a type this factory does not know
     */
    Node createIcon(String type);


    /**
     * Returns {@code true} if a fresh instance of the given tablet type
     * can currently be created. Used by the +-menu to grey out items whose
     * required host resources are exhausted.
     *
     * <p>
     * Default implementation is permissive (always {@code true}); concrete
     * factories override only for resource-bounded tablet types.
     *
     * @since 0.1.0
     */
    default boolean isAvailable(String type)
    {
        return true;
    }


    /**
     * Returns {@code true} if the given tablet type is known to this factory — i.e.
     * {@link #createTablet(String)} would not reject it. A persisted tablet of
     * another type is not restored, but keeps its configuration until its type is registered again.
     *
     * <p>
     * Default implementation is permissive (always {@code true}) for custom factories
     * without a type registry.
     *
     * @since 0.1.0
     */
    default boolean isRegistered(String type)
    {
        return true;
    }
}
