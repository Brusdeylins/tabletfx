/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import javafx.scene.Node;

/**
 * The Interface for the Tab Application factory. So the user can add custom tabs to the
 * application. Copyright (c) 2023-2025 Matthias Brusdeylins
 *
 * @author Matthias Brusdeylins
 */
public interface TabletFactory
{

    /**
     * This method is called to create an instance of the application.
     *
     * <p>
     * The tab bar hosts only a subclass of {@link AbstractTablet}: its tab-bar wiring
     * ({@code init}, {@code getTabPane}) lives there alone. The tab bar
     * skips any other instance, as it skips a {@code null} one.
     *
     * @param applicationType the type of the application to create an instance for
     * @return the created application instance — a {@link AbstractTablet} for the tab
     *         bar to host it — or {@code null} for none
     */
    Tablet createApplicationInstance(String applicationType);


    /**
     * This method is called to create the icon for the application.
     *
     * @param applicationType the type of the application to create an icon for
     * @return the created icon node, or {@code null} for none — the tab and the +-menu entry then
     *         show no graphic, as for a type this factory does not know
     */
    Node createApplicationIcon(String applicationType);


    /**
     * Returns {@code true} if a fresh instance of the given application type
     * can currently be created. Used by the +-menu to grey out items whose
     * required host resources are exhausted.
     *
     * <p>
     * Default implementation is permissive (always {@code true}); concrete
     * factories override only for resource-bounded app types.
     *
     * @since 0.5.4
     */
    default boolean isAvailable(String applicationType)
    {
        return true;
    }


    /**
     * Returns {@code true} if the given application type is known to this factory — i.e.
     * {@link #createApplicationInstance(String)} would not reject it. Used by the startup
     * configuration GC to purge persisted applications whose type no longer exists.
     *
     * <p>
     * Default implementation is permissive (always {@code true}) so custom factories
     * without a type registry keep all persisted entries.
     *
     * @since 0.5.5
     */
    default boolean isRegistered(String applicationType)
    {
        return true;
    }
}
