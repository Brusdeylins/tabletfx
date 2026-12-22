/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx.host;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import info.brusdeylins.tabletfx.AbstractTablet;
import info.brusdeylins.tabletfx.ConfigNotFoundException;
import info.brusdeylins.tabletfx.ConfigStore;
import info.brusdeylins.tabletfx.InMemoryConfigStore;
import info.brusdeylins.tabletfx.JavaFxTestSupport;
import info.brusdeylins.tabletfx.PlusMenuEntry;
import info.brusdeylins.tabletfx.RestoreFixture;
import info.brusdeylins.tabletfx.StartupObserver;
import info.brusdeylins.tabletfx.Tablet;
import info.brusdeylins.tabletfx.TabletEnvironment;
import info.brusdeylins.tabletfx.TabletFixture;
import info.brusdeylins.tabletfx.TabletPane;
import info.brusdeylins.tabletfx.TabletRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The API as a host sees it, from another package: a tablet of {@code createUI} alone, the environment's builder, a
 * store of strings.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class HostApiTest
{

    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }

    /** All a tablet needs. */
    private static final class HelloTablet extends AbstractTablet
    {
        @Override
        public void createUI(Tab tab)
        {
            int opened = getIntProperty(Scope.CLASS, "opened", 0) + 1;
            setIntProperty(Scope.CLASS, "opened", opened);
            tab.setContent(new Label("Hello tablet #" + opened));
        }
    }

    /** All a store needs. */
    private static final class MapStore implements ConfigStore
    {
        private final Map<String, String> values = new HashMap<>();

        @Override
        public void load()
        {
        }


        @Override
        public void save()
        {
        }


        @Override
        public void beginBatch()
        {
        }


        @Override
        public void endBatch()
        {
        }


        @Override
        public String getStringProperty(String section, String key) throws ConfigNotFoundException
        {
            String value = values.get(section + "." + key);
            if (value == null)
                throw new ConfigNotFoundException(key);
            return value;
        }


        @Override
        public String getStringProperty(String section, String key, String defaultValue)
        {
            return values.getOrDefault(section + "." + key, defaultValue);
        }


        @Override
        public void setStringProperty(String section, String key, String value)
        {
            values.put(section + "." + key, value);
        }


        @Override
        public void removeProperty(String section, String key)
        {
            values.remove(section + "." + key);
        }


        @Override
        public void removePropertiesWithPrefix(String prefix)
        {
            values.keySet().removeIf((key) -> key.startsWith(prefix));
        }


        @Override
        public void renamePropertiesWithPrefix(String oldPrefix, String newPrefix)
        {
            for (String key : List.copyOf(values.keySet()))
                if (key.startsWith(oldPrefix))
                    values.put(newPrefix + key.substring(oldPrefix.length()), values.remove(key));
        }
    }


    private static TabletRegistry registry()
    {
        TabletRegistry registry = new TabletRegistry();
        registry.register("hello", HelloTablet::new, () -> null);
        return registry;
    }


    @Test
    void aTabletOpensAndClosesOverAStoreOfStrings()
    {
        TabletPane tabs = onFx(() -> new TabletPane(TabletEnvironment.builder(new MapStore(), registry()).build()));
        try {
            Tablet first = onFx(() -> tabs.openTablet("hello", "Hello"));
            Tablet second = onFx(() -> tabs.openTablet("hello", "Hello again"));

            assertThat(onFx(() -> ((Label) second.getTab().getContent()).getText())).isEqualTo("Hello tablet #2");
            assertThat(onFx(() -> tabs.tabletOf(first.getTab()))).isSameAs(first);
            assertThat(onFx(() -> tabs.closeTablet(first))).isTrue();
            assertThat(onFx(() -> tabs.getTabs().contains(first.getTab()))).isFalse();
        } finally {
            RestoreFixture.shutdownGroup(tabs);
        }
    }


    @Test
    void aHostTestStartsMovesAndEndsATabletOnItsOwn()
    {
        InMemoryConfigStore store = new InMemoryConfigStore();
        TabletPane tabs = onFx(() -> new TabletPane(TabletEnvironment.builder(store, registry()).build()));
        try {
            HelloTablet tablet = new HelloTablet();
            onFx(() -> {
                TabletFixture.start(tablet, tabs, new Tab("Hello"), store, "hello", "app1", "win1", "set1");
                TabletFixture.moveTo(tablet, "set2", "win2");
            });

            assertThat(tablet.getId()).isEqualTo("app1");
            assertThat(tablet.getDisplayId()).isEqualTo("set2");
            assertThat(tablet.getWindowId()).isEqualTo("win2");
            onFx(() -> TabletFixture.end(tablet, true));
        } finally {
            RestoreFixture.shutdownGroup(tabs);
        }
    }


    @Test
    void theBuilderSetsEveryPart()
    {
        ConfigStore store = new MapStore();
        TabletRegistry registry = registry();
        StartupObserver observer = new StartupObserver() {
        };
        PlusMenuEntry hello = PlusMenuEntry.of("hello", "Hello");
        PlusMenuEntry help = PlusMenuEntry.of("help", "Help");

        TabletEnvironment environment = TabletEnvironment.builder(store, registry).windowTitle("My App")
                .dragColor(Color.RED).plusMenu(hello).plusMenu(List.of(help)).startupObserver(observer)
                .sceneFill(() -> Color.BLACK).locale(Locale.GERMAN).build();

        assertThat(environment.configStore()).isSameAs(store);
        assertThat(environment.factory()).isSameAs(registry);
        assertThat(environment.windowTitle()).isEqualTo("My App");
        assertThat(environment.dragColor()).isEqualTo(Color.RED);
        assertThat(environment.plusMenuEntries()).containsExactly(hello, help);
        assertThat(environment.startupObserver()).isSameAs(observer);
        assertThat(environment.sceneFill().get()).isEqualTo(Color.BLACK);
        assertThat(environment.locale()).isEqualTo(Locale.GERMAN);
        assertThatThrownBy(() -> TabletEnvironment.builder(null, registry).build())
                .isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    void anEntryNamesItsTypeFirst()
    {
        PlusMenuEntry entry = PlusMenuEntry.of(" hello ", " Hello ");

        assertThat(entry.type()).isEqualTo("hello");
        assertThat(entry.title()).isEqualTo("Hello");
        assertThatThrownBy(() -> PlusMenuEntry.of("hello", " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PlusMenuEntry.of(null, "Hello")).isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    void numbersAndFlagsAreBuiltOnStrings() throws ConfigNotFoundException
    {
        ConfigStore store = new MapStore();
        store.setIntProperty("s", "n", 7);
        store.setBooleanProperty("s", "b", true);
        store.setStringProperty("s", "text", "seven");

        assertThat(store.getStringProperty("s", "n")).isEqualTo("7");
        assertThat(store.getIntProperty("s", "n")).isEqualTo(7);
        assertThat(store.getIntProperty("s", "none", 3)).isEqualTo(3);
        assertThat(store.getIntProperty("s", "text", 3)).isEqualTo(3);
        assertThat(store.getBooleanProperty("s", "b")).isTrue();
        assertThat(store.getBooleanProperty("s", "none", true)).isTrue();
        assertThatThrownBy(() -> store.getIntProperty("s", "text")).isInstanceOf(ConfigNotFoundException.class);
        assertThatThrownBy(() -> store.getBooleanProperty("s", "none")).isInstanceOf(ConfigNotFoundException.class);
    }
}
