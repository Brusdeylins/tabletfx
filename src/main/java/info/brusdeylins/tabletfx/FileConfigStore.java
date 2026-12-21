/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.invoke.MethodHandles;
import java.nio.channels.Channels;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The default {@link ConfigStore}: the file {@value #FILE_NAME} in the working directory the host hands over, in
 * the {@link Properties} format, which carries every value losslessly ({@code \}uXXXX escapes). A key is
 * {@code section.key}; a set value is trimmed, null is stored as the empty string.
 *
 * <p>
 * Every save writes the whole file to a temporary file beside it and moves that onto it, serialized against
 * every other save of this store — a reader sees the old file or the new one, never a half-written one; the
 * {@link StartupObserver} hears of a write after that serialization is released. A batch
 * holds back the saves of its owner thread until its end, which writes once; a JVM ending inside a batch still
 * writes the held-back save from a shutdown hook. A failed write is logged, never thrown: the saves come from UI
 * gestures that cannot handle it, and the values in memory stay correct. A file {@link #load()} cannot read is
 * copied aside to {@value #FILE_NAME}{@code .unreadable} (numbered when taken) before a save replaces it; without
 * that copy no save writes.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public final class FileConfigStore implements ConfigStore
{

    /** The name of the file in the working directory. */
    public static final String FILE_NAME = "tabletfx.properties";

    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    /* ONE temporary name, overwritten by the next save: a JVM ending mid-write leaves no growing litter */
    private static final String TEMP_SUFFIX = ".tmp";

    /* The copy of a file load() could not read; an earlier one is never overwritten, the next gets a number */
    private static final String UNREADABLE_SUFFIX = ".unreadable";

    /* write()'s result for a failed write: the observer hears nothing */
    private static final long NOT_WRITTEN = -1;

    private final Path file;
    private final StartupObserver observer;
    private final Properties prop = new Properties();

    /* Set when an unreadable file could not be copied aside: no save may replace the only copy of it */
    private volatile boolean writeRefused;

    /* The thread holding the batch, its nesting depth, a save it held back, the flush hook of an open batch */
    private Thread batchOwner;
    private int batchDepth;
    private boolean batchOwed;
    private Thread batchFlushHook;

    /**
     * A store on the file {@value #FILE_NAME} in {@code workDir}; nothing is read before {@link #load()}, nothing
     * is written before the first {@link #save()}.
     *
     * @param workDir  the working directory, created on the first save
     * @param observer notified of every write, null for none
     */
    public FileConfigStore(Path workDir, StartupObserver observer)
    {
        if (workDir == null) {
            throw new IllegalArgumentException("Working directory must not be NULL.");
        }
        this.file = workDir.resolve(FILE_NAME);
        this.observer = observer != null ? observer : StartupObserver.NONE;
    }


    /**
     * The file of this store.
     *
     * @return the path of {@value #FILE_NAME} in the working directory
     */
    public Path file()
    {
        return file;
    }


    @Override
    public void load()
    {
        if (!Files.exists(file))
            return;
        try (InputStream input = Files.newInputStream(file)) {
            prop.load(input);
        } catch (IOException | IllegalArgumentException e) {
            /*
             * IllegalArgumentException: a malformed unicode escape. The set stays partial and the next save replaces
             * the whole file, so the file is kept aside first.
             */
            log.fatal("Error loading the TabletFX configuration: " + file, e);
            if (!this.keepUnreadable())
                writeRefused = true;
        }
    }


    /*
     * Copies the file load() could not read aside, never over an earlier copy: a taken name passes on to the next
     * numbered one. Returns false when no copy was made of a file that is still there.
     */
    private boolean keepUnreadable()
    {
        String name = file.getFileName() + UNREADABLE_SUFFIX;
        Path aside = file.resolveSibling(name);
        for (int n = 1;; n++) {
            try {
                /* with its permissions: an owner-only file stays owner-only in its copy */
                Files.copy(file, aside, StandardCopyOption.COPY_ATTRIBUTES);
                log.warn("Kept the unreadable TabletFX configuration as {}", aside);
                return true;
            } catch (FileAlreadyExistsException taken) {
                aside = file.resolveSibling(name + "." + n);
            } catch (NoSuchFileException gone) {
                /* the file vanished since load(): nothing left that a save could replace */
                return true;
            } catch (IOException e) {
                log.fatal("Error copying the unreadable TabletFX configuration aside, no save replaces it", e);
                return false;
            }
        }
    }


    @Override
    public void save()
    {
        long written;
        synchronized (this) {
            if (Thread.currentThread() == batchOwner) {
                batchOwed = true;
                return;
            }
            written = this.write();
        }
        /*
         * the observer only once the lock is released — a foreign callback never runs under it. Called inline, not
         * from a helper: below the observer stay only the entry points save / endBatch, which a host naming the
         * writer from the stack tells apart from its caller.
         */
        if (written != NOT_WRITTEN)
            observer.configSaved(written);
    }


    /*
     * The write itself — the batch owner's hold-back does not apply to it (see save(), the flush hook). Returns the
     * size of the written file for the observer (0 without one), NOT_WRITTEN when the write failed.
     */
    private synchronized long write()
    {
        /* logged once by load() */
        if (writeRefused)
            return NOT_WRITTEN;
        Path temp = null;
        try {
            Path directory = file.getParent();
            /* one stat per save: createDirectories on an existing directory fails a mkdir and builds an exception */
            if (directory != null && !Files.isDirectory(directory))
                Files.createDirectories(directory);
            temp = file.resolveSibling(file.getFileName() + TEMP_SUFFIX);
            Set<PosixFilePermission> permissions = this.currentPermissions();
            /* a leftover temporary file is replaced, never written through: a link there would redirect the write */
            Files.deleteIfExists(temp);
            /* created with the kept permissions, never with wider ones: an open handle survives a later chmod */
            FileAttribute<?>[] attributes = permissions != null
                    ? new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(permissions)}
                    : new FileAttribute<?>[0];
            try (OutputStream output = Channels.newOutputStream(Files.newByteChannel(temp,
                    Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), attributes))) {
                prop.store(output, null);
            }
            /* exactly the kept ones: the umask narrows the mode of a created file */
            if (permissions != null)
                Files.setPosixFilePermissions(temp, permissions);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException notAtomic) {
                /* still a whole-file replacement, never a truncate-in-place */
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
            /* the size only for a real observer; length() never throws, so a written file is never a failed save */
            return observer != StartupObserver.NONE ? file.toFile().length() : 0;
        } catch (IOException e) {
            log.fatal("Error saving the TabletFX configuration: " + file, e);
            return NOT_WRITTEN;
        } finally {
            if (temp != null)
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    log.warn("Left a temporary configuration file behind: {}", temp);
                }
        }
    }


    /*
     * The permissions the temporary file takes over, null without a file or without POSIX permissions. The move
     * replaces the file, so permissions narrowed on it (e.g. owner-only) would fall back to the default of a new file.
     */
    private Set<PosixFilePermission> currentPermissions() throws IOException
    {
        PosixFileAttributeView current = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (current == null)
            return null;
        try {
            return current.readAttributes().permissions();
        } catch (NoSuchFileException firstSave) {
            /* no file yet: nothing to keep — one stat per save instead of an exists() check before the read */
            return null;
        }
    }


    @Override
    public synchronized void beginBatch()
    {
        if (batchOwner != null && batchOwner != Thread.currentThread())
            throw new IllegalStateException("config save batch is held by " + batchOwner.getName());
        batchOwner = Thread.currentThread();
        if (batchDepth++ == 0)
            this.armBatchFlush();
    }


    /* A JVM ending inside a batch writes the held-back save from this hook — not the owner, so it writes at once. */
    private void armBatchFlush()
    {
        Thread hook = new Thread(this::flushHeldBatch, "tabletfx-config-batch-flush");
        try {
            Runtime.getRuntime().addShutdownHook(hook);
            batchFlushHook = hook;
        } catch (IllegalStateException shuttingDown) {
            log.debug("JVM is shutting down — no flush hook for the config save batch");
        }
    }


    /* Removes the flush hook of a batch that ended normally. */
    private void disarmBatchFlush()
    {
        if (batchFlushHook == null)
            return;
        try {
            Runtime.getRuntime().removeShutdownHook(batchFlushHook);
        } catch (IllegalStateException shuttingDown) {
            log.debug("JVM is shutting down — flush hook of the config save batch stays");
        }
        batchFlushHook = null;
    }


    /* The shutdown hook's write of an owed save; package-private for the test. */
    void flushHeldBatch()
    {
        long written;
        synchronized (this) {
            if (!batchOwed)
                return;
            batchOwed = false;
            written = this.write();
        }
        /* outside the lock, as in save() */
        if (written != NOT_WRITTEN)
            observer.configSaved(written);
    }


    @Override
    public void endBatch()
    {
        long written;
        synchronized (this) {
            if (batchOwner != Thread.currentThread())
                throw new IllegalStateException("endBatch() without beginBatch() on this thread");
            if (--batchDepth > 0)
                return;
            batchOwner = null;
            this.disarmBatchFlush();
            if (!batchOwed)
                return;
            batchOwed = false;
            written = this.write();
        }
        /* outside the lock, as in save() */
        if (written != NOT_WRITTEN)
            observer.configSaved(written);
    }


    @Override
    public String toJsonString()
    {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        for (String key : prop.stringPropertyNames())
            sb.append("  \"").append(jsonEscaped(key)).append("\": \"").append(jsonEscaped(prop.getProperty(key)))
                    .append("\",\n");
        if (sb.length() > 2)
            sb.setLength(sb.length() - 2);
        sb.append("\n}");
        return sb.toString();
    }


    /* The body of a JSON string (RFC 8259, section 7): quote, backslash and the control characters escaped. */
    private static String jsonEscaped(String text)
    {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20)
                        sb.append(String.format("\\u%04x", (int) c));
                    else
                        sb.append(c);
                }
            }
        }
        return sb.toString();
    }


    /* The stored key of {@code section} and {@code key}, null when either is null or blank. */
    private static String qualified(String section, String key)
    {
        if (section == null || key == null || section.trim().isEmpty() || key.trim().isEmpty())
            return null;
        return section.trim() + "." + key.trim();
    }


    /*
     * The stored value of {@code section} and {@code key}, null when absent or either is null or blank — the
     * defaulted getters use it: a restore reads many absent keys, and an exception each would be costly.
     */
    private String lookup(String section, String key)
    {
        String qualified = qualified(section, key);
        return qualified != null ? prop.getProperty(qualified) : null;
    }


    @Override
    public String getStringProperty(String section, String key) throws ConfigNotFoundException
    {
        String qualified = qualified(section, key);
        if (qualified == null)
            throw new ConfigNotFoundException("Section and key must not be null or empty");
        String value = prop.getProperty(qualified);
        if (value == null)
            throw new ConfigNotFoundException("Property not found: " + qualified);
        return value;
    }


    @Override
    public String getStringProperty(String section, String key, String defaultValue)
    {
        String value = lookup(section, key);
        return value != null ? value : defaultValue;
    }


    @Override
    public void setStringProperty(String section, String key, String value)
    {
        String qualified = qualified(section, key);
        if (qualified == null) {
            log.error("Section and key must not be null or empty");
            return;
        }
        prop.setProperty(qualified, value != null ? value.trim() : "");
    }


    @Override
    public void removeProperty(String section, String key)
    {
        String qualified = qualified(section, key);
        if (qualified == null) {
            log.error("Section and key must not be null or empty");
            return;
        }
        prop.remove(qualified);
    }


    @Override
    public void removePropertiesWithPrefix(String prefix)
    {
        if (prefix == null || prefix.trim().isEmpty()) {
            log.error("Prefix must not be null or empty");
            return;
        }
        prop.keySet().removeIf((k) -> k.toString().startsWith(prefix.trim()));
    }


    @Override
    public void renamePropertiesWithPrefix(String oldPrefix, String newPrefix)
    {
        if (oldPrefix == null || newPrefix == null || oldPrefix.trim().isEmpty() || newPrefix.trim().isEmpty()) {
            log.error("Old prefix and new prefix must not be null or empty");
            return;
        }
        String from = oldPrefix.trim();
        String to = newPrefix.trim();

        /* collected first: renaming while iterating the table fails */
        List<String> keys = new ArrayList<>();
        for (String key : prop.stringPropertyNames())
            if (key.startsWith(from))
                keys.add(key);
        for (String key : keys)
            prop.setProperty(to + key.substring(from.length()), (String) prop.remove(key));
    }


    @Override
    public int getIntProperty(String section, String key) throws ConfigNotFoundException
    {
        String value = getStringProperty(section, key);
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new ConfigNotFoundException("Cannot parse integer value: " + value + " for " + section + "." + key);
        }
    }


    @Override
    public int getIntProperty(String section, String key, int defaultValue)
    {
        String value = lookup(section, key);
        if (value == null)
            return defaultValue;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }


    @Override
    public void setIntProperty(String section, String key, int value)
    {
        setStringProperty(section, key, Integer.toString(value));
    }


    @Override
    public boolean getBooleanProperty(String section, String key) throws ConfigNotFoundException
    {
        return Boolean.parseBoolean(getStringProperty(section, key).trim());
    }


    @Override
    public boolean getBooleanProperty(String section, String key, boolean defaultValue)
    {
        String value = lookup(section, key);
        return value != null ? Boolean.parseBoolean(value.trim()) : defaultValue;
    }


    @Override
    public void setBooleanProperty(String section, String key, boolean value)
    {
        setStringProperty(section, key, Boolean.toString(value));
    }
}
