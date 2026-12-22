/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;


/**
 * The properties of the tablets, one {@link Section} for each of the three scopes of {@link TabletConfig.Scope}: a
 * tablet's own properties ({@code tab.<tabletID>}), its display properties in a window of a display setup,
 * and the properties shared by every instance of its type ({@code tab.class.<type>}). A setter registers
 * the tablet with the {@link LayoutStore} it belongs to and writes through the same {@link ConfigStore}.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class LayoutProperties
{

    // Logger
    private static final Logger log = System.getLogger(LayoutProperties.class.getName());

    /* The layout the setters register a tablet with. */
    private final LayoutStore store;

    // The ConfigStore for configuration
    private final ConfigStore configStore;


    /**
     * @param store       the layout the setters register a tablet with
     * @param configStore the configuration the layout reads and writes
     */
    LayoutProperties(LayoutStore store, ConfigStore configStore)
    {
        this.store = store;
        this.configStore = configStore;
    }


    /**
     * The own properties of a tablet.
     *
     * @param tabletID the ID of the tablet
     * @return the section; with a null or blank ID it holds nothing and takes nothing
     */
    Section ofTablet(String tabletID)
    {
        if (LayoutStore.anyBlank(tabletID))
            return new Section(null, null);
        String tablet = LayoutStore.normalized(tabletID);
        return new Section("tab." + tablet, () -> store.addTabletID(tablet));
    }


    /**
     * The properties of a tablet in a window of a display setup.
     *
     * @param displayID the ID of the display setup
     * @param windowID  the ID of the window
     * @param tabletID  the ID of the tablet
     * @return the section; with a null or blank ID it holds nothing and takes nothing
     */
    Section ofDisplay(String displayID, String windowID, String tabletID)
    {
        if (LayoutStore.anyBlank(displayID, windowID, tabletID))
            return new Section(null, null);
        String display = LayoutStore.normalized(displayID);
        String window = LayoutStore.normalized(windowID);
        String tablet = LayoutStore.normalized(tabletID);
        return new Section(LayoutStore.windowSection(display, window) + "." + tablet,
                () -> store.addTabletID(display, window, tablet));
    }


    /**
     * The properties every tablet of a type shares. They belong to no single tablet, so a setter registers
     * none.
     *
     * @param type the type of the tablet
     * @return the section; with a null or blank type it holds nothing and takes nothing
     */
    Section ofType(String type)
    {
        if (LayoutStore.anyBlank(type))
            return new Section(null, null);
        return new Section("tab.class." + LayoutStore.normalized(type), () -> {
        });
    }

    /**
     * The properties of one scope. A getter with a default never throws: an absent key is the common case of a
     * restore, and an exception for each would be costly.
     */
    final class Section
    {
        /* null when an ID was null or blank */
        private final String name;
        private final Runnable registration;

        private Section(String name, Runnable registration)
        {
            this.name = name;
            this.registration = registration;
        }


        /* Whether neither an ID of this section nor the key is null or blank. */
        private boolean isUsable(String key)
        {
            return name != null && !LayoutStore.anyBlank(key);
        }


        /* Fails for a key that is not usable, for the getters without a default. */
        private void require(String key) throws ConfigNotFoundException
        {
            if (!isUsable(key))
                throw new ConfigNotFoundException("Property read with a null or empty ID or key: " + name + "." + key);
        }


        String getString(String key) throws ConfigNotFoundException
        {
            require(key);
            return configStore.getStringProperty(name, key);
        }


        String getString(String key, String defaultValue)
        {
            return isUsable(key) ? configStore.getStringProperty(name, key, defaultValue) : defaultValue;
        }


        int getInt(String key) throws ConfigNotFoundException
        {
            require(key);
            return configStore.getIntProperty(name, key);
        }


        int getInt(String key, int defaultValue)
        {
            return isUsable(key) ? configStore.getIntProperty(name, key, defaultValue) : defaultValue;
        }


        boolean getBoolean(String key) throws ConfigNotFoundException
        {
            require(key);
            return configStore.getBooleanProperty(name, key);
        }


        boolean getBoolean(String key, boolean defaultValue)
        {
            return isUsable(key) ? configStore.getBooleanProperty(name, key, defaultValue) : defaultValue;
        }


        void setString(String key, String value)
        {
            if (value == null)
                log.log(Level.WARNING, "Property " + name + "." + key + " not written: its value is null");
            else
                write(key, value, () -> configStore.setStringProperty(name, key, value));
        }


        void setInt(String key, int value)
        {
            write(key, Integer.toString(value), () -> configStore.setIntProperty(name, key, value));
        }


        void setBoolean(String key, boolean value)
        {
            write(key, Boolean.toString(value), () -> configStore.setBooleanProperty(name, key, value));
        }


        /* Registers the tablet, then writes and saves — a value the store holds already writes no file */
        private void write(String key, String value, Runnable setter)
        {
            if (!isUsable(key)) {
                log.log(Level.WARNING, "Property not written, null or empty ID or key: " + name + "." + key);
                return;
            }
            registration.run();
            if (value.trim().equals(configStore.getStringProperty(name, key, null)))
                return;
            setter.run();
            configStore.save();
        }


        /** Removes a property and saves — only if the store holds it: an absent key leaves nothing to write. */
        void remove(String key)
        {
            if (!isUsable(key)) {
                log.log(Level.WARNING, "Property not removed, null or empty ID or key: " + name + "." + key);
                return;
            }
            if (configStore.getStringProperty(name, key, null) == null)
                return;
            configStore.removeProperty(name, key);
            configStore.save();
        }
    }
}
