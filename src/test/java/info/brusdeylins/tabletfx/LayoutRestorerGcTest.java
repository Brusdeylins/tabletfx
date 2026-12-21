/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import javafx.scene.Node;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Startup configuration GC ({@link LayoutRestorer#purgeOrphanedApplications}):
 * corpses from dev kills or removed app types must be purged, live applications must survive
 * untouched.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
class LayoutRestorerGcTest
{

    /** Factory stub with a fixed type registry — instance/icon creation is never reached by the GC. */
    private static final class StubFactory implements TabletFactory
    {

        private final Set<String> registered;


        StubFactory(Set<String> registered)
        {
            this.registered = registered;
        }


        @Override
        public Tablet createApplicationInstance(String applicationType)
        {
            throw new IllegalStateException("GC must not instantiate applications");
        }


        @Override
        public Node createApplicationIcon(String applicationType)
        {
            return null;
        }


        @Override
        public boolean isRegistered(String applicationType)
        {
            return registered.contains(applicationType);
        }
    }


    private InMemoryConfigStore props;
    private LayoutStore manager;


    @BeforeEach
    void setUp()
    {
        props = new InMemoryConfigStore();

        /*
         * Persisted layout: one display setup (set1) with two windows. app1/app2 live in
         * win1, corpse app3 (removed type) in win2, app4 has no app-type, app5 is in the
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
        props.setStringProperty("tab.app3", "app-type", "fxml_test");
        props.setStringProperty("tab.app3", "title", "FXML Test");
        props.setStringProperty("tab.app5", "app-type", "chart");
        props.setStringProperty("tab.app6", "app-type", "chart");
        props.setStringProperty("tab.app6", "title", "Reverse Orphan");

        manager = new LayoutStore(props);
        LayoutRestorer.purgeOrphanedApplications(
                manager, new StubFactory(Set.of("chart", "script_editor")));
    }


    @Test
    void purgesUnknownTypeMissingTypeAndUnreachableApps()
    {
        assertEquals("app1,app2", props.getStringProperty("tab", "app-ids", ""));
        assertEquals("app1,app2", props.getStringProperty("tab.set1.win1", "app-ids", ""));
        assertEquals("", props.getStringProperty("tab.set1.win2", "app-ids", ""));
    }


    @Test
    void purgesAllPropertiesOfRemovedApps()
    {
        assertFalse(props.toJsonString().contains("app3"), "unknown-type corpse keys must be gone");
        assertFalse(props.toJsonString().contains("app4"), "type-less corpse keys must be gone");
        assertFalse(props.toJsonString().contains("app5"), "unreachable corpse keys must be gone");
        assertFalse(props.toJsonString().contains("app6"), "reverse-orphan keys must be gone");
    }


    @Test
    void purgesWindowsLeftEmptyByTheAppPurge()
    {
        /* win2 held only the unknown-type corpse — the window (incl. geometry) must go, win1 stays */
        assertEquals("win1", props.getStringProperty("tab.set1", "win-ids", ""));
        assertFalse(props.toJsonString().contains("win2"), "empty window keys must be gone");
    }


    /**
     * A window list naming the same application twice would restore it twice — two tabs sharing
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

        LayoutRestorer.purgeOrphanedApplications(
                new LayoutStore(doubled),
                new StubFactory(Set.of("chart", "script_editor")));

        assertEquals("app1,app2", doubled.getStringProperty("tab.set1.win1", "app-ids", ""),
                "the duplicate is dropped, the order of the survivors kept");
    }


    @Test
    void keepsLiveApplicationsUntouched()
    {
        assertEquals("chart", props.getStringProperty("tab.app1", "app-type", ""));
        assertEquals("Chart 1", props.getStringProperty("tab.app1", "title", ""));
        assertEquals("script_editor", props.getStringProperty("tab.app2", "app-type", ""));
        assertTrue(props.getStringProperty("tab.set1", "win-ids", "").contains("win1"));
    }
}
