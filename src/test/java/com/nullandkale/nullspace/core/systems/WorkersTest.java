package com.nullandkale.nullspace.core.systems;

import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorkersTest
{
    @Test
    void cancellingResolvesRunningQueuedAndSubsequentFutures() throws Exception
    {
        var workers = new Workers("cancel-regression", 1, Thread.NORM_PRIORITY, ServerSystem.Shutdown.CANCEL);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var executed = new AtomicInteger();
        var callbacks = new AtomicInteger();
        try
        {
            var running = workers.async(() ->
            {
                started.countDown();
                try
                {
                    // Deliberately ignore the interrupt until released: cancellation must
                    // resolve the future even when work has not returned yet.
                    while (release.getCount() != 0)
                        try
                        {
                            release.await();
                        }
                        catch (InterruptedException ignored)
                        {
                        }
                    return 1;
                }
                finally
                {
                    finished.countDown();
                }
            });
            assertTrue(started.await(5, TimeUnit.SECONDS), "The only worker must be occupied");
            var queued = workers.async(executed::incrementAndGet);
            var queuedAgain = workers.async(executed::incrementAndGet);
            for (var future : List.of(running, queued, queuedAgain))
                future.whenComplete((value, failure) -> callbacks.incrementAndGet());
            workers.stop();
            assertAll(() -> assertTrue(running.isCancelled()), () -> assertTrue(queued.isCancelled()), () -> assertTrue(queuedAgain.isCancelled()), () -> assertEquals(3, callbacks.get()), () -> assertEquals(0, executed.get()), () -> assertTrue(workers.async(executed::incrementAndGet).isCancelled()));
        }
        finally
        {
            release.countDown();
            workers.stop();
            assertTrue(finished.await(5, TimeUnit.SECONDS), "The worker must leave after the test releases it");
        }
    }
}
