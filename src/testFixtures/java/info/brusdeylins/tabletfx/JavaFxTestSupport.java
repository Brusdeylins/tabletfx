/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;


/**
 * Starts the JavaFX toolkit once for tests that need real controls or windows, and runs test bodies on its thread.
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public final class JavaFxTestSupport
{
    /* Guarded by the class lock startToolkit() holds */
    private static boolean started;


    private JavaFxTestSupport()
    {
    }


    /**
     * Idempotent, and tolerant of a toolkit another test already started —
     * {@code Platform.startup} throws rather than answering that question.
     */
    public static synchronized void startToolkit()
    {
        if (!started) {
            start();
            started = true;
        }
        /*
         * The default implicit exit tears the whole platform down when the LAST
         * window closes — so one test that shows a dialog and closes it again
         * leaves every later test's Platform.runLater unrun, and they fail with
         * a timeout instead of a reason. Set on every call: the toolkit may have
         * been started by someone else, and it is idempotent.
         */
        Platform.setImplicitExit(false);
    }


    /**
     * Runs {@code body} on the FX thread, waits for it and hands back its result. What the body threw is rethrown
     * as is when unchecked and wrapped in an {@link AssertionError} when checked. On the FX thread it runs at once.
     */
    public static <T> T onFx(Callable<T> body)
    {
        if (Platform.isFxApplicationThread())
            try {
                return body.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                result.set(body.call());
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(60, TimeUnit.SECONDS))
                throw new AssertionError("FX block timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
        if (failure.get() instanceof RuntimeException e)
            throw e;
        if (failure.get() instanceof Error e)
            throw e;
        if (failure.get() != null)
            throw new AssertionError(failure.get());
        return result.get();
    }


    /** {@link #onFx(Callable)} for a body without a result. */
    public static void onFx(Runnable body)
    {
        onFx(() -> {
            body.run();
            return null;
        });
    }


    private static void start()
    {
        CountDownLatch up = new CountDownLatch(1);
        try {
            Platform.startup(up::countDown);
        } catch (IllegalStateException alreadyRunning) {
            return;
        }
        try {
            if (!up.await(30, TimeUnit.SECONDS))
                throw new IllegalStateException("JavaFX toolkit did not start within 30 s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while starting the JavaFX toolkit", e);
        }
    }
}
