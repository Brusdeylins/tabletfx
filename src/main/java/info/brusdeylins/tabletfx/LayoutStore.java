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
 * The property manager class for the TabletPane. Here all Display-IDs, Window-IDs and
 * Application-IDs are managed. Each Application can have its own application global und tab
 * specific configuration.
 *
 * <p>
 * A host only constructs it over its {@link ConfigStore}; the id registry and the property accessors are
 * package-private — the tab bar and the tablets reach them, a host reads and writes a tablet's configuration through
 * {@link TabletConfig}.
 *
 * @author Matthias Brusdeylins
 */
public class LayoutStore
{

    // Logger
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // The PropertyManager for configuration
    private ConfigStore propertyManager;

    /* The tablets' property accessors over the same configuration, from the constructor on. */
    private final LayoutProperties properties;

    /**
     * The constructor for the TabletPaneConfig.
     *
     * @param propertyManager the PropertyManager to use for configuration
     */
    public LayoutStore(
            ConfigStore propertyManager)
    {
        this.propertyManager = propertyManager;
        this.propertyManager.load();
        this.properties = new LayoutProperties(this, propertyManager);
    }


    /**
     * Get the PropertyManager for configuration.
     *
     * @return the PropertyManager used for configuration
     */
    ConfigStore getPropertyManager()
    {
        return propertyManager;
    }


    /**
     * The tablets' property accessors — in their three scopes, over the same configuration.
     *
     * @return the property accessors
     */
    LayoutProperties properties()
    {
        return properties;
    }


    /**
     * Runs {@code work} inside one save batch of the calling thread: the whole-file saves of its steps
     * become one write when it ends, also when it throws. Nests inside a batch the thread holds already
     * (the staggered restore's); the values written and their final state stay the same.
     *
     * @param work the configuration changes to save together
     * @since 0.1.0
     */
    void inSaveBatch(Runnable work)
    {
        propertyManager.beginBatch();
        try {
            work.run();
        } finally {
            propertyManager.endBatch();
        }
    }


    /**
     * The property section of a window under a display setup, {@code tab.<display-id>.<window-id>}: it holds
     * the window's application ids and placement, and prefixes the sections of its applications.
     *
     * @param displayId the display setup id
     * @param windowId  the window id
     * @return the section
     */
    static String windowSection(String displayId, String windowId)
    {
        return "tab." + displayId + "." + windowId;
    }


    /**
     * returns the next display setup ID.
     *
     * @return the next display setup ID as an integer
     */
    int getNextDisplaySetupID()
    {

        // get the property of the next display setup ID
        int nextID = propertyManager.getIntProperty("tab", "max-set-id", 0);

        // increment the next ID
        nextID++;
        propertyManager.setIntProperty("tab", "max-set-id", nextID);
        propertyManager.save();

        // return the next ID
        return nextID;
    }


    /**
     * returns the next window ID
     *
     * @return the next window ID as an integer
     */
    int getNextWindowID()
    {

        // get the propery of the next window ID
        int nextID = propertyManager.getIntProperty("tab", "max-win-id", 1);

        // increment the next ID
        nextID++;
        propertyManager.setIntProperty("tab", "max-win-id", nextID);
        propertyManager.save();

        // return the next ID
        return nextID;
    }


    /**
     * returns the next application ID
     *
     * @return the next application ID as an integer
     */
    int getNextApplicationID()
    {

        // get the propery of the next application ID
        int nextID = propertyManager.getIntProperty("tab", "max-app-id", 0);

        // increment the next ID
        nextID++;
        propertyManager.setIntProperty("tab", "max-app-id", nextID);
        propertyManager.save();

        // return the next ID
        return nextID;
    }


    /**
     * Get the display ID for a given display ID hash.
     *
     * @param displayIdHash the hash of the display ID
     * @return the display ID as an integer
     */
    int getDisplayIdForHash(String displayIdHash)
    {
        // Check if the display ID is null or empty
        if (displayIdHash == null || displayIdHash.trim().isEmpty()) {
            log.warn("getDisplayIdForHash called with null or empty displayIdHash");
            return -1;
        }
        String hash = displayIdHash.trim();

        // Check if entry for this hash already exists
        try {
            return propertyManager.getIntProperty("tab.set-hash", hash);
        } catch (ConfigNotFoundException e) {
            // Hash not found - create the new entry, its id counter and win1 in one file write
            int[] displayId = new int[1];
            inSaveBatch(() -> {
                displayId[0] = getNextDisplaySetupID();
                propertyManager.setIntProperty("tab.set-hash", hash, displayId[0]);

                // Assign all existing applications to Win1 in the new display setup
                assignAllApplicationsToWin1ForDisplaySetup(displayId[0]);

                // Save immediately
                propertyManager.save();
            });
            return displayId[0];
        }
    }


    /**
     * Get the list of all application IDs.
     *
     * @return list of strings with all application IDs
     */
    String[] getApplicationIDs()
    {

        // Get the application IDs from the property manager
        try {
            String idStr = propertyManager.getStringProperty("tab", "app-ids");
            if (idStr.trim().isEmpty()) {
                return new String[0];
            }
            String[] ids = idStr.split(",");
            if (ids == null || ids.length == 0) {
                return new String[0];
            }
            return ids;
        } catch (ConfigNotFoundException e) {
            return new String[0];
        }
    }


    /**
     * Add a new application ID to the list of application IDs if not existing. It will also add the
     * application ID to all win1 in all display sets. IMPORTANT: if app sould be added to an other
     * window, move it afterwards!
     *
     * @return true if the application ID was added, false if not added (e.g. if it was already
     *         existing, or if the ID was null or empty)
     * @throws IllegalStateException when another thread holds a save batch
     */
    boolean addApplicationID(String applicationID)
    {

        // Check if the application ID is null or empty
        if (applicationID == null || applicationID.trim().isEmpty()) {
            return false;
        }
        applicationID = applicationID.trim().toLowerCase();

        // Application ID already exists, do not add it again — and open no save batch for it
        if (listContains(propertyManager.getStringProperty("tab", "app-ids", null), applicationID))
            return false;

        // One save batch, so the list and every display setup's win1 go in one file write
        String addedID = applicationID;
        inSaveBatch(() -> {
            registerGlobally(addedID);

            // also add the application ID to all win1 in all display sets
            // IMPORTANT: if app sould be added to an other window, move it afterwards
            String[] displaySetupIDs = this.getDisplaySetupIDs();
            for (String displayID : displaySetupIDs) {
                this.addApplicationID(displayID, "win1", addedID);
            }

            propertyManager.save();
        });

        return true;
    }


    /**
     * Set the list of application IDs in the order of the tabs. This is used to reset the
     * application IDs for a specific window in a display setup. It is ensured that all application
     * IDs of the window are added to the list, even if one was forgotten.
     *
     * @param displayID      the ID of the display setup
     * @param windowID       the ID of the window
     * @param applicationIDs the list of application IDs to set
     * @return list of strings with all application IDs
     */
    String[] setApplicationIDsForWindow(
            String displayID, String windowID, String[] applicationIDs)
    {

        // Check if the display ID, window ID or application IDs are null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationIDs == null
                || applicationIDs.length == 0) {
            log.warn(
                    "setApplicationIDsForWindow called with null or empty displayID, windowID or applicationIDs");
            return new String[0];
        }
        String display = displayID.trim().toLowerCase();
        String window = windowID.trim().toLowerCase();
        String[] requested = applicationIDs;

        // One save batch, so the registrations, the moves and the window's list go in one file write
        inSaveBatch(() -> writeApplicationIDsForWindow(display, window, requested));

        return this.getApplicationIDs(display, window);
    }


    /**
     * The body of {@link #setApplicationIDsForWindow}, inside its save batch.
     *
     * @param displayID      the normalized ID of the display setup
     * @param windowID       the normalized ID of the window
     * @param applicationIDs the list of application IDs to set
     */
    private void writeApplicationIDsForWindow(String displayID, String windowID, String[] applicationIDs)
    {
        // ensure the window ID (and with it the display ID) is added to the global list
        this.addWindowID(displayID, windowID);

        // ensure no current application IDs is missing in the new list
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty(
                    windowSection(displayID, windowID), "app-ids");
        } catch (ConfigNotFoundException e) {
            currentIDs = null;
        }
        if (currentIDs != null && !currentIDs.trim().isEmpty()) {
            String[] existingIDs = currentIDs.split(",");
            for (String id : existingIDs) {
                boolean found = false;
                for (String appID : applicationIDs) {
                    if (appID.trim().equalsIgnoreCase(id.trim())) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    // add the forgotten application ID to the list
                    String[] newAppIDs = new String[applicationIDs.length + 1];
                    System.arraycopy(applicationIDs, 0, newAppIDs, 0, applicationIDs.length);
                    newAppIDs[applicationIDs.length] = id.trim();
                    applicationIDs = newAppIDs;
                }
            }
        }

        // Create a StringBuilder to hold the new list of IDs
        StringBuilder sb = new StringBuilder();
        for (String applicationID : applicationIDs) {
            if (applicationID != null && !applicationID.trim().isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(",");
                }
                sb.append(applicationID.trim().toLowerCase());

                // ensure that the application ID is added to the global list
                if (this.addApplicationID(applicationID) && !windowID.equals("win1")) {
                    this.moveApplicationID(displayID, "win1", windowID, applicationID);
                }
            }
        }

        // Set the new list of IDs in the property manager for the given display and
        // window
        propertyManager.setStringProperty(
                windowSection(displayID, windowID), "app-ids", sb.toString());
        propertyManager.save();
    }


    /**
     * Remove an application ID from the list of application IDs.
     *
     * @return list of strings with all application IDs
     * @throws IllegalStateException when another thread holds a save batch
     */
    String[] removeApplicationID(String applicationID)
    {

        // Check if the application ID is null or empty
        if (applicationID == null || applicationID.trim().isEmpty()) {
            log.warn("removeApplicationID called with null or empty applicationID");
            return this.getApplicationIDs();
        }
        applicationID = applicationID.trim().toLowerCase();

        // Get the current list of application IDs
        // If no application IDs exist, return an empty list
        // and do not remove anything
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty("tab", "app-ids");
        } catch (ConfigNotFoundException e) {
            return this.getApplicationIDs();
        }
        if (currentIDs.trim().isEmpty()) {
            return this.getApplicationIDs();
        }

        // Split the current IDs into an array
        String[] existingIDs = currentIDs.split(",");
        StringBuilder newIDs = new StringBuilder();

        // Iterate through the existing IDs and build a new list without the removed ID
        for (String id : existingIDs) {
            if (!id.trim().equalsIgnoreCase(applicationID)) {
                if (newIDs.length() > 0) {
                    newIDs.append(",");
                }
                newIDs.append(id.trim());
            }
        }

        // One save batch, so the list and the app's window and global properties go in one file write
        String removedID = applicationID;
        inSaveBatch(() -> {
            // Update the property manager with the new list of IDs
            if (newIDs.length() == 0) {
                // If the new list is empty, remove the property
                propertyManager.removeProperty("tab", "app-ids");
            } else {
                // Otherwise, update the property with the new list
                propertyManager.setStringProperty("tab", "app-ids", newIDs.toString());
            }

            // remove all display/local properties of the app, the application ID is part of
            // the property key
            // e.g. "*.app-id.*" so find all properties with the application ID in the key
            // at various places
            // go through all display ids and windows and remove the properties
            String[] displaySetupIDs = this.getDisplaySetupIDs();
            for (String displayID : displaySetupIDs) {
                String[] windowIDs = this.getWindowIDs(displayID);
                for (String windowID : windowIDs) {
                    removeApplicationID(displayID, windowID, removedID);
                }
            }

            // remove all global properties of the app, the application ID is part of the
            // property key
            String appPrefix = "tab." + removedID + ".";
            propertyManager.removePropertiesWithPrefix(appPrefix);

            // save the changes to the property manager
            propertyManager.save();
        });

        return this.getApplicationIDs();
    }


    /**
     * Get the list of all display setup IDs.
     *
     * @return list of strings with all application IDs
     */
    String[] getDisplaySetupIDs()
    {

        // Get the display setup IDs from the property manager
        String idStr;
        try {
            idStr = propertyManager.getStringProperty("tab", "set-ids");
            if (idStr.trim().isEmpty()) {
                return new String[0];
            }

        } catch (ConfigNotFoundException e) {
            return new String[0];
        }
        String[] ids = idStr.split(",");
        if (ids == null || ids.length == 0) {
            return new String[0];
        }
        return ids;
    }


    /**
     * Add a new display setup ID to the list of display setup IDs.
     *
     * @return list of strings with all display setup IDs
     */
    String[] addDisplaySetupID(String displaySetupID)
    {

        // Check if the display setup ID is null or empty
        if (displaySetupID == null || displaySetupID.trim().isEmpty()) {
            log.warn("addDisplaySetupID called with null or empty displaySetupID");
            return this.getDisplaySetupIDs();
        }
        displaySetupID = displaySetupID.trim().toLowerCase();

        // Get the current list of display setup IDs
        // If no display setup IDs exist, set the first one
        // and save it to the property manager
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty("tab", "set-ids");
            if (currentIDs.trim().isEmpty()) {
                propertyManager.setStringProperty("tab", "set-ids", displaySetupID);
                propertyManager.save();
                return this.getDisplaySetupIDs();
            }

        } catch (ConfigNotFoundException e) {
            propertyManager.setStringProperty("tab", "set-ids", displaySetupID);
            propertyManager.save();
            return this.getDisplaySetupIDs();
        }

        // check if the display setup ID already exists
        String[] existingIDs = currentIDs.split(",");
        for (String id : existingIDs) {
            if (id.trim().equalsIgnoreCase(displaySetupID)) {
                // Display setup ID already exists, do not add it again
                return this.getDisplaySetupIDs();
            }
        }
        // Display setup ID does not exist, add it to the list
        propertyManager.setStringProperty("tab", "set-ids", currentIDs + "," + displaySetupID);
        propertyManager.save();

        return this.getDisplaySetupIDs();
    }


    /**
     * Remove a display setup ID from the list of display setup IDs.
     *
     * @return list of strings with all display setup IDs
     */
    String[] removeDisplaySetupID(String displayID)
    {

        // Check if the display setup ID is null or empty
        if (displayID == null || displayID.trim().isEmpty()) {
            log.warn("removeDisplaySetupID called with null or empty displayID");
            return this.getDisplaySetupIDs();
        }
        displayID = displayID.trim().toLowerCase();

        // Get the current list of display setup IDs
        // If no display setup IDs exist, return an empty list
        // and do not remove anything
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty("tab", "set-ids");
            if (currentIDs.trim().isEmpty()) {
                return this.getDisplaySetupIDs();
            }

        } catch (ConfigNotFoundException e) {
            return this.getDisplaySetupIDs();
        }

        // Split the current IDs into an array
        String[] existingIDs = currentIDs.split(",");
        StringBuilder newIDs = new StringBuilder();

        // remove the window ID from the display
        propertyManager.removeProperty("tab." + displayID, "win-ids");

        // Iterate through the existing IDs and build a new list without the removed ID
        for (String id : existingIDs) {
            if (!id.trim().equalsIgnoreCase(displayID)) {
                if (newIDs.length() > 0) {
                    newIDs.append(",");
                }
                newIDs.append(id.trim());
            }
        }

        // Update the property manager with the new list of IDs
        if (newIDs.length() == 0) {
            // If the new list is empty, remove the property
            propertyManager.removeProperty("tab", "set-ids");
        } else {
            // Otherwise, update the property with the new list
            propertyManager.setStringProperty("tab", "set-ids", newIDs.toString());
        }

        // remove all windows and applications for the display setup
        // The global application entries stay: an application may still live in another setup;
        // unreferenced ones are purged by LayoutRestorer.purgeOrphanedApplications.
        String prefix = "tab." + displayID + ".";
        propertyManager.removePropertiesWithPrefix(prefix);

        // save the changes to the property manager
        propertyManager.save();

        return this.getDisplaySetupIDs();
    }


    /**
     * Get the list of all window IDs (under a display id).
     *
     * @return list of strings with all window IDs
     */
    String[] getWindowIDs(String displayID)
    {

        // Check if the display ID is null or empty
        if (displayID == null || displayID.trim().isEmpty()) {
            log.warn("getWindowIDs called with null or empty displayID");
            return new String[0];
        }
        displayID = displayID.trim().toLowerCase();

        // Get the window IDs from the property manager for the given display ID
        String idStr;
        try {
            idStr = propertyManager.getStringProperty("tab." + displayID, "win-ids");
            if (idStr.trim().isEmpty()) {
                return new String[0];
            }

        } catch (ConfigNotFoundException e) {
            return new String[0];
        }
        String[] ids = idStr.split(",");
        if (ids == null || ids.length == 0) {
            return new String[0];
        }
        return ids;
    }


    /**
     * Add a new window ID to the list of window IDs.
     *
     * @return list of strings with all window IDs
     */
    String[] addWindowID(String displayID, String windowID)
    {

        // Check if the display ID or window ID is null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()) {
            log.warn("addWindowID called with null or empty displayID or windowID");
            return new String[0];
        }
        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();

        // ensure the display ID is added to the global list
        this.addDisplaySetupID(displayID);

        // Get the current list of window IDs for the given display ID
        // If no window IDs exist, set the first one
        // and save it to the property manager
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty("tab." + displayID, "win-ids");
            if (currentIDs.trim().isEmpty()) {
                propertyManager.setStringProperty("tab." + displayID, "win-ids", windowID);
                propertyManager.save();
                return this.getWindowIDs(displayID);
            }

        } catch (ConfigNotFoundException e) {
            propertyManager.setStringProperty("tab." + displayID, "win-ids", windowID);
            propertyManager.save();
            return this.getWindowIDs(displayID);
        }

        // check if the window ID already exists
        String[] existingIDs = currentIDs.split(",");
        for (String id : existingIDs) {
            if (id.trim().equalsIgnoreCase(windowID)) {
                return this.getWindowIDs(displayID);
            }
        }
        // Window ID does not exist, add it to the list
        propertyManager.setStringProperty(
                "tab." + displayID, "win-ids", currentIDs + "," + windowID);
        propertyManager.save();

        return this.getWindowIDs(displayID);
    }


    /**
     * Remove a window ID from the list of window IDs.
     *
     * @return list of strings with all window IDs
     */
    String[] removeWindowID(String displayID, String windowID)
    {

        // Check if the display ID or window ID is null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()) {
            log.warn("removeWindowID called with null or empty displayID or windowID");
            return new String[0];
        }
        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();

        if ("win1".equalsIgnoreCase(windowID)) {
            // win1 is the main window, it cannot be removed
            return this.getWindowIDs(displayID);
        }

        // Get the current list of window IDs for the given display ID
        // If no window IDs exist, return an empty list
        // and do not remove anything
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty("tab." + displayID, "win-ids");
            if (currentIDs.trim().isEmpty()) {
                return this.getWindowIDs(displayID);
            }

        } catch (ConfigNotFoundException e) {
            return this.getWindowIDs(displayID);
        }

        // Split the current IDs into an array
        String[] existingIDs = currentIDs.split(",");
        StringBuilder newIDs = new StringBuilder();

        // Iterate through the existing IDs and build a new list without the removed ID
        for (String id : existingIDs) {
            if (!id.trim().equalsIgnoreCase(windowID)) {
                if (newIDs.length() > 0) {
                    newIDs.append(",");
                }
                newIDs.append(id.trim());
            }
        }

        // One save batch, so the window's list, its display setup and its properties go in one file write
        String display = displayID;
        String window = windowID;
        inSaveBatch(() -> {
            // Update the property manager with the new list of IDs
            if (newIDs.length() == 0) {
                // If the new list is empty, remove the property
                propertyManager.removeProperty("tab." + display, "win-ids");
                removeDisplaySetupID(display);
            } else {
                // Otherwise, update the property with the new list
                propertyManager.setStringProperty("tab." + display, "win-ids", newIDs.toString());
            }

            // remove all application IDs for the window
            // The global application entries stay: an application may have moved to another window
            // (drag-and-drop); unreferenced ones are purged by
            // LayoutRestorer.purgeOrphanedApplications.
            String prefix = windowSection(display, window) + ".";
            propertyManager.removePropertiesWithPrefix(prefix);

            // save the changes to the property manager
            propertyManager.save();
        });

        return this.getWindowIDs(display);
    }


    /**
     * Get the list of all application IDs for a specific display setup and window.
     *
     * @param displayID the ID of the display setup
     * @param windowID  the ID of the window
     * @return list of strings with all application IDs for a window in a display setup
     */
    String[] getApplicationIDs(String displayID, String windowID)
    {

        // Check if the display ID or window ID is null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()) {
            log.warn("getApplicationIDs called with null or empty displayID or windowID");
            return new String[0];
        }
        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();

        // Get the tab IDs from the property manager for the given display ID and window
        // ID
        String idStr;
        try {
            idStr = propertyManager.getStringProperty(
                    windowSection(displayID, windowID), "app-ids");
            if (idStr.trim().isEmpty()) {
                return new String[0];
            }

        } catch (ConfigNotFoundException e) {
            return new String[0];
        }
        String[] ids = idStr.split(",");
        if (ids == null || ids.length == 0) {
            return new String[0];
        }
        return ids;
    }


    /**
     * Add a new application ID to the list of application IDs for a specific display setup and
     * window. It is registered in the global list of application IDs, too; other display setups stay untouched.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application to add
     * @return list of strings with all application IDs for a window in a display setup
     */
    String[] addApplicationID(String displayID, String windowID, String applicationID)
    {

        // Check if the display ID, window ID or application ID is null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()) {
            log.warn(
                    "addApplicationID called with null or empty displayID, windowID or applicationID");
            return new String[0];
        }
        String display = displayID.trim().toLowerCase();
        String window = windowID.trim().toLowerCase();
        String application = applicationID.trim().toLowerCase();

        // Registered already — the common case of every setter — writes nothing and needs no save batch;
        // otherwise one save batch, so the registrations and the window's list go in one file write
        if (!isRegistered(display, window, application))
            inSaveBatch(() -> registerApplicationID(display, window, application));

        return this.getApplicationIDs(display, window);
    }


    /**
     * Whether the display setup, the window and the application are registered and the window lists the
     * application — then {@link #registerApplicationID} would write nothing.
     *
     * @param displayID     the normalized ID of the display setup
     * @param windowID      the normalized ID of the window
     * @param applicationID the normalized ID of the application
     * @return true if all of them are registered
     */
    private boolean isRegistered(String displayID, String windowID, String applicationID)
    {
        return listContains(propertyManager.getStringProperty("tab", "set-ids", null), displayID)
                && listContains(propertyManager.getStringProperty("tab." + displayID, "win-ids", null), windowID)
                && listContains(propertyManager.getStringProperty("tab", "app-ids", null), applicationID)
                && listContains(
                        propertyManager.getStringProperty(windowSection(displayID, windowID), "app-ids", null),
                        applicationID);
    }


    /**
     * Whether a comma-separated id list holds an id, compared as the add methods compare.
     *
     * @param ids the id list, may be null
     * @param id  the id, not blank
     * @return true if the list holds the id
     */
    private static boolean listContains(String ids, String id)
    {
        if (ids == null)
            return false;
        for (String entry : ids.split(",")) {
            if (entry.trim().equalsIgnoreCase(id))
                return true;
        }
        return false;
    }


    /**
     * Appends an application ID to the global list of application IDs, unless it holds it already.
     *
     * @param applicationID the normalized ID of the application
     * @return true if the ID was appended
     */
    private boolean registerGlobally(String applicationID)
    {
        String globalIDs = propertyManager.getStringProperty("tab", "app-ids", "").trim();
        if (listContains(globalIDs, applicationID))
            return false;
        propertyManager.setStringProperty("tab", "app-ids",
                globalIDs.isEmpty() ? applicationID : globalIDs + "," + applicationID);
        return true;
    }


    /**
     * The body of {@link #addApplicationID(String, String, String)}, inside its save batch.
     *
     * @param displayID     the normalized ID of the display setup
     * @param windowID      the normalized ID of the window
     * @param applicationID the normalized ID of the application
     */
    private void registerApplicationID(String displayID, String windowID, String applicationID)
    {
        // ensure the window ID (and with it the display ID) is added to the global list
        this.addWindowID(displayID, windowID);

        // ensure the application ID is in the global list — listed by this window only, other setups stay
        registerGlobally(applicationID);

        // Get the current list of application IDs for the given display ID and window
        // ID
        // If no application IDs exist, set the first one
        // and save it to the property manager
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty(
                    windowSection(displayID, windowID), "app-ids");
            if (currentIDs.trim().isEmpty()) {
                propertyManager.setStringProperty(
                        windowSection(displayID, windowID), "app-ids", applicationID);
                propertyManager.save();
                return;
            }

        } catch (ConfigNotFoundException e) {
            propertyManager.setStringProperty(
                    windowSection(displayID, windowID), "app-ids", applicationID);
            propertyManager.save();
            return;
        }

        // check if the application ID already exists
        if (listContains(currentIDs, applicationID))
            return;
        // Application ID does not exist, add it to the list
        propertyManager.setStringProperty(
                windowSection(displayID, windowID), "app-ids", currentIDs + "," + applicationID);
        propertyManager.save();
    }


    /**
     * Remove an application ID from the list of application IDs for a specific display setup and
     * window. It ist not removed from the global list of application IDs. But all local display
     * properties in the window for this application ID are removed. private, because it is only
     * used internally. Normaly an app can only be moved or removed completely.
     *
     * @param displayID     the ID of the display setup
     * @param windowID      the ID of the window
     * @param applicationID the ID of the application to remove
     * @return list of strings with all application IDs for a window in a display setup
     */
    private String[] removeApplicationID(String displayID, String windowID, String applicationID)
    {

        // Check if the display ID, window ID or application ID is null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || windowID == null
                || windowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()) {
            log.warn(
                    "removeApplicationID called with null or empty displayID, windowID or applicationID");
            return getApplicationIDs(displayID, windowID);
        }
        displayID = displayID.trim().toLowerCase();
        windowID = windowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        // Get the current list of application IDs for the given display ID and window
        // ID
        // If no application IDs exist, return an empty list
        // and do not remove anything
        String currentIDs;
        try {
            currentIDs = propertyManager.getStringProperty(
                    windowSection(displayID, windowID), "app-ids");
            if (currentIDs.trim().isEmpty()) {
                return new String[0];
            }

        } catch (ConfigNotFoundException e) {
            return new String[0];
        }

        // Split the current IDs into an array
        String[] existingIDs = currentIDs.split(",");
        StringBuilder newIDs = new StringBuilder();

        // Iterate through the existing IDs and build a new list without the removed ID
        for (String id : existingIDs) {
            if (!id.trim().equalsIgnoreCase(applicationID)) {
                if (newIDs.length() > 0) {
                    newIDs.append(",");
                }
                newIDs.append(id.trim());
            }
        }

        // Update the property manager with the new list of IDs
        if (newIDs.length() == 0) {
            // If the new list is empty, remove the property
            propertyManager.removeProperty(windowSection(displayID, windowID), "app-ids");
            removeWindowID(displayID, windowID);
        } else {
            // Otherwise, update the property with the new list
            propertyManager.setStringProperty(
                    windowSection(displayID, windowID), "app-ids", newIDs.toString());
        }

        // remove all other display/local properties of the app for the window
        String prefix = windowSection(displayID, windowID) + "." + applicationID + ".";
        propertyManager.removePropertiesWithPrefix(prefix);

        // save the changes to the property manager
        propertyManager.save();

        return this.getApplicationIDs(displayID, windowID);
    }


    /**
     * Move an application ID from one window to another window in a display setup. This also moves
     * all "local" properties of the application ID to the new window. With the old window being the new one, the
     * application is listed in that window of the display setup.
     *
     * @param displayID     the ID of the display setup
     * @param oldWindowID   the ID of the old window
     * @param newWindowID   the ID of the new window
     * @param applicationID the ID of the application to move
     * @return list of strings with all application IDs for the old window in a display setup
     */
    String[] moveApplicationID(
            String displayID, String oldWindowID, String newWindowID, String applicationID)
    {
        // Check if the display ID, old window ID, new window ID or application ID is
        // null or empty
        if (displayID == null
                || displayID.trim().isEmpty()
                || oldWindowID == null
                || oldWindowID.trim().isEmpty()
                || newWindowID == null
                || newWindowID.trim().isEmpty()
                || applicationID == null
                || applicationID.trim().isEmpty()) {
            log.warn(
                    "moveApplicationID called with null or empty displayID, oldWindowID, newWindowID or applicationID");
            return getApplicationIDs(displayID, oldWindowID);
        }
        displayID = displayID.trim().toLowerCase();
        oldWindowID = oldWindowID.trim().toLowerCase();
        newWindowID = newWindowID.trim().toLowerCase();
        applicationID = applicationID.trim().toLowerCase();

        if (!oldWindowID.equalsIgnoreCase(newWindowID)) {
            // One save batch, so the rename, the removal and the addition go in one file write
            String display = displayID;
            String oldWindow = oldWindowID;
            String newWindow = newWindowID;
            String application = applicationID;
            inSaveBatch(() -> {
                // rename all property prefixes from the old window to the new window
                String oldPrefix = windowSection(display, oldWindow) + "." + application + ".";
                String newPrefix = windowSection(display, newWindow) + "." + application + ".";

                propertyManager.renamePropertiesWithPrefix(oldPrefix, newPrefix);

                // remove the application ID from the old window
                this.removeApplicationID(display, oldWindow, application);

                // add the application ID to the new window
                this.addApplicationID(display, newWindow, application);

                // save and return the list of application IDs for the old window
                propertyManager.save();
            });
        } else {
            // the application stays, but its window lists it — a setup it was not listed in yet, too
            this.addApplicationID(displayID, newWindowID, applicationID);
        }
        return this.getApplicationIDs(displayID, oldWindowID);
    }


    /**
     * Check if an application has any configuration for a specific display ID. This checks if the
     * application exists in any window within the display setup.
     *
     * @param applicationID the ID of the application to check
     * @param displayID     the ID of the display setup to check
     * @return true if the application has configuration for the display, false otherwise
     */
    boolean hasConfigurationForDisplay(String applicationID, String displayID)
    {
        // Ensure parameters are not null or empty
        if (applicationID == null
                || applicationID.trim().isEmpty()
                || displayID == null
                || displayID.trim().isEmpty()) {
            log.warn(
                    "hasConfigurationForDisplay called with null or empty applicationID or displayID");
            return false;
        }
        applicationID = applicationID.trim().toLowerCase();
        displayID = displayID.trim().toLowerCase();

        // Get all window IDs for this display
        String[] windowIDs = this.getWindowIDs(displayID);

        // Check each window to see if the application exists in any of them
        for (String windowID : windowIDs) {
            String[] appIDs = this.getApplicationIDs(displayID, windowID);
            for (String appID : appIDs) {
                if (appID.trim().equalsIgnoreCase(applicationID)) {
                    return true;
                }
            }
        }

        return false;
    }


    /**
     * Assigns all existing applications to Win1 for a new display setup. This method is called when
     * a new display setup hash is created.
     *
     * @param displayId the display ID for the new setup
     */
    private void assignAllApplicationsToWin1ForDisplaySetup(int displayId)
    {
        String displayIdStr = "set" + displayId;

        // Get all existing application IDs
        String[] allApplicationIds = getApplicationIDs();

        if (allApplicationIds.length == 0) {
            return;
        }

        // Ensure win1 exists for this display setup
        addWindowID(displayIdStr, "win1");

        // Assign all applications to win1 in the new display setup
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < allApplicationIds.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(allApplicationIds[i].trim().toLowerCase());
        }

        // Set all applications to win1 in one operation
        propertyManager.setStringProperty(
                windowSection(displayIdStr, "win1"), "app-ids", sb.toString());
    }
}
