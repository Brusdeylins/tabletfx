/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.invoke.MethodHandles;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The property accessors of the tablets, in the three scopes of {@link TabletConfig.Scope}: an application's own
 * properties ({@code tab.<applicationID>}), its display properties in a window of a display setup, and the properties
 * shared by every instance of its class ({@code tab.class.<applicationClass>}). A setter registers the application
 * with the {@link LayoutStore} it belongs to and writes through the same {@link ConfigStore}.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
final class LayoutProperties
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    /* The layout the setters register an application with. */
    private final LayoutStore store;

    // The PropertyManager for configuration
    private final ConfigStore propertyManager;


    /**
     * @param store           the layout the setters register an application with
     * @param propertyManager the configuration the layout reads and writes
     */
    LayoutProperties(LayoutStore store, ConfigStore propertyManager)
    {
        this.store = store;
        this.propertyManager = propertyManager;
    }


    /**
     * Remove a specific property for an application.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to remove
     */
    void removeAppProperty(String applicationID, String key)
    {

        // Ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            log.warn("removeProperty called with null or empty applicationID or key");
            return;
        }

        applicationID = applicationID.trim().toLowerCase();

        // Remove the property for the application ID from the property manager
        String appPrefix = "tab." + applicationID;
        removeHeld(appPrefix, key);
    }


    /**
     * Removes a property and saves — only if the store holds it: an absent key leaves nothing to write.
     *
     * @param section the section of the property
     * @param key     the key of the property
     */
    private void removeHeld(String section, String key)
    {
        if (propertyManager.getStringProperty(section, key, null) == null)
            return;
        propertyManager.removeProperty(section, key);
        propertyManager.save();
    }


    /**
     * Remove a specific display property for an application in the context of a display setup and
     * window.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to remove
     */
    void removeAppDisplayProperty(
            String displayID, String windowID, String applicationID, String key)
    {

        // Ensure parameters are not null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            log.warn(
                    "removeDisplayProperty called with null or empty displayID, windowID, applicationID or key");
            return;
        }

        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Remove the property for the display ID from the property manager
        String displayPrefix = LayoutStore.windowSection(displayID, windowID) + "." + applicationID;
        removeHeld(displayPrefix, key);
    }


    /**
     * Get getter for a specific property of an application.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @return the value of the property for the application
     * @throws ConfigNotFoundException if the property does not exist or parameters are invalid
     */
    String getAppStringProperty(String applicationID, String key)
            throws ConfigNotFoundException
    {

        // ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            throw new ConfigNotFoundException(
                    "getAppStringProperty called with null or empty applicationID or key");
        }
        applicationID = applicationID.trim().toLowerCase();

        String appPrefix = "tab." + applicationID;
        return propertyManager.getStringProperty(appPrefix, key);
    }


    /**
     * Get a specific property for an application with default value.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @param defaultValue  the default value to return if property not found or parameters invalid
     * @return the value of the property for the application, or defaultValue if not found
     */
    String getAppStringProperty(String applicationID, String key, String defaultValue)
    {
        String value = storedValue(appSection(applicationID), key);
        return value != null ? value : defaultValue;
    }


    /**
     * Set a specific property for an application.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to set
     * @param value         the value of the property to set
     */
    void setAppStringProperty(String applicationID, String key, String value)
    {

        // ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()
                || value == null
                || value.trim().isEmpty()) {
            /*
             * Name the argument that is actually missing — the old wording
             * blamed the applicationID for what was usually an empty value,
             * and sent readers hunting in the wrong place.
             */
            log.warn("setAppStringProperty rejected: {} is null/empty (applicationID={} key={} value={})",
                    applicationID == null || applicationID.trim().isEmpty()
                            ? "applicationID"
                            : key == null || key.trim().isEmpty() ? "key" : "value",
                    applicationID, key, value);
            return;
        }
        applicationID = applicationID.trim().toLowerCase();

        // add the application ID to the global list if not already done
        store.addApplicationID(applicationID);

        String appPrefix = "tab." + applicationID;
        if (holds(appPrefix, key, value))
            return;
        propertyManager.setStringProperty(appPrefix, key, value);
        propertyManager.save();
    }


    /**
     * Whether the store holds {@code value} under {@code section.key} already — a setter then writes no file.
     *
     * @param section the section of the property
     * @param key     the key of the property
     * @param value   the value as the store keeps it
     * @return true if the stored value equals it
     */
    private boolean holds(String section, String key, String value)
    {
        return value.equals(propertyManager.getStringProperty(section, key, null));
    }


    /**
     * Whether a null or blank argument.
     *
     * @param value the argument
     * @return true if null or blank
     */
    private static boolean isBlank(String value)
    {
        return value == null || value.trim().isEmpty();
    }


    /**
     * The section of an application's properties, the one of {@link #getAppStringProperty(String, String)}.
     *
     * @param applicationID the ID of the application
     * @return the section, or null for a null or blank ID
     */
    private static String appSection(String applicationID)
    {
        return isBlank(applicationID) ? null : "tab." + applicationID.trim().toLowerCase();
    }


    /**
     * The section of an application's display properties in a window, the one of
     * {@link #getAppDisplayStringProperty(String, String, String, String)}.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @return the section, or null if an ID is null or blank
     */
    private static String appDisplaySection(String displayID, String windowID, String applicationID)
    {
        if (isBlank(displayID) || isBlank(windowID) || isBlank(applicationID))
            return null;
        return LayoutStore.windowSection(displayID.trim().toLowerCase(), windowID.trim().toLowerCase()) + "."
                + applicationID.trim().toLowerCase();
    }


    /**
     * The stored value of a defaulted getter — looked up without an exception, as an absent key is the common
     * case of a restore and a {@link ConfigNotFoundException} would build a stack trace for each.
     *
     * @param section the section, null if an ID was null or blank
     * @param key     the key
     * @return the stored value, or null if absent or an argument is null or blank
     */
    private String storedValue(String section, String key)
    {
        return section == null || isBlank(key) ? null : propertyManager.getStringProperty(section, key, null);
    }


    /* ── CLASS-level (per-app-class, shared across all instances) ─────── */


    /**
     * Returns the section prefix used for class-level properties: every
     * tab-app instance of the same {@code applicationClass} reads and
     * writes the same property pool. Distinct from instance-level keys
     * ({@code tab.<applicationID>}) because there is no UUID component.
     */
    private static String classPrefix(String applicationClass)
    {
        return "tab.class." + applicationClass.trim().toLowerCase();
    }


    /**
     * Get a class-level string property — shared across every tab instance
     * of the same {@code applicationClass}. Throws when not found.
     *
     * @param applicationClass the simple class name of the concrete app
     * @param key              the property key (must not be null / empty)
     * @return the property value
     * @throws ConfigNotFoundException if the property is not set
     */
    String getAppClassStringProperty(String applicationClass, String key)
            throws ConfigNotFoundException
    {
        if (applicationClass == null
                || applicationClass.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            throw new ConfigNotFoundException(
                    "getAppClassStringProperty called with null or empty applicationClass or key");
        }
        return propertyManager.getStringProperty(classPrefix(applicationClass), key);
    }


    /**
     * Get a class-level string property with default fallback — never throws.
     */
    String getAppClassStringProperty(String applicationClass, String key, String defaultValue)
    {
        String value = storedValue(isBlank(applicationClass) ? null : classPrefix(applicationClass), key);
        return value != null ? value : defaultValue;
    }


    /**
     * Set a class-level string property. Effective for every existing and
     * future tab-app instance of the same {@code applicationClass} that
     * does not have an instance-level override for the same {@code key}.
     */
    void setAppClassStringProperty(String applicationClass, String key, String value)
    {
        if (applicationClass == null
                || applicationClass.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()
                || value == null) {
            log.warn("setAppClassStringProperty called with null or empty applicationClass, key or value");
            return;
        }
        if (holds(classPrefix(applicationClass), key, value))
            return;
        propertyManager.setStringProperty(classPrefix(applicationClass), key, value);
        propertyManager.save();
    }


    /**
     * Get a class-level boolean property — shared across every tab instance
     * of the same {@code applicationClass}.
     */
    boolean getAppClassBooleanProperty(String applicationClass, String key)
            throws ConfigNotFoundException
    {
        return Boolean.parseBoolean(getAppClassStringProperty(applicationClass, key));
    }


    boolean getAppClassBooleanProperty(String applicationClass, String key, boolean defaultValue)
    {
        String value = getAppClassStringProperty(applicationClass, key, null);
        return value != null ? Boolean.parseBoolean(value) : defaultValue;
    }


    void setAppClassBooleanProperty(String applicationClass, String key, boolean value)
    {
        setAppClassStringProperty(applicationClass, key, Boolean.toString(value));
    }


    /**
     * Get a class-level int property.
     */
    int getAppClassIntProperty(String applicationClass, String key)
            throws ConfigNotFoundException
    {
        try {
            return Integer.parseInt(getAppClassStringProperty(applicationClass, key));
        } catch (NumberFormatException e) {
            throw new ConfigNotFoundException(
                    "getAppClassIntProperty value is not a valid integer for class=" + applicationClass + ", key="
                            + key);
        }
    }


    int getAppClassIntProperty(String applicationClass, String key, int defaultValue)
    {
        String value = getAppClassStringProperty(applicationClass, key, null);
        if (value == null)
            return defaultValue;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }


    void setAppClassIntProperty(String applicationClass, String key, int value)
    {
        setAppClassStringProperty(applicationClass, key, Integer.toString(value));
    }


    /**
     * Remove a class-level property.
     */
    void removeAppClassProperty(String applicationClass, String key)
    {
        if (applicationClass == null
                || applicationClass.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            log.warn("removeAppClassProperty called with null or empty applicationClass or key");
            return;
        }
        removeHeld(classPrefix(applicationClass), key);
    }


    /**
     * The getter for a specific property of an application in the context of a display setup and
     * window.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @return the value of the property for the display
     * @throws ConfigNotFoundException if the property does not exist or parameters are invalid
     */
    String getAppDisplayStringProperty(
            String displayID, String windowID, String applicationID, String key)
            throws ConfigNotFoundException
    {

        // Ensure parameters are not null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            throw new ConfigNotFoundException(
                    "getAppDisplayStringProperty called with null or empty displayID, windowID, applicationID or key");
        }

        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Get the display ID from the property manager
        String displayPrefix = LayoutStore.windowSection(displayID, windowID) + "." + applicationID;
        return propertyManager.getStringProperty(displayPrefix, key);
    }


    /**
     * Get a specific property for an application in display context with default value.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @param defaultValue  the default value to return if property not found or parameters invalid
     * @return the value of the property for the display, or defaultValue if not found
     */
    String getAppDisplayStringProperty(
            String displayID,
            String windowID,
            String applicationID,
            String key,
            String defaultValue)
    {
        String value = storedValue(appDisplaySection(displayID, windowID, applicationID), key);
        return value != null ? value : defaultValue;
    }


    /**
     * Set a specific property for an application in the context of a display setup and window.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to set
     * @param value         the value of the property to set
     */
    void setAppDisplayStringProperty(
            String displayID, String windowID, String applicationID, String key, String value)
    {

        // Ensure parameters are not null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()
                || value == null
                || value.trim().isEmpty()) {
            log.warn(
                    "setAppDisplayStringProperty called with null or empty displayID, windowID, applicationID, key or value");
            return;
        }
        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Register the display setup, the window and the application if not already done
        store.addApplicationID(displayID, windowID, applicationID);

        // Set the property for the display ID in the property manager
        String displayPrefix = LayoutStore.windowSection(displayID, windowID) + "." + applicationID;
        if (holds(displayPrefix, key, value))
            return;
        propertyManager.setStringProperty(displayPrefix, key, value);
        propertyManager.save();
    }


    /**
     * Get a specific integer property for an application.
     *
     * @param applicationID the ID of the application to remove
     * @return the value of the property for the application
     * @throws ConfigNotFoundException if the property does not exist or parameters are invalid
     */
    int getAppIntProperty(String applicationID, String key)
            throws ConfigNotFoundException
    {

        // ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            throw new ConfigNotFoundException(
                    "getAppIntProperty called with null or empty applicationID or key");
        }
        applicationID = applicationID.trim().toLowerCase();

        String appPrefix = "tab." + applicationID;
        return propertyManager.getIntProperty(appPrefix, key);
    }


    /**
     * Get a specific integer property for an application with default value.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @param defaultValue  the default value to return if property not found or parameters invalid
     * @return the value of the property for the application, or defaultValue if not found
     */
    int getAppIntProperty(String applicationID, String key, int defaultValue)
    {
        /* one lookup: the store's defaulted getter, which answers an absent or unparsable value with the default */
        String section = appSection(applicationID);
        return section == null || isBlank(key)
                ? defaultValue
                : propertyManager.getIntProperty(section, key, defaultValue);
    }


    /**
     * Set a specific integer property for an application.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to set
     * @param value         the value of the property to set
     */
    void setAppIntProperty(String applicationID, String key, int value)
    {

        // ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            log.warn("setAppIntProperty called with null or empty applicationID or key");
            return;
        }
        applicationID = applicationID.trim().toLowerCase();

        // add the application ID to the global list if not already done
        store.addApplicationID(applicationID);

        String appPrefix = "tab." + applicationID;
        if (holds(appPrefix, key, Integer.toString(value)))
            return;
        propertyManager.setIntProperty(appPrefix, key, value);
        propertyManager.save();
    }


    /**
     * Get a specific integer property for an application in the context of a display setup and
     * window.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @return the value of the property for the display
     * @throws ConfigNotFoundException if the property does not exist or parameters are invalid
     */
    int getAppDisplayIntProperty(
            String displayID, String windowID, String applicationID, String key)
            throws ConfigNotFoundException
    {

        // Ensure parameters are not null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            throw new ConfigNotFoundException(
                    "getAppDisplayIntProperty called with null or empty displayID, windowID, applicationID or key");
        }

        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Get the display ID from the property manager
        String displayPrefix = LayoutStore.windowSection(displayID, windowID) + "." + applicationID;
        return propertyManager.getIntProperty(displayPrefix, key);
    }


    /**
     * Get a specific integer property for an application in display context with default value.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @param defaultValue  the default value to return if property not found or parameters invalid
     * @return the value of the property for the display, or defaultValue if not found
     */
    int getAppDisplayIntProperty(
            String displayID, String windowID, String applicationID, String key, int defaultValue)
    {
        /* one lookup, as in getAppIntProperty */
        String section = appDisplaySection(displayID, windowID, applicationID);
        return section == null || isBlank(key)
                ? defaultValue
                : propertyManager.getIntProperty(section, key, defaultValue);
    }


    /**
     * Set a specific integer property for an application in the context of a display setup and
     * window.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to set
     * @param value         the value of the property to set
     */
    void setAppDisplayIntProperty(
            String displayID, String windowID, String applicationID, String key, int value)
    {

        // Ensure parameters are not null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            log.warn(
                    "setAppDisplayIntProperty called with null or empty displayID, windowID, applicationID or key");
            return;
        }
        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Register the display setup, the window and the application if not already done
        store.addApplicationID(displayID, windowID, applicationID);

        // Set the property for the display ID in the property manager
        String displayPrefix = LayoutStore.windowSection(displayID, windowID) + "." + applicationID;
        if (holds(displayPrefix, key, Integer.toString(value)))
            return;
        propertyManager.setIntProperty(displayPrefix, key, value);
        propertyManager.save();
    }


    /**
     * Get a specific boolean property for an application.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @return the value of the property for the application
     * @throws ConfigNotFoundException if the property does not exist or parameters are invalid
     */
    boolean getAppBooleanProperty(String applicationID, String key)
            throws ConfigNotFoundException
    {
        // ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            throw new ConfigNotFoundException(
                    "getAppBooleanProperty called with null or empty applicationID or key");
        }
        applicationID = applicationID.trim().toLowerCase();

        String appPrefix = "tab." + applicationID;
        return propertyManager.getBooleanProperty(appPrefix, key);
    }


    /**
     * Get a specific boolean property for an application with default value.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @param defaultValue  the default value to return if property not found or parameters invalid
     * @return the value of the property for the application, or defaultValue if not found
     */
    boolean getAppBooleanProperty(String applicationID, String key, boolean defaultValue)
    {
        /* one lookup, as in getAppIntProperty */
        String section = appSection(applicationID);
        return section == null || isBlank(key)
                ? defaultValue
                : propertyManager.getBooleanProperty(section, key, defaultValue);
    }


    /**
     * Set a specific boolean property for an application.
     *
     * @param applicationID the ID of the application
     * @param key           the key of the property to set
     * @param value         the value of the property to set
     */
    void setAppBooleanProperty(String applicationID, String key, boolean value)
    {
        // ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            log.warn("setAppBooleanProperty called with null or empty applicationID or key");
            return;
        }
        applicationID = applicationID.trim().toLowerCase();

        // add the application ID to the global list if not already done
        store.addApplicationID(applicationID);

        String appPrefix = "tab." + applicationID;
        if (holds(appPrefix, key, Boolean.toString(value)))
            return;
        propertyManager.setBooleanProperty(appPrefix, key, value);
        propertyManager.save();
    }


    /**
     * Get a specific boolean property for an application in the context of a display setup and
     * window.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @return the value of the property for the display
     * @throws ConfigNotFoundException if the property does not exist or parameters are invalid
     */
    boolean getAppDisplayBooleanProperty(
            String displayID, String windowID, String applicationID, String key)
            throws ConfigNotFoundException
    {
        // Ensure parameters are not null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            throw new ConfigNotFoundException(
                    "getAppDisplayBooleanProperty called with null or empty displayID, windowID, applicationID or key");
        }

        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Get the display ID from the property manager
        String displayPrefix = LayoutStore.windowSection(displayID, windowID) + "." + applicationID;
        return propertyManager.getBooleanProperty(displayPrefix, key);
    }


    /**
     * Get a specific boolean property for an application in display context with default value.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to get
     * @param defaultValue  the default value to return if property not found or parameters invalid
     * @return the value of the property for the display, or defaultValue if not found
     */
    boolean getAppDisplayBooleanProperty(
            String displayID,
            String windowID,
            String applicationID,
            String key,
            boolean defaultValue)
    {
        /* one lookup, as in getAppIntProperty */
        String section = appDisplaySection(displayID, windowID, applicationID);
        return section == null || isBlank(key)
                ? defaultValue
                : propertyManager.getBooleanProperty(section, key, defaultValue);
    }


    /**
     * Set a specific boolean property for an application in the context of a display setup and
     * window.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application
     * @param key           the key of the property to set
     * @param value         the value of the property to set
     */
    void setAppDisplayBooleanProperty(
            String displayID, String windowID, String applicationID, String key, boolean value)
    {
        // Ensure parameters are not null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()
                || key == null
                || key.trim().isEmpty()) {
            log.warn(
                    "setAppDisplayBooleanProperty called with null or empty displayID, windowID, applicationID or key");
            return;
        }
        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Register the display setup, the window and the application if not already done
        store.addApplicationID(displayID, windowID, applicationID);

        // Set the property for the display ID in the property manager
        String displayPrefix = LayoutStore.windowSection(displayID, windowID) + "." + applicationID;
        if (holds(displayPrefix, key, Boolean.toString(value)))
            return;
        propertyManager.setBooleanProperty(displayPrefix, key, value);
        propertyManager.save();
    }
}
