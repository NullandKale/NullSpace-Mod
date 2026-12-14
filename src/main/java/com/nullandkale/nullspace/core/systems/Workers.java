package com.nullandkale.nullspace.core.systems;

import com.nullandkale.nullspace.NullSpace;

import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * One server's worker threads for one system (docs/design/lifecycle.md): made when the server starts (or when first used), named after the system, and shut
 * down with it. {@link ServerSystem#workers} declares them; work reaches them through {@link ServerSystem#async}.
 */
final class Workers
{
    /** How long a stopping server waits for a finishing pool before it carries on and says so. */
    private static final long FINISH_SECONDS = 60;

    private final String system;
    private final ServerSystem.Shutdown shutdown;
    private final ThreadPoolExecutor pool;
    private final AtomicLong done = new AtomicLong(), failed = new AtomicLong();
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean cancelled;

    Workers(String system, int threads, int priority, ServerSystem.Shutdown shutdown)
    {
        this.system = system;
        this.shutdown = shutdown;
        var number = new AtomicLong();
        pool = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task ->
        {
            var thread = new Thread(task, "nullspace-" + system + "-" + number.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(priority);
            return thread;
        });
        pool.allowCoreThreadTimeOut(true);
    }

    <T> CompletableFuture<T> async(Supplier<T> work)
    {
        var future = new CompletableFuture<T>();
        pending.add(future);
        future.whenComplete((value, failure) -> pending.remove(future));
        if (cancelled)
        {
            future.cancel(false);
            return future;
        }
        try
        {
            pool.execute(() ->
            {
                if (cancelled)
                {
                    future.cancel(false);
                    return;
                }
                try
                {
                    future.complete(work.get());
                    done.incrementAndGet();
                }
                catch (Throwable failure)
                {
                    failed.incrementAndGet();
                    if (!cancelled)
                        NullSpace.LOGGER.error("Work on the {} workers failed", system, failure);
                    future.completeExceptionally(failure);
                }
            });
        }
        catch (RejectedExecutionException stopped)
        {
            future.cancel(false);
        }
        return future;
    }

    boolean cancelled()
    {
        return cancelled || Thread.currentThread().isInterrupted();
    }

    /** Stops the pool as its policy says. Called once, while the server stops. */
    void stop()
    {
        if (shutdown == ServerSystem.Shutdown.CANCEL)
        {
            cancelled = true;
            pool.shutdownNow();
            for (var future : pending)
                future.cancel(false);
            return;
        }
        pool.shutdown();
        try
        {
            if (!pool.awaitTermination(FINISH_SECONDS, TimeUnit.SECONDS))
                NullSpace.LOGGER.error("The {} workers did not finish their {} queued tasks within {} seconds of the server stopping", system, pool.getQueue().size(), FINISH_SECONDS);
        }
        catch (InterruptedException interrupted)
        {
            Thread.currentThread().interrupt();
        }
    }

    /** One line for the systems command. */
    String describe()
    {
        return pool.getPoolSize() + "/" + pool.getMaximumPoolSize() + " threads, " + pool.getQueue().size() + " queued, " + pool.getActiveCount() + " running, " + done.get() + " done, " + failed.get() + " failed";
    }
}
