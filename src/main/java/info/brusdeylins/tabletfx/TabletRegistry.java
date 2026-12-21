/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javafx.scene.Node;

/**
 * A ready {@link TabletFactory}: the host registers each tablet type with its constructor, its icon and,
 * optionally, its availability, which greys the type out in the plus tab's menu. Titles and the menu itself stay
 * with the host ({@link PlusMenuEntry}).
 *
 * <p>
 * The host creates its own instance; there is no shared state. Types are registered at start and read on the FX
 * thread, so every access is synchronized, while the suppliers run outside the lock. An unknown type creates no
 * tablet and no icon ({@code null}) and is neither registered nor available.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public final class TabletRegistry implements TabletFactory
{

    /* what one registered type brings along */
    private record Entry(Supplier<? extends Tablet> constructor, Supplier<? extends Node> icon,
            BooleanSupplier available) {
    }

    /* type → entry, in registration order for types() */
    private final Map<String, Entry> entries = new LinkedHashMap<>();


    /**
     * Registers a tablet type that is always available.
     *
     * @param type        the type identifier, as named by the {@link PlusMenuEntry} and the saved layouts
     * @param constructor creates a fresh tablet per call
     * @param icon        creates the icon of the type's tabs and menu entry, may return {@code null} for none
     * @throws NullPointerException  if an argument is {@code null}
     * @throws IllegalStateException if the type is registered already
     */
    public void register(String type, Supplier<? extends Tablet> constructor, Supplier<? extends Node> icon)
    {
        register(type, constructor, icon, () -> true);
    }


    /**
     * Registers a tablet type whose availability depends on the host's resources.
     *
     * @param type        the type identifier, as named by the {@link PlusMenuEntry} and the saved layouts
     * @param constructor creates a fresh tablet per call
     * @param icon        creates the icon of the type's tabs and menu entry, may return {@code null} for none
     * @param available   tells whether a fresh tablet of the type can be created right now
     * @throws NullPointerException  if an argument is {@code null}
     * @throws IllegalStateException if the type is registered already
     */
    public void register(
            String type,
            Supplier<? extends Tablet> constructor,
            Supplier<? extends Node> icon,
            BooleanSupplier available)
    {
        Entry entry = new Entry(Objects.requireNonNull(constructor, "constructor"),
                Objects.requireNonNull(icon, "icon"), Objects.requireNonNull(available, "available"));
        synchronized (entries) {
            if (entries.putIfAbsent(Objects.requireNonNull(type, "type"), entry) != null)
                throw new IllegalStateException("Tablet type registered twice: " + type);
        }
    }


    /**
     * The registered types.
     *
     * @return the types in registration order, unmodifiable
     */
    public List<String> types()
    {
        synchronized (entries) {
            return List.copyOf(entries.keySet());
        }
    }


    /** {@inheritDoc} */
    @Override
    public Tablet createApplicationInstance(String applicationType)
    {
        Entry entry = entry(applicationType);
        return entry != null ? entry.constructor().get() : null;
    }


    /**
     * {@inheritDoc}
     *
     * @return the icon of the registered type, {@code null} for a type without icon or an unknown type
     */
    @Override
    public Node createApplicationIcon(String applicationType)
    {
        Entry entry = entry(applicationType);
        return entry != null ? entry.icon().get() : null;
    }


    /** {@inheritDoc} */
    @Override
    public boolean isAvailable(String applicationType)
    {
        Entry entry = entry(applicationType);
        return entry != null && entry.available().getAsBoolean();
    }


    /** {@inheritDoc} */
    @Override
    public boolean isRegistered(String applicationType)
    {
        return entry(applicationType) != null;
    }


    /* the entry of a type, null for an unknown one; the caller runs its suppliers outside the lock */
    private Entry entry(String applicationType)
    {
        synchronized (entries) {
            return entries.get(applicationType);
        }
    }
}
