package com.xilon.jarvis;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Standalone JVM test; no Android runtime or model required. */
public final class NativeInferenceGateSelfTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    private static void awaitQueued(NativeInferenceGate g, int n) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (g.queued() != n && System.nanoTime() < end) Thread.sleep(2);
        check(g.queued() == n, "Queue expected " + n);
    }
    public static void main(String[] args) throws Exception {
        NativeInferenceGate gate = new NativeInferenceGate(2);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            check(gate.acquire(1, 0, 1000), "initial admission");
            AtomicInteger order = new AtomicInteger();
            Future<Integer> bg = pool.submit(() -> {
                check(gate.acquire(2, 2, 2000), "background admission");
                try { return order.incrementAndGet(); } finally { gate.release(2); }
            });
            awaitQueued(gate, 1);
            Future<Integer> fg = pool.submit(() -> {
                check(gate.acquire(3, 0, 2000), "foreground admission");
                try { return order.incrementAndGet(); } finally { gate.release(3); }
            });
            awaitQueued(gate, 2);
            check(!gate.acquire(4, 0, 1000), "bounded queue");
            check(!gate.cancel(999), "stale cancellation must not affect owner");
            check(!gate.isCancelled(1), "owner intact");
            check(gate.cancel(1), "cancel owner");
            check(gate.activeId() == 1, "cancel is not ACK");
            check(!bg.isDone() && !fg.isDone(), "no overlapping owners");
            gate.release(1);
            check(fg.get(3, TimeUnit.SECONDS) == 1 && bg.get(3, TimeUnit.SECONDS) == 2, "priority order");
            check(!gate.acquire(999, 0, 1000), "cancel before admission");
            check(gate.acquire(5, 0, 1000), "restart");
            Future<Boolean> timeout = pool.submit(() -> gate.acquire(6, 0, 50));
            check(!timeout.get(2, TimeUnit.SECONDS), "queue timeout");
            check(gate.isCancelled(6), "expired ID");
            Future<Boolean> queued = pool.submit(() -> gate.acquire(7, 0, 2000));
            awaitQueued(gate, 1);
            check(gate.cancelAll() == 5, "stop all owner");
            check(!queued.get(2, TimeUnit.SECONDS), "stop all queued");
            check(gate.activeId() == 5, "stop all waits for ACK");
            gate.release(5);
            for (int i = 0; i < 100; i++) {
                long id = 1000 + i;
                check(gate.acquire(id, 0, 1000), "cycle admission");
                check(gate.cancel(id), "cycle cancel");
                check(gate.activeId() == id, "cycle ownership");
                gate.release(id);
            }
            check(gate.activeId() == 0 && gate.queued() == 0, "clean end");
            System.out.println("PASS: bounded queue, priority, timeout, exact cancellation, stop-all, 100 cancellation/restart cycles (JVM gate only)");
        } finally { pool.shutdownNow(); }
    }
}
