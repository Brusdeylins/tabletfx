/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The persisted layout of a window group: the display setups, their windows and the tablets listed in them, over a
 * {@link ConfigStore}.
 *
 * <p>
 * Internal: a host hands over its {@link ConfigStore} and reads and writes a tablet's configuration through
 * {@link TabletConfig}.
 *
 * @author Matthias Brusdeylins
 */
class LayoutStore
{

    // Logger
    private static final Logger log = System.getLogger(LayoutStore.class.getName());

    // The ConfigStore for configuration
    private final ConfigStore configStore;

    /* The tablets' property accessors over the same configuration, from the constructor on. */
    private final LayoutProperties properties;

    /**
     * Constructs the layout over a configuration, which is loaded here.
     *
     * @param configStore the ConfigStore to use for configuration
     */
    LayoutStore(
            ConfigStore configStore)
    {
        this.configStore = configStore;
        this.configStore.load();
        this.properties = new LayoutProperties(this, configStore);
    }


    /**
     * Get the ConfigStore for configuration.
     *
     * @return the ConfigStore used for configuration
     */
    ConfigStore getConfigStore()
    {
        return configStore;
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
        configStore.beginBatch();
        try {
            work.run();
        } finally {
            configStore.endBatch();
        }
    }


    /**
     * The property section of a window under a display setup, {@code tab.<display-id>.<window-id>}: it holds
     * the window's tablet ids and placement, and prefixes the sections of its tablets.
     *
     * @param displayId the display setup id
     * @param windowId  the window id
     * @return the section
     */
    static String windowSection(String displayId, String windowId)
    {
        return "tab." + displayId + "." + windowId;
    }


    /** Whether one of the arguments is null or blank. */
    static boolean anyBlank(String... values)
    {
        for (String value : values)
            if (value == null || value.isBlank())
                return true;
        return false;
    }


    /** An ID as the configuration keeps it. */
    static String normalized(String id)
    {
        return id.trim().toLowerCase(Locale.ROOT);
    }


    /* The IDs of a comma-separated list, none when it is absent or blank. */
    private String[] ids(String section, String key)
    {
        String ids = configStore.getStringProperty(section, key, "");
        return ids.isBlank() ? new String[0] : ids.split(",");
    }


    private static boolean contains(String[] ids, String id)
    {
        for (String entry : ids)
            if (entry.trim().equalsIgnoreCase(id))
                return true;
        return false;
    }


    /* Appends an ID to a list, unsaved. Returns false when the list holds it already. */
    private boolean addId(String section, String key, String id)
    {
        String[] ids = ids(section, key);
        if (contains(ids, id))
            return false;
        configStore.setStringProperty(section, key, ids.length == 0 ? id : String.join(",", ids) + "," + id);
        return true;
    }


    /* Takes an ID out of a list, unsaved; an emptied list is removed. Returns whether it is empty now. */
    private boolean removeId(String section, String key, String id)
    {
        String remaining = Arrays.stream(ids(section, key)).map(String::trim)
                .filter((entry) -> !entry.equalsIgnoreCase(id)).collect(Collectors.joining(","));
        if (remaining.isEmpty())
            configStore.removeProperty(section, key);
        else
            configStore.setStringProperty(section, key, remaining);
        return remaining.isEmpty();
    }


    /* Counts the counter {@code key} up and saves it — past every ID in use, should the counter be lost or damaged. */
    private int nextID(String key, int initial, Stream<String> used)
    {
        int highest = used.map((id) -> id.trim().replaceFirst("^\\D+", ""))
                .filter((number) -> number.matches("\\d{1,9}"))
                .mapToInt(Integer::parseInt).max().orElse(0);
        int nextID = Math.max(configStore.getIntProperty("tab", key, initial), highest) + 1;
        configStore.setIntProperty("tab", key, nextID);
        configStore.save();
        return nextID;
    }


    /**
     * returns the next display setup ID.
     *
     * @return the next display setup ID as an integer
     */
    int getNextDisplaySetupID()
    {
        return nextID("max-set-id", 0, Arrays.stream(getDisplaySetupIDs()));
    }


    /**
     * returns the next window ID
     *
     * @return the next window ID as an integer
     */
    int getNextWindowID()
    {
        return nextID("max-win-id", 1,
                Arrays.stream(getDisplaySetupIDs()).flatMap((display) -> Arrays.stream(getWindowIDs(display))));
    }


    /**
     * returns the next tablet ID
     *
     * @return the next tablet ID as an integer
     */
    int getNextTabletID()
    {
        return nextID("max-app-id", 0, Arrays.stream(getTabletIDs()));
    }


    /**
     * Get the display ID for a given display ID hash.
     *
     * @param displayIdHash the hash of the display ID
     * @return the display ID as an integer
     */
    int getDisplayIdForHash(String displayIdHash)
    {
        if (anyBlank(displayIdHash)) {
            log.log(Level.WARNING, "getDisplayIdForHash called with null or empty displayIdHash");
            return -1;
        }
        String hash = displayIdHash.trim();

        // Check if entry for this hash already exists
        try {
            return configStore.getIntProperty("tab.set-hash", hash);
        } catch (ConfigNotFoundException e) {
            // Hash not found - create the new entry, its id counter and win1 in one file write
            int[] displayId = new int[1];
            inSaveBatch(() -> {
                displayId[0] = getNextDisplaySetupID();
                configStore.setIntProperty("tab.set-hash", hash, displayId[0]);

                // Assign all existing tablets to Win1 in the new display setup
                assignAllTabletsToWin1ForDisplaySetup(displayId[0]);

                // Save immediately
                configStore.save();
            });
            return displayId[0];
        }
    }


    /** Whether a display setup with this hash was in use before. */
    boolean knowsDisplaySetup(String displayIdHash)
    {
        return configStore.getStringProperty("tab.set-hash", displayIdHash.trim(), null) != null;
    }


    /**
     * Get the list of all tablet IDs.
     *
     * @return list of strings with all tablet IDs
     */
    String[] getTabletIDs()
    {
        return ids("tab", "app-ids");
    }


    /**
     * Add a new tablet ID to the list of tablet IDs if not existing. It will also add the
     * tablet ID to all win1 in all display sets. IMPORTANT: if a tablet should be added to another
     * window, move it afterwards!
     *
     * @return true if the tablet ID was added, false if not added (e.g. if it was already
     *         existing, or if the ID was null or empty)
     */
    boolean addTabletID(String tabletID)
    {
        if (anyBlank(tabletID))
            return false;
        String tablet = normalized(tabletID);

        // Tablet ID already exists, do not add it again — and open no save batch for it
        if (contains(this.getTabletIDs(), tablet))
            return false;

        // One save batch, so the list and every display setup's win1 go in one file write
        inSaveBatch(() -> {
            addId("tab", "app-ids", tablet);

            // also add the tablet ID to all win1 in all display sets
            // IMPORTANT: if a tablet should be added to another window, move it afterwards
            for (String displayID : this.getDisplaySetupIDs())
                this.addTabletID(displayID, "win1", tablet);

            configStore.save();
        });
        return true;
    }


    /**
     * Set the list of tablet IDs in the order of the tabs. This is used to reset the
     * tablet IDs for a specific window in a display setup. It is ensured that all tablet
     * IDs of the window are added to the list, even if one was forgotten.
     *
     * @param displayID the ID of the display setup
     * @param windowID  the ID of the window
     * @param tabletIDs the list of tablet IDs to set
     * @return list of strings with all tablet IDs
     */
    String[] setTabletIDsForWindow(
            String displayID, String windowID, String[] tabletIDs)
    {
        if (anyBlank(displayID, windowID) || tabletIDs == null || tabletIDs.length == 0) {
            log.log(Level.WARNING, "setTabletIDsForWindow called with null or empty displayID, windowID or tabletIDs");
            return new String[0];
        }
        String display = normalized(displayID);
        String window = normalized(windowID);

        // One save batch, so the registrations, the moves and the window's list go in one file write
        inSaveBatch(() -> writeTabletIDsForWindow(display, window, tabletIDs));

        return this.getTabletIDs(display, window);
    }


    /**
     * The body of {@link #setTabletIDsForWindow}, inside its save batch.
     *
     * @param displayID the normalized ID of the display setup
     * @param windowID  the normalized ID of the window
     * @param tabletIDs the list of tablet IDs to set
     */
    private void writeTabletIDsForWindow(String displayID, String windowID, String[] tabletIDs)
    {
        // ensure the window ID (and with it the display ID) is added to the global list
        this.addWindowID(displayID, windowID);

        // ensure no current tablet ID is missing in the new list
        List<String> tablets = new ArrayList<>();
        for (String tabletID : tabletIDs)
            if (!anyBlank(tabletID))
                tablets.add(normalized(tabletID));
        for (String current : this.getTabletIDs(displayID, windowID))
            if (!anyBlank(current) && !tablets.contains(normalized(current)))
                tablets.add(normalized(current));

        // ensure that every tablet ID is in the global list
        for (String tablet : tablets)
            if (this.addTabletID(tablet) && !windowID.equals("win1"))
                this.moveTabletID(displayID, "win1", windowID, tablet);

        configStore.setStringProperty(
                windowSection(displayID, windowID), "app-ids", String.join(",", tablets));
        configStore.save();
    }


    /**
     * Remove a tablet ID from the list of tablet IDs.
     *
     * @return list of strings with all tablet IDs
     */
    String[] removeTabletID(String tabletID)
    {
        if (anyBlank(tabletID)) {
            log.log(Level.WARNING, "removeTabletID called with null or empty tabletID");
            return this.getTabletIDs();
        }
        String tablet = normalized(tabletID);
        if (this.getTabletIDs().length == 0)
            return new String[0];

        // One save batch, so the list and the tablet's window and global properties go in one file write
        inSaveBatch(() -> {
            removeId("tab", "app-ids", tablet);

            // its properties in every window of every display setup
            for (String displayID : this.getDisplaySetupIDs())
                for (String windowID : this.getWindowIDs(displayID))
                    removeTabletID(displayID, windowID, tablet);

            // its global properties
            configStore.removePropertiesWithPrefix("tab." + tablet + ".");
            configStore.save();
        });

        return this.getTabletIDs();
    }


    /**
     * Get the list of all display setup IDs.
     *
     * @return list of strings with all display setup IDs
     */
    String[] getDisplaySetupIDs()
    {
        return ids("tab", "set-ids");
    }


    /**
     * Add a new display setup ID to the list of display setup IDs.
     *
     * @return list of strings with all display setup IDs
     */
    String[] addDisplaySetupID(String displaySetupID)
    {
        if (anyBlank(displaySetupID))
            log.log(Level.WARNING, "addDisplaySetupID called with null or empty displaySetupID");
        else if (addId("tab", "set-ids", normalized(displaySetupID)))
            configStore.save();
        return this.getDisplaySetupIDs();
    }


    /**
     * Remove a display setup ID from the list of display setup IDs.
     *
     * @return list of strings with all display setup IDs
     */
    String[] removeDisplaySetupID(String displayID)
    {
        if (anyBlank(displayID)) {
            log.log(Level.WARNING, "removeDisplaySetupID called with null or empty displayID");
            return this.getDisplaySetupIDs();
        }
        String display = normalized(displayID);
        if (this.getDisplaySetupIDs().length == 0)
            return new String[0];
        removeId("tab", "set-ids", display);

        // remove all windows and tablets for the display setup
        // The global tablet entries stay: a tablet may still live in another setup;
        // unreferenced ones are purged by LayoutRestorer.purgeOrphanedTablets.
        configStore.removePropertiesWithPrefix("tab." + display + ".");
        configStore.save();

        return this.getDisplaySetupIDs();
    }


    /**
     * Get the list of all window IDs (under a display id).
     *
     * @return list of strings with all window IDs
     */
    String[] getWindowIDs(String displayID)
    {
        if (anyBlank(displayID)) {
            log.log(Level.WARNING, "getWindowIDs called with null or empty displayID");
            return new String[0];
        }
        return ids("tab." + normalized(displayID), "win-ids");
    }


    /**
     * Add a new window ID to the list of window IDs.
     *
     * @return list of strings with all window IDs
     */
    String[] addWindowID(String displayID, String windowID)
    {
        if (anyBlank(displayID, windowID)) {
            log.log(Level.WARNING, "addWindowID called with null or empty displayID or windowID");
            return new String[0];
        }
        String display = normalized(displayID);

        // ensure the display ID is added to the global list
        this.addDisplaySetupID(display);

        if (addId("tab." + display, "win-ids", normalized(windowID)))
            configStore.save();
        return this.getWindowIDs(display);
    }


    /**
     * Remove a window ID from the list of window IDs.
     *
     * @return list of strings with all window IDs
     */
    String[] removeWindowID(String displayID, String windowID)
    {
        if (anyBlank(displayID, windowID)) {
            log.log(Level.WARNING, "removeWindowID called with null or empty displayID or windowID");
            return new String[0];
        }
        String display = normalized(displayID);
        String window = normalized(windowID);

        // win1 is the main window, it cannot be removed
        if (window.equals("win1") || this.getWindowIDs(display).length == 0)
            return this.getWindowIDs(display);

        // One save batch, so the window's list, its display setup and its properties go in one file write
        inSaveBatch(() -> {
            if (removeId("tab." + display, "win-ids", window))
                removeDisplaySetupID(display);

            // remove all tablet IDs for the window
            // The global tablet entries stay: a tablet may have moved to another window
            // (drag-and-drop); unreferenced ones are purged by
            // LayoutRestorer.purgeOrphanedTablets.
            configStore.removePropertiesWithPrefix(windowSection(display, window) + ".");
            configStore.save();
        });

        return this.getWindowIDs(display);
    }


    /**
     * Get the list of all tablet IDs for a specific display setup and window.
     *
     * @param displayID the ID of the display setup
     * @param windowID  the ID of the window
     * @return list of strings with all tablet IDs for a window in a display setup
     */
    String[] getTabletIDs(String displayID, String windowID)
    {
        if (anyBlank(displayID, windowID)) {
            log.log(Level.WARNING, "getTabletIDs called with null or empty displayID or windowID");
            return new String[0];
        }
        return ids(windowSection(normalized(displayID), normalized(windowID)), "app-ids");
    }


    /**
     * Add a new tablet ID to the list of tablet IDs for a specific display setup and
     * window. It is registered in the global list of tablet IDs, too; other display setups stay untouched.
     *
     * @param displayID the ID of the display setup
     * @param windowID  the ID of the window
     * @param tabletID  the ID of the tablet to add
     * @return list of strings with all tablet IDs for a window in a display setup
     */
    String[] addTabletID(String displayID, String windowID, String tabletID)
    {
        if (anyBlank(displayID, windowID, tabletID)) {
            log.log(Level.WARNING, "addTabletID called with null or empty displayID, windowID or tabletID");
            return new String[0];
        }
        String display = normalized(displayID);
        String window = normalized(windowID);
        String tablet = normalized(tabletID);

        // Registered already — the common case of every setter — writes nothing and needs no save batch;
        // otherwise one save batch, so the registrations and the window's list go in one file write
        if (!isRegistered(display, window, tablet))
            inSaveBatch(() -> {
                // the window and its display setup, and the global list — other display setups stay
                this.addWindowID(display, window);
                addId("tab", "app-ids", tablet);
                addId(windowSection(display, window), "app-ids", tablet);
                configStore.save();
            });

        return this.getTabletIDs(display, window);
    }


    /**
     * Whether the display setup, the window and the tablet are registered and the window lists the
     * tablet — then adding it would write nothing.
     *
     * @param displayID the normalized ID of the display setup
     * @param windowID  the normalized ID of the window
     * @param tabletID  the normalized ID of the tablet
     * @return true if all of them are registered
     */
    private boolean isRegistered(String displayID, String windowID, String tabletID)
    {
        return contains(this.getDisplaySetupIDs(), displayID)
                && contains(this.getWindowIDs(displayID), windowID)
                && contains(this.getTabletIDs(), tabletID)
                && contains(this.getTabletIDs(displayID, windowID), tabletID);
    }


    /**
     * Remove a tablet ID from the list of tablet IDs for a specific display setup and
     * window. It is not removed from the global list of tablet IDs. But all local display
     * properties in the window for this tablet ID are removed. private, because it is only
     * used internally. Normally a tablet can only be moved or removed completely.
     *
     * @param displayID the ID of the display setup
     * @param windowID  the ID of the window
     * @param tabletID  the ID of the tablet to remove
     */
    private void removeTabletID(String displayID, String windowID, String tabletID)
    {
        String display = normalized(displayID);
        String window = normalized(windowID);
        String tablet = normalized(tabletID);
        if (this.getTabletIDs(display, window).length == 0)
            return;

        // the last tablet takes its window along
        if (removeId(windowSection(display, window), "app-ids", tablet))
            removeWindowID(display, window);

        // remove all other display/local properties of the tablet for the window
        configStore.removePropertiesWithPrefix(windowSection(display, window) + "." + tablet + ".");
        configStore.save();
    }


    /**
     * Move a tablet ID from one window to another window in a display setup. This also moves
     * all "local" properties of the tablet ID to the new window. With the old window being the new one, the
     * tablet is listed in that window of the display setup.
     *
     * @param displayID   the ID of the display setup
     * @param oldWindowID the ID of the old window
     * @param newWindowID the ID of the new window
     * @param tabletID    the ID of the tablet to move
     * @return list of strings with all tablet IDs for the old window in a display setup
     */
    String[] moveTabletID(
            String displayID, String oldWindowID, String newWindowID, String tabletID)
    {
        if (anyBlank(displayID, oldWindowID, newWindowID, tabletID)) {
            log.log(Level.WARNING,
                    "moveTabletID called with null or empty displayID, oldWindowID, newWindowID or tabletID");
            return getTabletIDs(displayID, oldWindowID);
        }
        String display = normalized(displayID);
        String oldWindow = normalized(oldWindowID);
        String newWindow = normalized(newWindowID);
        String tablet = normalized(tabletID);

        // One save batch, so the rename, the removal and the addition go in one file write
        if (!oldWindow.equals(newWindow))
            inSaveBatch(() -> {
                // rename all property prefixes from the old window to the new window
                configStore.renamePropertiesWithPrefix(
                        windowSection(display, oldWindow) + "." + tablet + ".",
                        windowSection(display, newWindow) + "." + tablet + ".");
                this.removeTabletID(display, oldWindow, tablet);
                this.addTabletID(display, newWindow, tablet);
                configStore.save();
            });
        else
            // the tablet stays, but its window lists it — a setup it was not listed in yet, too
            this.addTabletID(display, newWindow, tablet);
        return this.getTabletIDs(display, oldWindow);
    }


    /**
     * The window that lists a tablet under a display setup.
     *
     * @param tabletID  the ID of the tablet
     * @param displayID the ID of the display setup
     * @return the window ID, {@code null} when no window of the setup lists the tablet
     */
    String windowOfTablet(String tabletID, String displayID)
    {
        for (String windowID : this.getWindowIDs(displayID))
            if (contains(this.getTabletIDs(displayID, windowID), tabletID.trim()))
                return windowID.trim();
        return null;
    }


    /**
     * Assigns all existing tablets to Win1 for a new display setup. This method is called when
     * a new display setup hash is created.
     *
     * @param displayId the display ID for the new setup
     */
    private void assignAllTabletsToWin1ForDisplaySetup(int displayId)
    {
        String[] tabletIDs = this.getTabletIDs();
        if (tabletIDs.length == 0)
            return;

        // Ensure win1 exists for this display setup, then assign all tablets in one operation
        addWindowID("set" + displayId, "win1");
        configStore.setStringProperty(windowSection("set" + displayId, "win1"), "app-ids",
                Arrays.stream(tabletIDs).map(LayoutStore::normalized).collect(Collectors.joining(",")));
    }
}
