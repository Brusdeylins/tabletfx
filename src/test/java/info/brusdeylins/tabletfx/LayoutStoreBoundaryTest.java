/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Prefix-boundary safety of {@link LayoutStore}: removing or moving an
 * entry with a single-digit ID ({@code app1}, {@code set1}, {@code win1}) must never touch its
 * double-digit sibling ({@code app10}, {@code set10}, {@code win10}). The persisted key space is
 * {@code section + "." + key}, so a boundary-less {@code startsWith} would over-match; the fix
 * appends a trailing {@code "."} separator to every remove/rename prefix.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class LayoutStoreBoundaryTest
{

    /** Global app remove ({@code :381}): removing {@code app1} keeps {@code app10}'s global props. */
    @Test
    void globalAppRemoveKeepsDoubleDigitSibling()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        props.setStringProperty("tab", "app-ids", "app1,app10");
        props.setStringProperty("tab.app1", "title", "A1");
        props.setStringProperty("tab.app10", "title", "A10");

        LayoutStore manager = new LayoutStore(props);
        manager.removeApplicationID("app1");

        assertEquals("A10", props.getStringProperty("tab.app10", "title", "GONE"));
        assertEquals("GONE", props.getStringProperty("tab.app1", "title", "GONE"));
        assertEquals("app10", props.getStringProperty("tab", "app-ids", ""));
    }


    /** Display-setup remove ({@code :525}): removing {@code set1} keeps {@code set10}'s tree. */
    @Test
    void displaySetupRemoveKeepsDoubleDigitSibling()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        props.setStringProperty("tab", "set-ids", "set1,set10");
        props.setStringProperty("tab.set1", "win-ids", "win1");
        props.setStringProperty("tab.set1.win1", "app-ids", "app1");
        props.setStringProperty("tab.set10", "win-ids", "win1");
        props.setStringProperty("tab.set10.win1", "app-ids", "app2");

        LayoutStore manager = new LayoutStore(props);
        manager.removeDisplaySetupID("set1");

        assertEquals("win1", props.getStringProperty("tab.set10", "win-ids", "GONE"));
        assertEquals("app2", props.getStringProperty("tab.set10.win1", "app-ids", "GONE"));
        assertEquals("GONE", props.getStringProperty("tab.set1", "win-ids", "GONE"));
    }


    /**
     * Window remove ({@code :690}): removing {@code win2} keeps {@code win20}'s props. {@code win1}
     * is the guarded main window and cannot be removed, so the boundary collision is {@code win2}
     * vs {@code win20}.
     */
    @Test
    void windowRemoveKeepsDoubleDigitSibling()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        props.setStringProperty("tab", "set-ids", "set1");
        props.setStringProperty("tab.set1", "win-ids", "win1,win2,win20");
        props.setStringProperty("tab.set1.win2", "app-ids", "app1");
        props.setStringProperty("tab.set1.win20", "app-ids", "app2");
        props.setStringProperty("tab.set1.win20", "width", "800");

        LayoutStore manager = new LayoutStore(props);
        manager.removeWindowID("set1", "win2");

        assertEquals("app2", props.getStringProperty("tab.set1.win20", "app-ids", "GONE"));
        assertEquals("800", props.getStringProperty("tab.set1.win20", "width", "GONE"));
        assertEquals("GONE", props.getStringProperty("tab.set1.win2", "app-ids", "GONE"));
    }


    /**
     * Move rename ({@code :1017}) plus the private window-app remove ({@code :971}): moving
     * {@code app1} from {@code win1} to {@code win2} must leave {@code app10}'s {@code win1}
     * local props untouched, while {@code app1}'s own props travel to {@code win2}.
     */
    @Test
    void moveApplicationKeepsDoubleDigitSiblingLocalProps()
    {
        InMemoryConfigStore props = new InMemoryConfigStore();
        props.setStringProperty("tab", "app-ids", "app1,app10");
        props.setStringProperty("tab", "set-ids", "set1");
        props.setStringProperty("tab.set1", "win-ids", "win1,win2");
        props.setStringProperty("tab.set1.win1", "app-ids", "app1,app10");
        props.setStringProperty("tab.set1.win1.app1", "color", "red");
        props.setStringProperty("tab.set1.win1.app10", "color", "blue");

        LayoutStore manager = new LayoutStore(props);
        manager.moveApplicationID("set1", "win1", "win2", "app1");

        assertEquals("blue", props.getStringProperty("tab.set1.win1.app10", "color", "GONE"));
        assertEquals("red", props.getStringProperty("tab.set1.win2.app1", "color", "GONE"));
        assertEquals("GONE", props.getStringProperty("tab.set1.win1.app1", "color", "GONE"));
    }
}
