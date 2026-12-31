package com.xilon.jarvis;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.concurrent.TimeUnit;

/** Single admission point per native model. A cancellation never releases the active owner. */
public final class NativeInferenceGate {
    private static final class Ticket {
        final long id;
        final int priority;
        Ticket(long id, int priority) { this.id = id; this.priority = priority; }
    }
    private final int capacity;
    private final ArrayList<Ticket> pending = new ArrayList<>();
    private final LinkedHashSet<Long> cancelled = new LinkedHashSet<>();
    private long active;

    public NativeInferenceGate(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity");
        this.capacity = capacity;
    }

    public synchronized boolean acquire(long id, int priority, long timeoutMs) throws InterruptedException {
        if (id <= 0 || cancelled.contains(id)) return false;
        if (active == id || pending.stream().anyMatch(t -> t.id == id))
            throw new IllegalArgumentException("Duplicate session");
        if (pending.size() >= capacity) return false;
        Ticket ticket = new Ticket(id, priority);
        int i = 0;
        while (i < pending.size() && pending.get(i).priority <= priority) i++;
        pending.add(i, ticket);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMs));
        try {
            for (;;) {
                if (cancelled.contains(id)) return false;
                long left = deadline - System.nanoTime();
                if (left <= 0) { remember(id); return false; }
                if (active == 0 && !pending.isEmpty() && pending.get(0) == ticket) {
                    pending.remove(0);
                    active = id;
                    return true;
                }
                TimeUnit.NANOSECONDS.timedWait(this, left);
            }
        } finally {
            pending.remove(ticket);
            notifyAll();
        }
    }

    public synchronized long activeId() { return active; }
    public synchronized boolean isCancelled(long id) { return cancelled.contains(id); }

    public synchronized boolean cancel(long id) {
        if (id <= 0) return false;
        remember(id);
        notifyAll();
        return active == id;
    }

    public synchronized long cancelAll() {
        if (active != 0) remember(active);
        for (Ticket t : pending) remember(t.id);
        notifyAll();
        return active;
    }

    public synchronized void release(long id) {
        if (active != id) throw new IllegalStateException("Wrong session owner");
        active = 0;
        notifyAll();
    }

    public synchronized int queued() { return pending.size(); }

    private void remember(long id) {
        cancelled.add(id);
        while (cancelled.size() > 256) {
            Long victim = null;
            for (Long candidate : cancelled) {
                if (candidate != active && pending.stream().noneMatch(t -> t.id == candidate)) {
                    victim = candidate;
                    break;
                }
            }
            if (victim == null) break;
            cancelled.remove(victim);
        }
    }
}
