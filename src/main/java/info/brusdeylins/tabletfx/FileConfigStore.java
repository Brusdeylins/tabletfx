/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * The default {@link ConfigStore}: the file {@value #FILE_NAME} in the working directory the host hands over, in
 * the {@link Properties} format, which carries every value losslessly ({@code \}uXXXX escapes). A key is
 * {@code section.key}; a set value is trimmed, null is stored as the empty string.
 *
 * <p>
 * Every save writes the whole file to a temporary file beside it and moves that onto it, serialized against
 * every other save of this store — a reader sees the old file or the new one, never a half-written one, also when a
 * second instance of the application uses the file; the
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

    private static final Logger log = System.getLogger(FileConfigStore.class.getName());

    /* A temporary name of this store's own: a second instance of the application may write at the same time */
    private static final String TEMP_SUFFIX = ".tmp";
    private final String tempSuffix = "." + UUID.randomUUID() + TEMP_SUFFIX;

    /* What a JVM ending mid-write left behind is removed once no running write can own it */
    private static final Duration TEMP_STALE = Duration.ofHours(1);

    /* How often and in which steps a move waits for another process to close the file — Windows locks an open one */
    private static final int MOVE_TRIES = 5;
    private static final long MOVE_PAUSE_MS = 30;

    /* The copy of a file load() could not read; an earlier one is never overwritten, the next gets a number */
    private static final String UNREADABLE_SUFFIX = ".unreadable";

    /* write()'s result for a failed write: the observer hears nothing */
    private static final long NOT_WRITTEN = -1;

    private final Path file;
    private final StartupObserver observer;
    private final Properties prop = new Properties();
    private boolean loaded;

    /* Set when an unreadable file could not be copied aside: no save may replace the only copy of it */
    private volatile boolean writeRefused;

    /* The open batches by the thread holding them, and the flush hook while there is one */
    private final Map<Thread, Batch> batches = new HashMap<>();
    private Thread batchFlushHook;

    /* The nesting depth of a batch and whether it held back a save. */
    private static final class Batch
    {
        private int depth;
        private boolean owed;
    }

    /**
     * A store on the file {@value #FILE_NAME} in {@code workDir}, without an observer.
     *
     * @param workDir the working directory, created on the first save
     * @since 0.9.0
     */
    public FileConfigStore(Path workDir)
    {
        this(workDir, StartupObserver.NONE);
    }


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


    /** Loads the file, once: a later call keeps the values in memory, which may not be saved yet. */
    @Override
    public synchronized void load()
    {
        if (loaded)
            return;
        loaded = true;
        this.removeStaleTemps();
        if (!Files.exists(file))
            return;
        try (InputStream input = input(file)) {
            prop.load(new StringReader(decoded(input.readAllBytes())));
        } catch (IOException | IllegalArgumentException e) {
            /*
             * IllegalArgumentException: a malformed unicode escape. Half a layout is worse than none: its tabs would
             * lose their types and its counters would hand out ids in use. The next save replaces the whole file, so
             * the file is kept aside first.
             */
            log.log(Level.ERROR, "Error loading the TabletFX configuration: " + file, e);
            prop.clear();
            if (!this.keepUnreadable())
                writeRefused = true;
        }
    }


    /* The store writes ASCII only; what an editor added is UTF-8, or else ISO 8859-1, the charset of the format. */
    private static String decoded(byte[] bytes)
    {
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            /* the byte order mark of a Windows editor is no part of the first key */
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException notUtf8) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }


    /* Removes the temporary files an ended JVM left behind, once they are older than TEMP_STALE. */
    private void removeStaleTemps()
    {
        /* beside the file behind a link, as write() does */
        Path directory;
        try {
            directory = (Files.exists(file) ? file.toRealPath() : file.toAbsolutePath()).getParent();
        } catch (IOException e) {
            log.log(Level.WARNING, "Could not look for old temporary configuration files of " + file, e);
            return;
        }
        if (directory == null || !Files.isDirectory(directory))
            return;
        try (DirectoryStream<Path> temps = Files.newDirectoryStream(directory, FILE_NAME + "*" + TEMP_SUFFIX)) {
            Instant stale = Instant.now().minus(TEMP_STALE);
            for (Path temp : temps)
                if (Files.getLastModifiedTime(temp, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(stale))
                    Files.deleteIfExists(temp);
        } catch (IOException | DirectoryIteratorException e) {
            log.log(Level.WARNING, "Could not remove old temporary configuration files in " + directory, e);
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
                log.log(Level.WARNING, "Kept the unreadable TabletFX configuration as " + aside);
                return true;
            } catch (FileAlreadyExistsException taken) {
                aside = file.resolveSibling(name + "." + n);
            } catch (NoSuchFileException gone) {
                /* the file vanished since load(): nothing left that a save could replace */
                return true;
            } catch (IOException e) {
                log.log(Level.ERROR, "Error copying the unreadable TabletFX configuration aside, no save replaces it",
                        e);
                return false;
            }
        }
    }


    @Override
    public void save()
    {
        long written;
        synchronized (this) {
            Batch batch = batches.get(Thread.currentThread());
            if (batch != null) {
                batch.owed = true;
                return;
            }
            written = this.write();
        }
        /*
         * the observer only once the lock is released — a foreign callback never runs under it
         */
        this.notifySaved(written);
    }


    /* An observer that fails must not fail the UI gesture that saved. */
    private void notifySaved(long written)
    {
        if (written == NOT_WRITTEN)
            return;
        try {
            observer.configSaved(written);
        } catch (RuntimeException e) {
            log.log(Level.ERROR, "The startup observer failed on a save", e);
        }
    }


    /* On disk through java.io: an NIO channel closes itself when its thread is interrupted. */
    private static InputStream input(Path path) throws IOException
    {
        return path.getFileSystem() == FileSystems.getDefault()
                ? new FileInputStream(path.toFile())
                : Files.newInputStream(path);
    }


    /* The counterpart of input(): on disk through java.io, too. */
    private static OutputStream output(Path path) throws IOException
    {
        return path.getFileSystem() == FileSystems.getDefault()
                ? new FileOutputStream(path.toFile())
                : Files.newOutputStream(path);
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
            Path target = this.linkTarget();
            temp = target.resolveSibling(FILE_NAME + tempSuffix);
            Set<PosixFilePermission> permissions = this.currentPermissions();
            /* created with the kept permissions, not open to others first; the owner has to write it, though */
            FileAttribute<?>[] attributes = new FileAttribute<?>[0];
            if (permissions != null) {
                Set<PosixFilePermission> writable = EnumSet.of(PosixFilePermission.OWNER_WRITE);
                writable.addAll(permissions);
                attributes = new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(writable)};
            }
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            prop.store(content, null);
            /* a leftover temporary file is replaced, never written through: a link there would redirect the write */
            Files.deleteIfExists(temp);
            Files.createFile(temp, attributes);
            try (OutputStream output = output(temp)) {
                content.writeTo(output);
            }
            /* exactly the kept ones: the umask narrows the mode of a created file */
            if (permissions != null)
                Files.setPosixFilePermissions(temp, permissions);
            /* the size only for a real observer, and before the move: a written file is never a failed save */
            long size = observer != StartupObserver.NONE ? Files.size(temp) : 0;
            replace(temp, target);
            temp = null;
            return size;
        } catch (IOException e) {
            log.log(Level.ERROR, "Error saving the TabletFX configuration: " + file, e);
            return NOT_WRITTEN;
        } finally {
            if (temp != null)
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.log(Level.WARNING, "Left a temporary configuration file behind: " + temp, e);
                }
        }
    }


    /*
     * The file to replace: a linked file stays linked, also while there is none behind the link yet. A link into a
     * directory that is not there now, on an unmounted volume for example, fails the save.
     */
    private Path linkTarget() throws IOException
    {
        if (!Files.isSymbolicLink(file))
            return file;
        if (Files.exists(file))
            return file.toRealPath();
        return file.resolveSibling(Files.readSymbolicLink(file));
    }


    /* Moves the written file onto the target, waiting a moment for another process that has it open. */
    private static void replace(Path temp, Path target) throws IOException
    {
        for (int tries = 1;; tries++)
            try {
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException notAtomic) {
                    /* still a whole-file replacement, never a truncate-in-place */
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (AccessDeniedException inUse) {
                if (tries == MOVE_TRIES)
                    throw inUse;
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(MOVE_PAUSE_MS));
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
        if (batches.isEmpty())
            this.armBatchFlush();
        batches.computeIfAbsent(Thread.currentThread(), (thread) -> new Batch()).depth++;
    }


    /* A JVM ending inside a batch writes the held-back save from this hook — not the owner, so it writes at once. */
    private void armBatchFlush()
    {
        Thread hook = new Thread(this::flushHeldBatch, "tabletfx-config-batch-flush");
        try {
            Runtime.getRuntime().addShutdownHook(hook);
            batchFlushHook = hook;
        } catch (IllegalStateException shuttingDown) {
            log.log(Level.DEBUG, "JVM is shutting down — no flush hook for the config save batch");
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
            log.log(Level.DEBUG, "JVM is shutting down — flush hook of the config save batch stays");
        }
        batchFlushHook = null;
    }


    /* The shutdown hook's write of an owed save; package-private for the test. */
    void flushHeldBatch()
    {
        long written;
        synchronized (this) {
            if (batches.values().stream().noneMatch((batch) -> batch.owed))
                return;
            batches.values().forEach((batch) -> batch.owed = false);
            written = this.write();
        }
        /* outside the lock, as in save() */
        this.notifySaved(written);
    }


    @Override
    public void endBatch()
    {
        long written;
        synchronized (this) {
            Batch batch = batches.get(Thread.currentThread());
            if (batch == null)
                throw new IllegalStateException("endBatch() without beginBatch() on this thread");
            if (--batch.depth > 0)
                return;
            batches.remove(Thread.currentThread());
            if (batches.isEmpty())
                this.disarmBatchFlush();
            if (!batch.owed)
                return;
            written = this.write();
        }
        /* outside the lock, as in save() */
        this.notifySaved(written);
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
            log.log(Level.ERROR, "Section and key must not be null or empty");
            return;
        }
        prop.setProperty(qualified, value != null ? value.trim() : "");
    }


    @Override
    public void removeProperty(String section, String key)
    {
        String qualified = qualified(section, key);
        if (qualified == null) {
            log.log(Level.ERROR, "Section and key must not be null or empty");
            return;
        }
        prop.remove(qualified);
    }


    @Override
    public void removePropertiesWithPrefix(String prefix)
    {
        if (prefix == null || prefix.trim().isEmpty()) {
            log.log(Level.ERROR, "Prefix must not be null or empty");
            return;
        }
        prop.keySet().removeIf((k) -> k.toString().startsWith(prefix.trim()));
    }


    @Override
    public void renamePropertiesWithPrefix(String oldPrefix, String newPrefix)
    {
        if (oldPrefix == null || newPrefix == null || oldPrefix.trim().isEmpty() || newPrefix.trim().isEmpty()) {
            log.log(Level.ERROR, "Old prefix and new prefix must not be null or empty");
            return;
        }
        String from = oldPrefix.trim();
        String to = newPrefix.trim();

        /* all taken out first: a new key may be the old one of another property */
        Map<String, Object> renamed = new HashMap<>();
        for (String key : prop.stringPropertyNames())
            if (key.startsWith(from))
                renamed.put(to + key.substring(from.length()), prop.remove(key));
        prop.putAll(renamed);
    }
}
