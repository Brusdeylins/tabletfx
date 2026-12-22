/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Contract-emulating in-memory property store for the tab-bar tests: throwing getters on absence,
 * default getters without exception, prefix removal over the full {@code section.key} space, save
 * batches owned by one thread and paired as in {@link FileConfigStore}. Saves and batches are
 * recorded — a batch holds nothing back here. Every call on the values and the batch is
 * synchronized, as the {@link ConfigStore} contract requires of a store.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public final class InMemoryConfigStore implements ConfigStore
{

    private final Map<String, String> store = new TreeMap<>();

    /** Every {@code begin} / {@code save} / {@code end} call, in order — the batch contract is checked on it. */
    public final List<String> batchEvents = new CopyOnWriteArrayList<>();

    /* The nesting depth of each thread's batch — the begin/end pairing is checked as FileConfigStore does. */
    private final Map<Thread, Integer> batchDepths = new HashMap<>();


    /* As FileConfigStore: trimmed, null when either is null or blank */
    private static String full(String section, String key)
    {
        return blank(section) || blank(key) ? null : section.trim() + "." + key.trim();
    }


    private static boolean blank(String text)
    {
        return text == null || text.isBlank();
    }


    private String lookup(String section, String key)
    {
        String full = full(section, key);
        return full == null ? null : store.get(full);
    }


    @Override
    public void load()
    {
    }


    @Override
    public synchronized void save()
    {
        batchEvents.add("save");
    }


    @Override
    public synchronized void beginBatch()
    {
        batchDepths.merge(Thread.currentThread(), 1, Integer::sum);
        batchEvents.add("begin");
    }


    @Override
    public synchronized void endBatch()
    {
        if (!batchDepths.containsKey(Thread.currentThread()))
            throw new IllegalStateException("endBatch() without beginBatch() on this thread");
        batchDepths.computeIfPresent(Thread.currentThread(), (thread, depth) -> depth > 1 ? depth - 1 : null);
        batchEvents.add("end");
    }


    /** The values in key order, readable for a test. */
    @Override
    public synchronized String toString()
    {
        return store.toString();
    }


    @Override
    public synchronized String getStringProperty(String section, String key) throws ConfigNotFoundException
    {
        String value = lookup(section, key);
        if (value == null)
            throw new ConfigNotFoundException(full(section, key));
        return value;
    }


    @Override
    public synchronized String getStringProperty(String section, String key, String defaultValue)
    {
        String value = lookup(section, key);
        return value == null ? defaultValue : value;
    }


    @Override
    public synchronized void setStringProperty(String section, String key, String value)
    {
        String full = full(section, key);
        if (full != null)
            store.put(full, value == null ? "" : value.trim());
    }


    @Override
    public synchronized void removeProperty(String section, String key)
    {
        String full = full(section, key);
        if (full != null)
            store.remove(full);
    }


    @Override
    public synchronized void removePropertiesWithPrefix(String prefix)
    {
        if (!blank(prefix))
            store.keySet().removeIf((k) -> k.startsWith(prefix.trim()));
    }


    @Override
    public synchronized void renamePropertiesWithPrefix(String oldPrefix, String newPrefix)
    {
        if (blank(oldPrefix) || blank(newPrefix))
            return;
        String from = oldPrefix.trim();
        Map<String, String> renamed = new TreeMap<>();
        store.entrySet().removeIf((e) -> {
            if (!e.getKey().startsWith(from))
                return false;
            renamed.put(newPrefix.trim() + e.getKey().substring(from.length()), e.getValue());
            return true;
        });
        store.putAll(renamed);
    }
}
