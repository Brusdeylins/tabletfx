/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import static info.brusdeylins.tabletfx.JavaFxTestSupport.onFx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.lang.management.ManagementFactory;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;


/**
 * The display change state of one window group: the grace window of a display change opens and closes on
 * demand, and a change confirmed off the FX thread reaches every listener on the FX thread — a failing listener
 * does not keep it from the others. A shut down support leaves the static Screen list, even when its shutdown ran
 * before its queued listener registration.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
class DisplaySupportTest
{

    /* One display change a listener was told, and whether it was told on the FX thread. */
    private record Change(String oldHash, String newHash, boolean onFx) {
    }


    @BeforeAll
    static void toolkit()
    {
        JavaFxTestSupport.startToolkit();
    }


    @Test
    void theGraceWindowOpensOnAMarkAndClosesOnAClear()
    {
        DisplaySupport support = onFx(() -> new DisplaySupport());
        try {
            assertThat(support.inDisplayChangeGrace()).as("no change marked yet").isFalse();

            support.markDisplayChange();
            assertThat(support.inDisplayChangeGrace()).as("a change just marked").isTrue();

            support.clearDisplayChange();
            assertThat(support.inDisplayChangeGrace()).as("its restoration complete").isFalse();
        } finally {
            support.shutdown();
        }
    }


    @Test
    void aChangeConfirmedOffTheFxThreadReachesEveryListenerOnTheFxThread() throws InterruptedException
    {
        DisplaySupport support = onFx(() -> new DisplaySupport());
        try {
            List<Change> changes = new CopyOnWriteArrayList<>();
            support.addDisplayChangeListener((oldHash, newHash) -> {
                throw new IllegalStateException("listener failed");
            });
            support.addDisplayChangeListener((oldHash, newHash) -> {
                changes.add(new Change(oldHash, newHash, Platform.isFxApplicationThread()));
            });

            // The monitor confirms a change on its own thread
            Thread monitor = new Thread(() -> support.notifyDisplayChange("old-setup", "new-setup"));
            monitor.start();
            monitor.join();

            // The delivery is one FX task; the barrier runs behind it
            onFx(() -> {
            });

            assertThat(changes).containsExactly(new Change("old-setup", "new-setup", true));
        } finally {
            support.shutdown();
        }
    }


    @Test
    void aShutDownSupportIsNoLongerHeldByTheScreenList() throws InterruptedException
    {
        WeakReference<DisplaySupport> support = builtAndShutDown();

        // The removal is one FX task; the barrier runs behind it
        onFx(() -> {
        });
        collect(support);

        assertThat(support.get()).as("collected once shut down — the static Screen list let it go").isNull();
    }


    @Test
    void aShutdownBeforeTheQueuedRegistrationKeepsTheListenerOff() throws InterruptedException
    {
        WeakReference<DisplaySupport> support = shutDownBeforeItsRegistration();

        // The queued registration runs behind the shutdown; the barrier runs behind both
        onFx(() -> {
        });
        collect(support);

        assertThat(support.get()).as("collected — the registration behind the shutdown attached nothing").isNull();
    }


    /* Built on the FX thread, shut down off it — no reference to it outlives this call but a weak one. */
    private static WeakReference<DisplaySupport> builtAndShutDown()
    {
        DisplaySupport support = onFx(() -> new DisplaySupport());
        support.shutdown();
        return new WeakReference<>(support);
    }


    /*
     * Built off the FX thread while it is held, so its Screen listener registration queues behind a shutdown
     * already queued on the FX thread — no reference to it outlives this call but a weak one.
     */
    private static WeakReference<DisplaySupport> shutDownBeforeItsRegistration()
    {
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<DisplaySupport> built = new AtomicReference<>();
        Platform.runLater(() -> awaitQuietly(release));
        Platform.runLater(() -> built.getAndSet(null).shutdown());
        DisplaySupport support = new DisplaySupport();
        built.set(support);
        release.countDown();
        return new WeakReference<>(support);
    }


    /* An interrupt of the held FX thread ends the hold — the test's own bound then fails it. */
    private static void awaitQuietly(CountDownLatch latch)
    {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }


    /* Runs the collector until the reference clears — bounded. */
    private static void collect(WeakReference<?> reference) throws InterruptedException
    {
        assumeFalse(ManagementFactory.getRuntimeMXBean().getInputArguments().contains("-XX:+DisableExplicitGC"),
                "explicit GC is disabled in this JVM");
        for (int i = 0; i < 50 && reference.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
    }


    /** Between the two, a restoration ending on the FX thread would save the old windows under the new setup. */
    @Test
    void aConfirmedSetupIsInUseOnlyWithTheListenersToldOfIt()
    {
        DisplaySupport support = onFx(() -> new DisplaySupport());
        try {
            String before = support.getLastDisplaySetupHash();
            List<String> seen = new CopyOnWriteArrayList<>();
            support.addDisplayChangeListener((oldHash, newHash) -> seen.add(support.getLastDisplaySetupHash()));

            onFx(() -> {
                support.confirmDisplayChange(before, "new-setup");
                support.confirmDisplayChange(before, "new-setup");
                assertThat(support.getLastDisplaySetupHash()).isEqualTo(before);
            });
            onFx(() -> {
            });

            assertThat(seen).containsExactly("new-setup");
        } finally {
            support.shutdown();
        }
    }
}
