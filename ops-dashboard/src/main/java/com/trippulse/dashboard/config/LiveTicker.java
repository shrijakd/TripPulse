package com.trippulse.dashboard.config;

import com.trippulse.dashboard.adapter.in.ws.ExpiringSessions;
import com.trippulse.dashboard.application.OpsProjection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One thread that flushes the projection every flush interval and sweeps expired WebSocket
 * sessions. A single thread keeps deltas in version order; an exception is logged and never stops
 * the schedule (a scheduled task that throws is otherwise silently cancelled).
 */
final class LiveTicker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(LiveTicker.class);
    private static final Duration SWEEP = Duration.ofSeconds(15);

    private final OpsProjection projection;
    private final ExpiringSessions sessions;
    private final Duration flushInterval;
    private volatile ScheduledExecutorService executor;

    LiveTicker(OpsProjection projection, ExpiringSessions sessions, Duration flushInterval) {
        this.projection = projection;
        this.sessions = sessions;
        this.flushInterval = flushInterval;
    }

    @Override
    public void start() {
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("ops-live").daemon().factory());
        executor.scheduleWithFixedDelay(guarded("flush", projection::flush), flushInterval.toMillis(),
                flushInterval.toMillis(), TimeUnit.MILLISECONDS);
        executor.scheduleWithFixedDelay(guarded("sweep", sessions::closeExpired), SWEEP.toMillis(), SWEEP.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        ScheduledExecutorService running = executor;
        if (running != null) {
            running.shutdownNow();
            executor = null;
        }
    }

    @Override
    public boolean isRunning() {
        return executor != null;
    }

    private static Runnable guarded(String name, Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.error("Live {} failed; will try again", name, e);
            }
        };
    }
}
