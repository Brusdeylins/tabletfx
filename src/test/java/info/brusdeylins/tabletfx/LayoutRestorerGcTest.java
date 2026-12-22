/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Startup configuration GC ({@link LayoutRestorer#purgeOrphanedTablets}):
 * corpses from dev kills or removed tablet types must be purged, live tablets must survive
 * untouched.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class LayoutRestorerGcTest
{

    private InMemoryConfigStore props;


    @BeforeEach
    void setUp()
    {
        props = new InMemoryConfigStore();

        /*
         * Persisted layout: one display setup (set1) with two windows. app1/app2 live in
         * win1, corpse app3 (no app-type) in win2, app4 has none either, app5 is in the
         * global list but referenced by no window, app6 is a window-list-only reverse orphan.
         */
        props.setStringProperty("tab", "set-ids", "set1");
        props.setStringProperty("tab.set1", "win-ids", "win1,win2");
        props.setStringProperty("tab", "app-ids", "app1,app2,app3,app4,app5");
        props.setStringProperty("tab.set1.win1", "app-ids", "app1,app2,app6");
        props.setStringProperty("tab.set1.win2", "app-ids", "app3");
        props.setStringProperty("tab.set1.win2", "width", "800");
        props.setStringProperty("tab.set1.win2", "height", "600");
        props.setStringProperty("tab.app1", "app-type", "chart");
        props.setStringProperty("tab.app1", "title", "Chart 1");
        props.setStringProperty("tab.app2", "app-type", "script_editor");
        props.setStringProperty("tab.app3", "title", "FXML Test");
        props.setStringProperty("tab.app5", "app-type", "chart");
        props.setStringProperty("tab.app6", "app-type", "chart");
        props.setStringProperty("tab.app6", "title", "Reverse Orphan");

        LayoutRestorer.purgeOrphanedTablets(new LayoutStore(props));
    }


    /** The tablets without a type or a window go with all their keys, and so does the window they leave empty. */
    @Test
    void onlyTheLiveTabletsAndTheirWindowStay()
    {
        assertEquals("app1,app2", props.getStringProperty("tab", "app-ids", ""));
        assertEquals("app1,app2", props.getStringProperty("tab.set1.win1", "app-ids", ""));
        assertEquals("win1", props.getStringProperty("tab.set1", "win-ids", ""));
        for (String gone : new String[]{"app3", "app4", "app5", "app6", "win2"})
            assertFalse(props.toString().contains(gone), gone + " must be gone with all its keys");

        assertEquals("chart", props.getStringProperty("tab.app1", "app-type", ""));
        assertEquals("Chart 1", props.getStringProperty("tab.app1", "title", ""));
        assertEquals("script_editor", props.getStringProperty("tab.app2", "app-type", ""));
    }


    /**
     * A window list naming the same tablet twice would restore it twice — two tabs sharing
     * every persisted property, indistinguishable to the user.
     */
    @Test
    void purgesDuplicateEntriesInsideAWindowList()
    {
        InMemoryConfigStore doubled = new InMemoryConfigStore();
        doubled.setStringProperty("tab", "set-ids", "set1");
        doubled.setStringProperty("tab.set1", "win-ids", "win1");
        doubled.setStringProperty("tab", "app-ids", "app1,app2");
        doubled.setStringProperty("tab.set1.win1", "app-ids", "app1,app2, App1 ");
        doubled.setStringProperty("tab.app1", "app-type", "script_editor");
        doubled.setStringProperty("tab.app2", "app-type", "chart");

        LayoutRestorer.purgeOrphanedTablets(new LayoutStore(doubled));

        assertEquals("app1,app2", doubled.getStringProperty("tab.set1.win1", "app-ids", ""),
                "the duplicate is dropped, the order of the survivors kept");
    }
}
