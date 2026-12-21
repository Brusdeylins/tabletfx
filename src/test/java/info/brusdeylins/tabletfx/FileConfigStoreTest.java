/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The default store of TabletFX: the file in the working directory carries every value back unchanged, a batch
 * writes once, and a write never leaves its temporary file behind.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class FileConfigStoreTest
{

    @TempDir
    Path workDir;

    /* the size of every write, as the host's startup observer sees it */
    private final List<Long> writes = new ArrayList<>();

    private final StartupObserver observer = new StartupObserver() {
        @Override
        public void configSaved(long bytes)
        {
            writes.add(bytes);
        }
    };


    @Test
    void aSavedValueLoadsBackUnchangedFromTheWorkingDirectory() throws ConfigNotFoundException
    {
        Path nested = workDir.resolve("not-yet");
        FileConfigStore store = new FileConfigStore(nested, observer);
        store.setStringProperty("tab.app1", "note", "  Ä = : # \\ €  ");
        store.setIntProperty("tab", "max-app-id", 7);
        store.setBooleanProperty("tab.app1", "visible", true);
        store.save();

        assertThat(store.file()).isEqualTo(nested.resolve(FileConfigStore.FILE_NAME)).exists();
        assertThat(nested.resolve(FileConfigStore.FILE_NAME + ".tmp")).doesNotExist();
        assertThat(writes).hasSize(1);

        FileConfigStore loaded = new FileConfigStore(nested, null);
        loaded.load();
        assertThat(loaded.getStringProperty("tab.app1", "note")).as("trimmed as PropertyManager stores it")
                .isEqualTo("Ä = : # \\ €");
        assertThat(loaded.getIntProperty("tab", "max-app-id")).isEqualTo(7);
        assertThat(loaded.getBooleanProperty("tab.app1", "visible")).isTrue();
        assertThatThrownBy(() -> loaded.getStringProperty("tab.app1", "missing"))
                .isInstanceOf(ConfigNotFoundException.class);
    }


    @Test
    void ownerOnlyPermissionsOfTheFileSurviveTheReplacingSave() throws Exception
    {
        assumeTrue(Files.getFileAttributeView(workDir, PosixFileAttributeView.class) != null, "POSIX file system");
        FileConfigStore store = new FileConfigStore(workDir, null);
        store.setStringProperty("tab", "a", "1");
        store.save();
        Set<PosixFilePermission> ownerOnly = PosixFilePermissions.fromString("rw-------");
        Files.setPosixFilePermissions(store.file(), ownerOnly);

        store.setStringProperty("tab", "a", "2");
        store.save();

        assertThat(Files.getPosixFilePermissions(store.file())).isEqualTo(ownerOnly);
        assertThat(workDir.resolve(FileConfigStore.FILE_NAME + ".tmp")).doesNotExist();
    }


    @Test
    void nothingIsReadBeforeLoadAndNothingWrittenBeforeSave() throws Exception
    {
        Path file = Files.writeString(workDir.resolve(FileConfigStore.FILE_NAME), "tab.app-ids=app9\n");
        FileConfigStore store = new FileConfigStore(workDir, observer);
        assertThat(store.getStringProperty("tab", "app-ids", null)).as("not read before load()").isNull();
        store.setStringProperty("tab", "other", "1");

        assertThat(file).as("not written before save()").hasContent("tab.app-ids=app9\n");
        assertThat(writes).isEmpty();
        store.load();
        assertThat(store.getStringProperty("tab", "app-ids")).as("the file is readable").isEqualTo("app9");
    }


    @Test
    void aFailedWriteLeavesNoTemporaryFileAndTellsTheObserverNothing() throws Exception
    {
        FileConfigStore store = new FileConfigStore(workDir, observer);
        /* a non-empty directory in place of the file: the temporary file is written, the move onto it fails */
        Path blocker = Files.createDirectories(store.file().resolve("child"));
        store.setStringProperty("tab", "a", "1");
        store.save();

        assertThat(writes).isEmpty();
        assertThat(workDir.resolve(FileConfigStore.FILE_NAME + ".tmp")).doesNotExist();
        assertThat(blocker).isDirectory();
    }


    @Test
    void anUnparsableIntIsNotFoundAndTheDefaultedGetterFallsBack()
    {
        FileConfigStore store = new FileConfigStore(workDir, null);
        store.setStringProperty("tab", "max-app-id", "7x");

        assertThatThrownBy(() -> store.getIntProperty("tab", "max-app-id")).isInstanceOf(ConfigNotFoundException.class);
        assertThat(store.getIntProperty("tab", "max-app-id", 5)).isEqualTo(5);
    }


    @Test
    void aRemovedPropertyIsGoneFromTheSavedFile() throws ConfigNotFoundException
    {
        FileConfigStore store = new FileConfigStore(workDir, null);
        store.setStringProperty("tab", "a", "1");
        store.setStringProperty("tab", "b", "2");
        store.save();
        store.removeProperty("tab", "a");
        assertThat(store.getStringProperty("tab", "a", null)).isNull();
        store.save();

        FileConfigStore loaded = new FileConfigStore(workDir, null);
        loaded.load();
        assertThat(loaded.getStringProperty("tab", "a", null)).isNull();
        assertThat(loaded.getStringProperty("tab", "b")).isEqualTo("2");
    }


    @Test
    void anUnreadableFileIsCopiedAsideBeforeTheFirstSaveReplacesIt() throws Exception
    {
        byte[] original = "tab.a=1\ntab.b=\\uZZZZ\n".getBytes(StandardCharsets.ISO_8859_1);
        byte[] earlier = "an earlier copy\n".getBytes(StandardCharsets.ISO_8859_1);
        Files.write(workDir.resolve(FileConfigStore.FILE_NAME), original);
        Files.write(workDir.resolve(FileConfigStore.FILE_NAME + ".unreadable"), earlier);
        FileConfigStore store = new FileConfigStore(workDir, observer);
        store.load();
        store.setStringProperty("tab", "c", "3");
        store.save();

        assertThat(writes).as("the save still writes").hasSize(1);
        assertThat(workDir.resolve(FileConfigStore.FILE_NAME + ".unreadable")).as("never overwritten")
                .hasBinaryContent(earlier);
        assertThat(workDir.resolve(FileConfigStore.FILE_NAME + ".unreadable.1")).hasBinaryContent(original);
    }


    @Test
    void anUnreadableFileThatCannotBeCopiedAsideIsNeverReplaced() throws Exception
    {
        assumeTrue(Files.getFileAttributeView(workDir, PosixFileAttributeView.class) != null, "POSIX file system");
        Path file = Files.writeString(workDir.resolve(FileConfigStore.FILE_NAME), "tab.a=1\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("-w-------"));
        assumeTrue(!Files.isReadable(file), "permissions apply to this user");
        FileConfigStore store = new FileConfigStore(workDir, observer);
        store.load();
        store.setStringProperty("tab", "a", "2");
        store.save();

        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        assertThat(file).hasContent("tab.a=1");
        assertThat(writes).isEmpty();
    }


    @Test
    void aBatchHoldsBackTheSavesOfItsThreadAndWritesOnce()
    {
        FileConfigStore store = new FileConfigStore(workDir, observer);
        store.beginBatch();
        store.beginBatch();
        store.setStringProperty("tab", "a", "1");
        store.save();
        store.setStringProperty("tab", "b", "2");
        store.save();
        store.endBatch();
        assertThat(writes).as("the inner end writes nothing").isEmpty();
        store.endBatch();

        assertThat(writes).as("the outer end writes once").hasSize(1);
        assertThat(store.file()).exists();
    }


    @Test
    void aBatchBelongsToOneThread() throws InterruptedException
    {
        FileConfigStore store = new FileConfigStore(workDir, observer);
        store.beginBatch();
        List<Throwable> failures = new ArrayList<>();
        Thread other = new Thread(() -> {
            try {
                store.beginBatch();
            } catch (IllegalStateException expected) {
                failures.add(expected);
            }
            store.save();
        });
        other.start();
        other.join();
        store.endBatch();

        assertThat(failures).as("another thread cannot join the batch").hasSize(1);
        assertThat(writes).as("another thread's save is never held back").hasSize(1);
        assertThatThrownBy(store::endBatch).isInstanceOf(IllegalStateException.class);
    }


    @Test
    void anotherThreadCannotEndTheBatchOfTheOwner() throws Exception
    {
        FileConfigStore store = new FileConfigStore(workDir, observer);
        store.beginBatch();
        try {
            store.save();
            /* without the owner check the other thread would end the batch and write the owed save */
            assertThat(thrownOnAnotherThread(store::endBatch)).isInstanceOf(IllegalStateException.class);
            assertThat(writes).as("the owner's batch is still open").isEmpty();
        } finally {
            store.endBatch();
        }
        assertThat(writes).as("the owner's end writes").hasSize(1);
    }


    @Test
    void theShutdownHookWritesTheHeldBackSaveOnce()
    {
        FileConfigStore store = new FileConfigStore(workDir, observer);
        store.beginBatch();
        try {
            store.setStringProperty("tab", "heldBack", "yes");
            store.save();
            assertThat(writes).as("held back until the batch end").isEmpty();

            /* a no-op flush writes nothing here; one leaving the save owed makes the end below write it again */
            store.flushHeldBatch();
            assertThat(writes).as("the hook writes the owed save").hasSize(1);
            assertThat(store.file()).exists();
        } finally {
            store.endBatch();
        }

        assertThat(writes).as("the flushed save is not owed again").hasSize(1);
    }


    /* Runs the action on a fresh thread and returns what it threw, or null. */
    private static Throwable thrownOnAnotherThread(Runnable action) throws InterruptedException
    {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread other = new Thread(() -> {
            try {
                action.run();
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        other.start();
        other.join();
        return thrown.get();
    }


    @Test
    void prefixesAreRemovedAndRenamedOverTheWholeKey() throws Exception
    {
        FileConfigStore store = new FileConfigStore(workDir, null);
        store.setStringProperty("tab.set1.win2", "app-ids", "app1");
        store.setStringProperty("tab.set1.win2", "x", "10");
        store.setStringProperty("tab.set1.win3", "x", "20");

        store.renamePropertiesWithPrefix("tab.set1.win2.", "tab.set1.win9.");
        assertThat(store.getStringProperty("tab.set1.win9", "app-ids")).isEqualTo("app1");
        assertThat(store.getStringProperty("tab.set1.win9", "x")).isEqualTo("10");
        assertThat(store.getStringProperty("tab.set1.win2", "x", null)).isNull();

        store.removePropertiesWithPrefix("tab.set1.win9.");
        assertThat(store.getStringProperty("tab.set1.win9", "x", null)).isNull();
        assertThat(store.getStringProperty("tab.set1.win3", "x")).isEqualTo("20");
        assertThat(Files.exists(store.file())).isFalse();
    }
}
