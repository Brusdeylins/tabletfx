/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;


/**
 * The exchangeable store of TabletFX: windows, display setups, tab order and the configuration of the tablets, as
 * {@code section.key} values. The host hands it over in the {@link TabletEnvironment}; {@link FileConfigStore} is
 * the default.
 *
 * <p>
 * Thread safety: TabletFX calls a store from the FX application thread and, for the window placements, from the
 * single persistence thread of each window group — concurrently. An implementation makes every single call safe
 * under that concurrent use: a getter sees the value of a setter another thread has returned from, and the
 * {@link #save()}s are serialized against each other, each replacing the stored medium whole — never a half-written
 * one. A sequence of calls (several setters, a prefix rename) is not atomic: a concurrent reader or save may see it
 * midway. A batch only defers the saves of its owner thread, it locks out no other thread.
 *
 * <p>
 * The integer and boolean values are strings to a store: their accessors work on the string ones by default.
 *
 * @author Matthias Brusdeylins
 */
public interface ConfigStore
{

    /**
     * Loads the stored configuration. Every window group calls it once on its store: a store shared by several groups
     * keeps the values set since the first call.
     */
    void load();


    /** Saves the configuration — held back while the calling thread holds a batch. */
    void save();


    /**
     * Holds back the {@link #save()}s of the calling thread until the matching {@link #endBatch()},
     * which saves once if one was held back. Reentrant; other threads keep saving at once, or hold a batch of
     * their own at the same time.
     *
     * @since 0.1.0
     */
    void beginBatch();


    /**
     * Ends one {@link #beginBatch()} level; the outermost one saves once if a save was held back.
     *
     * @throws IllegalStateException when the calling thread holds no batch
     * @since 0.1.0
     */
    void endBatch();


    /**
     * Get a String property
     *
     * @param section the section of the property (must not be null or empty)
     * @param key     the key of the property (must not be null or empty)
     * @throws ConfigNotFoundException if the property does not exist
     * @return the property value as String
     */
    String getStringProperty(String section, String key) throws ConfigNotFoundException;


    /**
     * Get a String property with default value (no exception)
     *
     * @param section      the section of the property (must not be null or empty)
     * @param key          the key of the property (must not be null or empty)
     * @param defaultValue the default value to return if property not found or parameters invalid
     * @return the property value or defaultValue if not found/invalid parameters
     */
    String getStringProperty(String section, String key, String defaultValue);


    /**
     * Set a String property
     *
     * @param section the section of the property
     * @param key     the key of the property
     * @param value   the value of the property
     */
    void setStringProperty(String section, String key, String value);


    /**
     * Remove a property
     *
     * @param section the section of the property
     * @param key     the key of the property
     */
    void removeProperty(String section, String key);


    /**
     * Remove all properties with a given prefix
     *
     * @param prefix the prefix of the properties to remove
     */
    void removePropertiesWithPrefix(String prefix);


    /**
     * Rename all properties with a given old prefix to a new prefix
     *
     * @param oldPrefix the old prefix of the properties to rename
     * @param newPrefix the new prefix of the properties
     */
    void renamePropertiesWithPrefix(String oldPrefix, String newPrefix);


    /**
     * Get an integer property
     *
     * @param section the section of the property (must not be null or empty)
     * @param key     the key of the property (must not be null or empty)
     * @throws ConfigNotFoundException if the property does not exist or is no integer
     * @return the property value as int
     */
    default int getIntProperty(String section, String key) throws ConfigNotFoundException
    {
        String value = getStringProperty(section, key);
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new ConfigNotFoundException("Cannot parse integer value: " + value + " for " + section + "." + key);
        }
    }


    /**
     * Get an integer property with default value (no exception)
     *
     * @param section      the section of the property (must not be null or empty)
     * @param key          the key of the property (must not be null or empty)
     * @param defaultValue the default value to return if property not found, no integer or parameters invalid
     * @return the property value or defaultValue if not found/no integer/invalid parameters
     */
    default int getIntProperty(String section, String key, int defaultValue)
    {
        String value = getStringProperty(section, key, null);
        try {
            return value != null ? Integer.parseInt(value.trim()) : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }


    /**
     * Set an integer property
     *
     * @param section the section of the property
     * @param key     the key of the property
     * @param value   the value of the property
     */
    default void setIntProperty(String section, String key, int value)
    {
        setStringProperty(section, key, Integer.toString(value));
    }


    /**
     * Get a Boolean property
     *
     * @param section the section of the property (must not be null or empty)
     * @param key     the key of the property (must not be null or empty)
     * @throws ConfigNotFoundException if the property does not exist
     * @return the property value as boolean
     */
    default boolean getBooleanProperty(String section, String key) throws ConfigNotFoundException
    {
        return Boolean.parseBoolean(getStringProperty(section, key).trim());
    }


    /**
     * Get a Boolean property with default value (no exception)
     *
     * @param section      the section of the property (must not be null or empty)
     * @param key          the key of the property (must not be null or empty)
     * @param defaultValue the default value to return if property not found or parameters invalid
     * @return the property value or defaultValue if not found/invalid parameters
     */
    default boolean getBooleanProperty(String section, String key, boolean defaultValue)
    {
        String value = getStringProperty(section, key, null);
        return value != null ? Boolean.parseBoolean(value.trim()) : defaultValue;
    }


    /**
     * Set a Boolean property
     *
     * @param section the section of the property
     * @param key     the key of the property
     * @param value   the value of the property
     */
    default void setBooleanProperty(String section, String key, boolean value)
    {
        setStringProperty(section, key, Boolean.toString(value));
    }
}
