/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every save rewrites the whole configuration file, so one change is one file write: a drag over three
 * dividers, and adding or removing a tablet over two display setups — the written values stay the same.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class ConfigSaveBatchTest
{

    @TempDir
    Path dir;

    /* the real file writes of the store, one per successful write */
    private final AtomicInteger writes = new AtomicInteger();


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    /* A file store in the temporary directory whose writes are counted. */
    private FileConfigStore countedStore()
    {
        return new FileConfigStore(dir, new StartupObserver() {
            @Override
            public void configSaved(long bytes)
            {
                writes.incrementAndGet();
            }
        });
    }


    /* The file as written, read back. */
    private Properties reloaded() throws IOException
    {
        Properties file = new Properties();
        try (InputStream input = Files.newInputStream(dir.resolve(FileConfigStore.FILE_NAME))) {
            file.load(input);
        }
        return file;
    }


    /* Display setups set1 and set2 with the windows win1 and win2, each holding app1 and app9. */
    private static void twoDisplaySetups(ConfigStore store)
    {
        store.setStringProperty("tab", "app-ids", "app1,app9");
        store.setStringProperty("tab", "set-ids", "set1,set2");
        for (String set : new String[]{"set1", "set2"}) {
            store.setStringProperty("tab." + set, "win-ids", "win1,win2");
            for (String win : new String[]{"win1", "win2"}) {
                store.setStringProperty("tab." + set + "." + win, "app-ids", "app1,app9");
                store.setStringProperty("tab." + set + "." + win + ".app9", "split.0", "0.5");
            }
        }
        store.setStringProperty("tab.app9", "title", "Nine");
        store.setStringProperty("tab.app1", "title", "One");
    }


    @Test
    void aDragOverThreeDividersIsOneWrite() throws IOException
    {
        FileConfigStore store = this.countedStore();
        TabletPane pane = onFx(() -> new TabletPane(new TabletEnvironment("test", Color.BLACK, store,
                new PlainTablet.Factory(), null, null, null, null)));
        try {
            AbstractTablet tablet = onFx(() -> (AbstractTablet) pane.openTablet("help", "Help"));
            SplitPane split = onFx(() -> {
                SplitPane laidOut = new SplitPane(new Region(), new Region(), new Region(), new Region());
                new Scene(laidOut, 800, 600);
                laidOut.applyCss();
                laidOut.layout();
                return laidOut;
            });
            SplitLayout keeper = onFx(() -> SplitLayout.forDisplay(tablet, "split", split).install());

            /* the first drag registers display setup, window and tablet — the count starts behind it */
            onFx(() -> {
            }); // the apply gate releases
            onFx(() -> {
                split.setDividerPositions(0.3, 0.5, 0.7);
                keeper.flushForTest();
            });
            writes.set(0);
            double[] dragged = onFx(() -> {
                /* every divider changes, so every one is written — in DISPLAY and CLASS */
                split.setDividerPositions(0.2, 0.4, 0.8);
                split.layout();
                keeper.flushForTest();
                return split.getDividerPositions();
            });

            assertThat(writes).as("three dividers in two scopes, one write").hasValue(1);
            Properties file = this.reloaded();
            for (int i = 0; i < dragged.length; i++) {
                int divider = i;
                assertThat(onFx(() -> tablet.getStringProperty(TabletConfig.Scope.DISPLAY, "split.h." + divider, null)))
                        .isEqualTo(Double.toString(dragged[i]));
                assertThat(file.stringPropertyNames()).filteredOn((key) -> key.endsWith(".split.h." + divider))
                        .hasSize(2).allSatisfy((key) -> assertThat(file.getProperty(key))
                                .isEqualTo(Double.toString(dragged[divider])));
            }
        } finally {
            /* off the FX thread: the shutdown waits for the DisplayMonitor and the persistence threads to end */
            pane.getSupport().shutdown();
        }
    }


    @Test
    void addingATabletOverTwoDisplaySetupsIsOneWrite() throws IOException
    {
        FileConfigStore store = this.countedStore();
        LayoutStore layout = new LayoutStore(store);
        store.setStringProperty("tab", "app-ids", "app1");
        store.setStringProperty("tab", "set-ids", "set1,set2");
        store.setStringProperty("tab.set1", "win-ids", "win1");
        store.setStringProperty("tab.set2", "win-ids", "win1");
        store.setStringProperty("tab.set1.win1", "app-ids", "app1");
        store.setStringProperty("tab.set2.win1", "app-ids", "app1");

        assertThat(layout.addTabletID("app9")).isTrue();

        assertThat(writes).as("the list and both win1, one write").hasValue(1);
        Properties file = this.reloaded();
        assertThat(file.getProperty("tab.app-ids")).isEqualTo("app1,app9");
        assertThat(file.getProperty("tab.set1.win1.app-ids")).isEqualTo("app1,app9");
        assertThat(file.getProperty("tab.set2.win1.app-ids")).isEqualTo("app1,app9");
    }


    @Test
    void addingAnAlreadyRegisteredTabletOpensNoBatch()
    {
        InMemoryConfigStore store = new InMemoryConfigStore();
        LayoutStore layout = new LayoutStore(store);
        twoDisplaySetups(store);

        assertThat(layout.addTabletID("app1")).isFalse();
        assertThat(store.batchEvents).isEmpty();

        assertThat(layout.addTabletID("app5")).isTrue();
        assertThat(store.batchEvents).startsWith("begin").endsWith("end");
    }


    @Test
    void removingATabletOverTwoDisplaySetupsWithTwoWindowsIsOneWrite() throws IOException
    {
        FileConfigStore store = this.countedStore();
        LayoutStore layout = new LayoutStore(store);
        twoDisplaySetups(store);

        assertThat(layout.removeTabletID("app9")).containsExactly("app1");

        assertThat(writes).as("the list, four windows and the global properties, one write").hasValue(1);
        Properties file = this.reloaded();
        assertThat(file.getProperty("tab.app-ids")).isEqualTo("app1");
        for (String set : new String[]{"set1", "set2"})
            for (String win : new String[]{"win1", "win2"})
                assertThat(file.getProperty("tab." + set + "." + win + ".app-ids")).isEqualTo("app1");
        assertThat(file.stringPropertyNames()).noneMatch((key) -> key.contains("app9"));
        assertThat(file.getProperty("tab.app1.title")).isEqualTo("One");
    }


    @Test
    void aSetterOfAnUnchangedValueWritesNothing() throws IOException
    {
        FileConfigStore store = this.countedStore();
        LayoutStore layout = new LayoutStore(store);
        twoDisplaySetups(store);

        layout.properties().ofTablet("app1").setString("title", "One");
        layout.properties().ofDisplay("set1", "win1", "app9").setString("split.0", "0.5");
        assertThat(writes).as("unchanged values of registered tablets").hasValue(0);

        layout.properties().ofTablet("app1").setString("title", "Uno");
        assertThat(writes).as("a changed value").hasValue(1);
        assertThat(this.reloaded().getProperty("tab.app1.title")).isEqualTo("Uno");
    }


    @Test
    void registeringATabletInANewWindowIsOneWrite() throws IOException
    {
        FileConfigStore store = this.countedStore();
        LayoutStore layout = new LayoutStore(store);
        twoDisplaySetups(store);

        layout.properties().ofDisplay("set3", "win3", "app7").setString("split.0", "0.4");

        assertThat(writes).as("display setup, window and tablet one write, the value one").hasValue(2);
        Properties file = this.reloaded();
        assertThat(file.getProperty("tab.set-ids")).isEqualTo("set1,set2,set3");
        assertThat(file.getProperty("tab.set3.win-ids").split(",")).contains("win3");
        assertThat(file.getProperty("tab.app-ids")).isEqualTo("app1,app9,app7");
        assertThat(file.getProperty("tab.set3.win3.app-ids")).isEqualTo("app7");
        assertThat(file.getProperty("tab.set3.win3.app7.split.0")).isEqualTo("0.4");
    }


    @Test
    void aNewDisplaySetupHashIsOneWrite() throws IOException
    {
        FileConfigStore store = this.countedStore();
        LayoutStore layout = new LayoutStore(store);
        store.setStringProperty("tab", "app-ids", "app1,app9");

        assertThat(layout.getDisplayIdForHash("hash-a")).isEqualTo(1);

        assertThat(writes).as("id counter, hash, display setup and win1, one write").hasValue(1);
        Properties file = this.reloaded();
        assertThat(file.getProperty("tab.set-hash.hash-a")).isEqualTo("1");
        assertThat(file.getProperty("tab.max-set-id")).isEqualTo("1");
        assertThat(file.getProperty("tab.set1.win1.app-ids")).isEqualTo("app1,app9");
        assertThat(layout.getDisplayIdForHash("hash-a")).as("a known hash").isEqualTo(1);
        assertThat(writes).as("a known hash writes nothing").hasValue(1);
    }


    @Test
    void movingATabletToANewWindowIsOneWrite() throws IOException
    {
        FileConfigStore store = this.countedStore();
        LayoutStore layout = new LayoutStore(store);
        twoDisplaySetups(store);

        layout.moveTabletID("set1", "win1", "win3", "app9");

        assertThat(writes).as("rename, removal, new window and its list, one write").hasValue(1);
        Properties file = this.reloaded();
        assertThat(file.getProperty("tab.set1.win-ids")).isEqualTo("win1,win2,win3");
        assertThat(file.getProperty("tab.set1.win1.app-ids")).isEqualTo("app1");
        assertThat(file.getProperty("tab.set1.win3.app-ids")).isEqualTo("app9");
        assertThat(file.getProperty("tab.set1.win3.app9.split.0")).isEqualTo("0.5");
    }


    @Test
    void removingTheLastWindowOfADisplaySetupIsOneWrite() throws IOException
    {
        FileConfigStore store = this.countedStore();
        LayoutStore layout = new LayoutStore(store);
        twoDisplaySetups(store);
        store.setStringProperty("tab.set2", "win-ids", "win2");

        layout.removeWindowID("set2", "win2");

        assertThat(writes).as("window list, display setup and window properties, one write").hasValue(1);
        Properties file = this.reloaded();
        assertThat(file.getProperty("tab.set-ids")).isEqualTo("set1");
        assertThat(file.stringPropertyNames()).noneMatch((key) -> key.startsWith("tab.set2."));
    }
}
