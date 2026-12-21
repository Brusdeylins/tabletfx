/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Contract-emulating in-memory property store for the tab-bar tests: throwing getters on absence,
 * default getters without exception, prefix removal over the full {@code section.key} space, save
 * batches owned by one thread and paired as in {@link FileConfigStore}. Saves and batches are
 * recorded — a batch holds nothing back here. Every call on the values and the batch is
 * synchronized, as the {@link ConfigStore} contract requires of a store.
 *
 * @author Matthias Brusdeylins
 * @since 0.5.5
 */
public final class InMemoryConfigStore implements ConfigStore
{

    private final Map<String, String> store = new TreeMap<>();

    /** Every {@code begin} / {@code save} / {@code end} call, in order — the batch contract is checked on it. */
    public final List<String> batchEvents = new ArrayList<>();

    /* The batch owner and its nesting depth — the begin/end pairing is checked as FileConfigStore does. */
    private Thread batchOwner;
    private int batchDepth;


    private static String full(String section, String key)
    {
        return section + "." + key;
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
        if (batchOwner != null && batchOwner != Thread.currentThread())
            throw new IllegalStateException("property save batch is held by " + batchOwner.getName());
        batchOwner = Thread.currentThread();
        batchDepth++;
        batchEvents.add("begin");
    }


    @Override
    public synchronized void endBatch()
    {
        if (batchOwner != Thread.currentThread())
            throw new IllegalStateException("endBatch() without beginBatch() on this thread");
        if (--batchDepth == 0)
            batchOwner = null;
        batchEvents.add("end");
    }


    @Override
    public synchronized String toJsonString()
    {
        return store.toString();
    }


    @Override
    public synchronized String getStringProperty(String section, String key) throws ConfigNotFoundException
    {
        String value = store.get(full(section, key));
        if (value == null)
            throw new ConfigNotFoundException(full(section, key));
        return value;
    }


    @Override
    public synchronized String getStringProperty(String section, String key, String defaultValue)
    {
        return store.getOrDefault(full(section, key), defaultValue);
    }


    @Override
    public synchronized void setStringProperty(String section, String key, String value)
    {
        store.put(full(section, key), value);
    }


    @Override
    public synchronized void removeProperty(String section, String key)
    {
        store.remove(full(section, key));
    }


    @Override
    public synchronized void removePropertiesWithPrefix(String prefix)
    {
        store.keySet().removeIf((k) -> k.startsWith(prefix));
    }


    @Override
    public synchronized void renamePropertiesWithPrefix(String oldPrefix, String newPrefix)
    {
        Map<String, String> renamed = new TreeMap<>();
        store.entrySet().removeIf((e) -> {
            if (!e.getKey().startsWith(oldPrefix))
                return false;
            renamed.put(newPrefix + e.getKey().substring(oldPrefix.length()), e.getValue());
            return true;
        });
        store.putAll(renamed);
    }


    @Override
    public synchronized int getIntProperty(String section, String key) throws ConfigNotFoundException
    {
        return Integer.parseInt(getStringProperty(section, key));
    }


    @Override
    public synchronized int getIntProperty(String section, String key, int defaultValue)
    {
        String value = store.get(full(section, key));
        return value == null ? defaultValue : Integer.parseInt(value);
    }


    @Override
    public synchronized void setIntProperty(String section, String key, int value)
    {
        store.put(full(section, key), Integer.toString(value));
    }


    @Override
    public synchronized boolean getBooleanProperty(String section, String key) throws ConfigNotFoundException
    {
        return Boolean.parseBoolean(getStringProperty(section, key));
    }


    @Override
    public synchronized boolean getBooleanProperty(String section, String key, boolean defaultValue)
    {
        String value = store.get(full(section, key));
        return value == null ? defaultValue : Boolean.parseBoolean(value);
    }


    @Override
    public synchronized void setBooleanProperty(String section, String key, boolean value)
    {
        store.put(full(section, key), Boolean.toString(value));
    }
}
