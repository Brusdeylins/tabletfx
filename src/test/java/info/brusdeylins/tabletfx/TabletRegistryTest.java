/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.scene.Group;
import javafx.scene.Node;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The contract of {@link TabletRegistry}: a registered type creates a fresh tablet and its icon per call
 * and answers its availability, an unknown one answers {@code null}/{@code false} as {@link TabletFactory} allows,
 * and a second registration of the same type is refused.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class TabletRegistryTest
{

    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @Test
    void registeredTypeCreatesFreshTabletAndItsIcon()
    {
        Node icon = new Group();
        TabletRegistry registry = new TabletRegistry();
        registry.register("plain", PlainTablet::new, () -> icon);

        Tablet first = registry.createTablet("plain");
        Tablet second = registry.createTablet("plain");

        assertThat(first).isInstanceOf(PlainTablet.class);
        assertThat(second).isInstanceOf(PlainTablet.class).isNotSameAs(first);
        assertThat(registry.createIcon("plain")).isSameAs(icon);
        assertThat(registry.isRegistered("plain")).isTrue();
    }


    @Test
    void availabilityIsAskedPerCallAndDefaultsToTrue()
    {
        AtomicBoolean slots = new AtomicBoolean(false);
        TabletRegistry registry = new TabletRegistry();
        registry.register("bounded", PlainTablet::new, () -> null, slots::get);
        registry.register("free", PlainTablet::new, () -> null);

        assertThat(registry.isAvailable("bounded")).isFalse();
        slots.set(true);
        assertThat(registry.isAvailable("bounded")).isTrue();
        assertThat(registry.isAvailable("free")).isTrue();
        assertThat(registry.createIcon("free")).isNull();
    }


    @Test
    void typesKeepRegistrationOrderAndAreUnmodifiable()
    {
        TabletRegistry registry = new TabletRegistry();
        registry.register("c", PlainTablet::new, () -> null);
        registry.register("a", PlainTablet::new, () -> null);
        registry.register("b", PlainTablet::new, () -> null);

        List<String> types = registry.types();

        assertThat(types).containsExactly("c", "a", "b");
        assertThatThrownBy(() -> types.add("d")).isInstanceOf(UnsupportedOperationException.class);
        registry.register("d", PlainTablet::new, () -> null);
        assertThat(types).containsExactly("c", "a", "b");
    }


    @Test
    void unknownTypeAnswersNullAndFalse()
    {
        TabletRegistry registry = new TabletRegistry();
        registry.register("plain", PlainTablet::new, Group::new);

        assertThat(registry.createTablet("other")).isNull();
        assertThat(registry.createIcon("other")).isNull();
        assertThat(registry.isRegistered("other")).isFalse();
        assertThat(registry.isAvailable("other")).isFalse();
    }


    @Test
    void secondRegistrationOfATypeIsRefused()
    {
        TabletRegistry registry = new TabletRegistry();
        registry.register("plain", PlainTablet::new, () -> null);

        assertThatThrownBy(() -> registry.register("plain", PlainTablet::new, () -> null, () -> false))
                .isInstanceOf(IllegalStateException.class);
        assertThat(registry.types()).containsExactly("plain");
        assertThat(registry.isAvailable("plain")).isTrue();
    }
}
