/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

/**
 * The configuration of a {@link Tablet}, in three scopes. Closing a tab clears its configuration, moving a tab takes
 * it along.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public interface TabletConfig
{

    /**
     * The scope of a configuration value.
     * <ul>
     * <li>{@link #INSTANCE}: per-tab-instance — keyed by {@code tabletID}.
     * Used for the state of one tab, such as what it shows. The keys {@code title} and {@code app-type} are the
     * framework's own: an access to them throws an {@link IllegalArgumentException}.</li>
     * <li>{@link #DISPLAY}: per-display+window+tablet — keyed by
     * {@code (displayID, windowID, tabletID)}. Used for layout state
     * that travels with the display configuration.</li>
     * <li>{@link #CLASS}: per tablet type, shared across all instances of the
     * same type. Keyed by the lower-cased tablet type. Used for
     * cross-instance defaults that propagate to every tablet of the same
     * type.</li>
     * </ul>
     */
    enum Scope {
        INSTANCE, DISPLAY, CLASS
    }

    /**
     * Get a property value for the given scope and key.
     *
     * @param scope the scope of the property
     * @param key   the key of the property
     * @return the value of the property
     * @throws ConfigNotFoundException if the property is not found
     */
    String getStringProperty(Scope scope, String key) throws ConfigNotFoundException;


    /**
     * Get a property value for the given scope and key.
     *
     * @param scope        the scope of the property
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property or the default value if not set
     */
    String getStringProperty(Scope scope, String key, String defaultValue);


    /**
     * Set a property value for the given scope and key.
     *
     * @param scope the scope of the property
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    void setStringProperty(Scope scope, String key, String value);


    /**
     * Get a boolean property value for the given scope and key.
     *
     * @param scope the scope of the property
     * @param key   the key of the property
     * @return the value of the property
     * @throws ConfigNotFoundException if the property is not found
     */
    boolean getBooleanProperty(Scope scope, String key) throws ConfigNotFoundException;


    /**
     * Get a boolean property value for the given scope and key.
     *
     * @param scope        the scope of the property
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property or the default value if not set
     */
    boolean getBooleanProperty(Scope scope, String key, boolean defaultValue);


    /**
     * Set a boolean property value for the given scope and key.
     *
     * @param scope the scope of the property
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    void setBooleanProperty(Scope scope, String key, boolean value);


    /**
     * Get an integer property value for the given scope and key.
     *
     * @param scope the scope of the property
     * @param key   the key of the property
     * @return the value of the property
     * @throws ConfigNotFoundException if the property is not found
     */
    int getIntProperty(Scope scope, String key) throws ConfigNotFoundException;


    /**
     * Get an integer property value for the given scope and key.
     *
     * @param scope        the scope of the property
     * @param key          the key of the property
     * @param defaultValue the default value to return if the property is not set
     * @return the value of the property or the default value if not set
     */
    int getIntProperty(Scope scope, String key, int defaultValue);


    /**
     * Set an integer property value for the given scope and key.
     *
     * @param scope the scope of the property
     * @param key   the key of the property
     * @param value the value to set for the property
     */
    void setIntProperty(Scope scope, String key, int value);


    /**
     * Remove a property for the given scope and key.
     *
     * @param scope the scope of the property
     * @param key   the key of the property to remove
     */
    void removeProperty(Scope scope, String key);


    /**
     * Runs {@code work} inside one save batch of the calling thread: the whole-file saves of its property
     * writes become one write when it ends, also when it throws. Reentrant — it nests inside a batch the
     * thread holds already.
     *
     * @param work the property changes to save together
     * @since 0.1.0
     */
    void inSaveBatch(Runnable work);
}
