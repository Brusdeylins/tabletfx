/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;


/**
 * {@link FileConfigStore} in unusual situations: a damaged, linked or hand-edited file, a second store on the same
 * file, an interrupted thread, a JVM ending inside a batch.
 *
 * @author Matthias Brusdeylins
 * @since 0.9.0
 */
class FileConfigStoreRobustnessTest
{
    @TempDir
    private Path workDir;


    private Path file()
    {
        return workDir.resolve(FileConfigStore.FILE_NAME);
    }


    private FileConfigStore loaded()
    {
        FileConfigStore store = new FileConfigStore(workDir);
        store.load();
        return store;
    }


    @Test
    void ofADamagedFileNothingIsUsed() throws IOException
    {
        Files.writeString(file(), "tab.app-ids=app1,app2\ntab.app1.title=\\uXYZ1\ntab.max-app-id=2\n");

        FileConfigStore store = loaded();

        assertThat(store.getStringProperty("tab", "app-ids", null)).isNull();
        assertThat(workDir.resolve(FileConfigStore.FILE_NAME + ".unreadable")).exists();
    }


    @Test
    void aLostCounterHandsOutNoIdInUse()
    {
        InMemoryConfigStore store = new InMemoryConfigStore();
        store.setStringProperty("tab", "app-ids", "app1,app7,odd,app99999999999");
        store.setStringProperty("tab", "max-app-id", "damaged");
        store.setStringProperty("tab", "set-ids", "set3");
        store.setStringProperty("tab.set3", "win-ids", "win1,win4");
        LayoutStore layout = new LayoutStore(store);

        assertThat(List.of(layout.getNextTabletID(), layout.getNextWindowID(), layout.getNextDisplaySetupID()))
                .containsExactly(8, 5, 4);
        assertThat(layout.getNextTabletID()).isEqualTo(9);
    }


    /** Two instances of the application: a reader never meets a half-written file, no save fails. */
    @Test
    void twoStoresWriteTheSameFileWhole() throws Exception
    {
        AtomicBoolean writing = new AtomicBoolean(true);
        CountDownLatch written = new CountDownLatch(2);
        int[] saves = new int[2];
        for (int writer = 0; writer < 2; writer++) {
            int index = writer;
            FileConfigStore store = new FileConfigStore(workDir, new StartupObserver() {
                @Override
                public void configSaved(long size)
                {
                    saves[index]++;
                }
            });
            for (int key = 0; key < 1000; key++)
                store.setStringProperty("tab", "key" + key, "value");
            store.setStringProperty("tab", "last", "value");
            Thread.ofPlatform().start(() -> {
                for (int i = 0; i < 100; i++)
                    store.save();
                written.countDown();
            });
        }
        Thread.ofPlatform().start(() -> {
            try {
                written.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            writing.set(false);
        });

        int read = 0;
        while (writing.get())
            if (Files.exists(file())) {
                assertThat(Files.readAllLines(file())).as("lines: 1001 keys and the date").hasSize(1002);
                read++;
            }

        assertThat(read).isPositive();
        assertThat(saves).containsExactly(100, 100);
        try (Stream<Path> files = Files.list(workDir)) {
            assertThat(files).containsExactly(file());
        }
    }


    @Test
    void onlyAnOldTemporaryFileIsRemoved() throws IOException
    {
        Path old = Files.writeString(workDir.resolve(FileConfigStore.FILE_NAME + ".1-1.tmp"), "half");
        Path fresh = Files.writeString(workDir.resolve(FileConfigStore.FILE_NAME + ".2-1.tmp"), "half");
        Files.setLastModifiedTime(old, FileTime.from(Instant.now().minus(Duration.ofHours(2))));

        loaded();

        assertThat(old).doesNotExist();
        assertThat(fresh).exists();
    }


    @Test
    void aSecondLoadKeepsTheUnsavedValues() throws IOException
    {
        Files.writeString(file(), "tab.max-app-id=5\n");
        FileConfigStore store = loaded();
        store.setIntProperty("tab", "max-app-id", 6);

        store.load();

        assertThat(store.getIntProperty("tab", "max-app-id", 0)).isEqualTo(6);
    }


    @Test
    void anInterruptedThreadSaves()
    {
        FileConfigStore store = loaded();
        store.setStringProperty("a", "b", "c");
        Thread.currentThread().interrupt();
        try {
            store.save();
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }

        assertThat(loaded().getStringProperty("a", "b", null)).isEqualTo("c");
    }


    /** Read as unreadable, the layout would be lost. */
    @Test
    void anInterruptedThreadLoads()
    {
        FileConfigStore store = loaded();
        store.setStringProperty("a", "b", "saved");
        store.save();

        Thread.currentThread().interrupt();
        FileConfigStore read = loaded();
        boolean stillInterrupted = Thread.interrupted();

        assertThat(read.getStringProperty("a", "b", null)).isEqualTo("saved");
        assertThat(stillInterrupted).isTrue();
    }


    /** A host ends its executor while it saves, for example. */
    @Test
    void aThreadInterruptedAmidTheWriteSaves()
    {
        FileConfigStore store = loaded();
        for (int i = 0; i < 2000; i++)
            store.setStringProperty("key", "k" + i, "value " + i);
        AtomicBoolean saving = new AtomicBoolean(true);
        Thread saver = Thread.currentThread();
        Thread interrupter = new Thread(() -> {
            while (saving.get()) {
                saver.interrupt();
                Thread.onSpinWait();
            }
        });
        List<String> lost = new ArrayList<>();
        interrupter.start();
        try {
            for (int i = 0; i < 50; i++) {
                store.setStringProperty("a", "b", "round " + i);
                store.save();
                Thread.interrupted();
                FileConfigStore read = new FileConfigStore(workDir);
                read.load();
                if (!("round " + i).equals(read.getStringProperty("a", "b", null)))
                    lost.add("round " + i);
            }
        } finally {
            saving.set(false);
            while (interrupter.isAlive())
                Thread.onSpinWait();
            Thread.interrupted();
        }

        assertThat(lost).isEmpty();
    }


    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aLinkWithoutItsFileIsWrittenThrough() throws IOException
    {
        Path target = Files.createDirectory(workDir.resolve("dotfiles")).resolve("mine");
        Files.createSymbolicLink(file(), Path.of("dotfiles", "mine"));
        FileConfigStore store = loaded();
        store.setStringProperty("a", "b", "new");

        store.save();

        assertThat(file()).isSymbolicLink();
        assertThat(Files.readString(target)).contains("a.b=new");
    }


    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aLinkIntoAMissingDirectoryIsNotReplaced() throws IOException
    {
        Files.createSymbolicLink(file(), workDir.resolve("unmounted").resolve("mine"));
        FileConfigStore store = loaded();
        store.setStringProperty("a", "b", "new");

        store.save();

        assertThat(file()).isSymbolicLink();
        assertThat(workDir.resolve("unmounted")).doesNotExist();
    }


    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aLinkedFileStaysLinked() throws IOException
    {
        Path target = Files.writeString(Files.createDirectory(workDir.resolve("dotfiles")).resolve("mine"),
                "a.b=old\n");
        Files.createSymbolicLink(file(), target);
        FileConfigStore store = loaded();
        store.setStringProperty("a", "b", "new");

        store.save();

        assertThat(file()).isSymbolicLink();
        assertThat(Files.readString(target)).contains("a.b=new");
    }


    @Test
    void aHandEditIsReadInItsCharset() throws IOException
    {
        Files.write(file(), "a.b=Börse €\n".getBytes(StandardCharsets.UTF_8));
        assertThat(loaded().getStringProperty("a", "b", null)).isEqualTo("Börse €");

        Files.write(file(), "a.b=Börse\n".getBytes(StandardCharsets.ISO_8859_1));
        assertThat(loaded().getStringProperty("a", "b", null)).isEqualTo("Börse");
    }


    @Test
    void aByteOrderMarkIsNoPartOfTheFirstKey() throws IOException
    {
        Files.writeString(file(), "\uFEFFa.b=c\n");

        assertThat(loaded().getStringProperty("a", "b", null)).isEqualTo("c");
    }


    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aReadOnlyFileIsReplacedAndStaysReadOnly() throws IOException
    {
        Files.writeString(file(), "a.b=old\n");
        Files.setPosixFilePermissions(file(), PosixFilePermissions.fromString("r--------"));
        FileConfigStore store = loaded();
        store.setStringProperty("a", "b", "new");

        store.save();

        assertThat(loaded().getStringProperty("a", "b", null)).isEqualTo("new");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file()))).isEqualTo("r--------");
    }


    /** A host's test may keep the configuration on a file system of its own. */
    @Test
    void anotherFileSystemHoldsTheFile() throws IOException
    {
        long[] size = new long[1];
        try (FileSystem zip = FileSystems.newFileSystem(workDir.resolve("config.zip"), Map.of("create", "true"))) {
            FileConfigStore store = new FileConfigStore(zip.getPath("/"), new StartupObserver() {
                @Override
                public void configSaved(long written)
                {
                    size[0] = written;
                }
            });
            store.load();
            store.setStringProperty("a", "b", "c");
            store.save();

            assertThat(Files.readString(zip.getPath("/", FileConfigStore.FILE_NAME))).contains("a.b=c");
        }
        assertThat(size[0]).isPositive();
    }


    @Test
    void aFailingObserverFailsNoSave()
    {
        FileConfigStore store = new FileConfigStore(workDir, new StartupObserver() {
            @Override
            public void configSaved(long size)
            {
                throw new IllegalStateException("observer");
            }
        });
        store.setStringProperty("a", "b", "c");

        store.beginBatch();
        store.save();
        store.endBatch();
        store.save();

        assertThat(loaded().getStringProperty("a", "b", null)).isEqualTo("c");
    }


    @Test
    void bothStoresAnswerAlike()
    {
        FileConfigStore onFile = loaded();
        InMemoryConfigStore inMemory = new InMemoryConfigStore();
        for (ConfigStore store : List.of(onFile, inMemory)) {
            String name = store.getClass().getSimpleName();
            store.setStringProperty(" tab ", " number ", " 12x ");
            store.setStringProperty("tab", "none", null);
            store.setStringProperty(" ", "key", "ignored");
            store.setStringProperty("tab", null, "ignored");
            store.removePropertiesWithPrefix(" ");
            store.renamePropertiesWithPrefix(null, "x");
            store.setStringProperty("a", "x", "1");
            store.setStringProperty("aa", "x", "2");
            store.renamePropertiesWithPrefix("a", "aa");

            assertThat(store.getStringProperty("tab", "number", null)).as(name).isEqualTo("12x");
            assertThat(store.getStringProperty("tab", "none", "default")).as(name).isEmpty();
            assertThat(store.getStringProperty(" ", "key", "default")).as(name).isEqualTo("default");
            assertThat(store.getIntProperty("tab", "number", 7)).as(name).isEqualTo(7);
            assertThatThrownBy(() -> store.getIntProperty("tab", "number")).as(name)
                    .isInstanceOf(ConfigNotFoundException.class);
            assertThat(store.getStringProperty("aa", "x", null)).as(name).isEqualTo("1");
            assertThat(store.getStringProperty("aaa", "x", null)).as(name).isEqualTo("2");
        }
    }


    @Test
    void aBatchEndsAlsoWhenItsWorkThrows()
    {
        FileConfigStore store = loaded();
        LayoutStore layout = new LayoutStore(store);

        assertThatThrownBy(() -> layout.inSaveBatch(() -> {
            layout.getNextTabletID();
            throw new IllegalStateException("work");
        })).hasMessage("work");

        assertThat(loaded().getIntProperty("tab", "max-app-id", 0)).isEqualTo(1);
    }


    /** The shutdown hook of a batch holds its store only as long as the batch is open. */
    @Test
    void anEndedBatchHoldsNoStore() throws InterruptedException
    {
        WeakReference<FileConfigStore> reference = new WeakReference<>(batched());
        for (int i = 0; i < 50 && reference.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }

        assertThat(reference.get()).isNull();
    }


    private FileConfigStore batched()
    {
        FileConfigStore store = loaded();
        store.beginBatch();
        store.endBatch();
        return store;
    }

    /** Ends its JVM inside a batch. */
    static final class ExitInsideABatch
    {
        private ExitInsideABatch()
        {
        }


        public static void main(String[] args)
        {
            FileConfigStore store = new FileConfigStore(Path.of(args[0]), null);
            store.beginBatch();
            store.setStringProperty("a", "b", "held back");
            store.save();
            System.exit(0);
        }
    }


    @Test
    void aJvmEndingInsideABatchWritesTheHeldBackSave() throws Exception
    {
        Process jvm = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("java.class.path"), ExitInsideABatch.class.getName(), workDir.toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();

        try {
            assertThat(jvm.waitFor(60, TimeUnit.SECONDS)).isTrue();
        } finally {
            jvm.destroyForcibly();
        }
        assertThat(loaded().getStringProperty("a", "b", null)).isEqualTo("held back");
    }
}
