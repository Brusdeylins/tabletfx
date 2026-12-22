/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;

/**
 * What the host hands a {@link TabletPane} at start; the secondary windows of its group inherit it. A host creates it
 * through {@link #builder}.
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

    private static final Logger log = System.getLogger(TabletEnvironment.class.getName());

    /** Checks the required parts and fills the defaults of the optional ones. */
    public TabletEnvironment {
        if (configStore == null) {
            throw new IllegalArgumentException("Config store must not be NULL.");
        }

        if (factory == null) {
            throw new IllegalArgumentException("Tablet factory must not be NULL.");
        }

        dragColor = dragColor != null ? dragColor : Color.LIGHTBLUE;
        plusMenuEntries = plusMenuEntries != null ? List.copyOf(plusMenuEntries) : List.of();
        startupObserver = startupObserver != null ? startupObserver : StartupObserver.NONE;
        locale = locale != null ? locale : Locale.ENGLISH;
    }


    /* Tells the observer: it is the host's, so what it throws is logged and stops neither a tablet nor the restore. */
    void observe(Consumer<StartupObserver> notice)
    {
        try {
            notice.accept(startupObserver);
        } catch (RuntimeException | LinkageError e) {
            log.log(Level.ERROR, "The startup observer failed", e);
        }
    }


    /**
     * Starts an environment with the two parts every host has; the others keep their defaults until set.
     *
     * @param configStore the store of the windows, display setups, tab order and tablet configurations
     * @param factory     the factory of the tablets
     * @return the builder
     * @since 0.9.0
     */
    public static Builder builder(ConfigStore configStore, TabletFactory factory)
    {
        return new Builder(configStore, factory);
    }

    /**
     * Collects the parts of a {@link TabletEnvironment}.
     *
     * @since 0.9.0
     */
    public static final class Builder
    {
        private final ConfigStore configStore;
        private final TabletFactory factory;
        private final List<PlusMenuEntry> plusMenuEntries = new ArrayList<>();
        private String windowTitle;
        private Color dragColor;
        private StartupObserver startupObserver;
        private Supplier<Paint> sceneFill;
        private Locale locale;

        private Builder(ConfigStore configStore, TabletFactory factory)
        {
            this.configStore = configStore;
            this.factory = factory;
        }


        /** The title of every window. */
        public Builder windowTitle(String title)
        {
            this.windowTitle = title;
            return this;
        }


        /** The color of the drag shadow, light blue by default. */
        public Builder dragColor(Color color)
        {
            this.dragColor = color;
            return this;
        }


        /** Adds entries to the plus tab's menu, behind those it has. */
        public Builder plusMenu(PlusMenuEntry... entries)
        {
            return plusMenu(List.of(entries));
        }


        /** Adds entries to the plus tab's menu, behind those it has. */
        public Builder plusMenu(List<PlusMenuEntry> entries)
        {
            this.plusMenuEntries.addAll(entries);
            return this;
        }


        /** The observer of the start, none by default. */
        public Builder startupObserver(StartupObserver observer)
        {
            this.startupObserver = observer;
            return this;
        }


        /** The fill of a secondary window's scene, by default the one of the window it opens from. */
        public Builder sceneFill(Supplier<Paint> fill)
        {
            this.sceneFill = fill;
            return this;
        }


        /** The language of the framework's own texts, English by default. */
        public Builder locale(Locale language)
        {
            this.locale = language;
            return this;
        }


        /**
         * The environment of the parts set so far.
         *
         * @return the environment
         * @throws IllegalArgumentException without a store or a factory
         */
        public TabletEnvironment build()
        {
            return new TabletEnvironment(windowTitle, dragColor, configStore, factory, plusMenuEntries, startupObserver,
                    sceneFill, locale);
        }
    }
}
