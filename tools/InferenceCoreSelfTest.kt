package com.xilon.jarvis

fun main() {
    var now = 1000L
    val c = InferenceCoordinator(clockMs = { now })
    val a = checkNotNull(c.reserve(timeoutMs = 5000))
    val b = checkNotNull(c.reserve(InferencePriority.BACKGROUND, timeoutMs = 1000))
    now = 2100
    check(!c.tryActivate(b))
    check(c.isCancelled(b))
    check(c.queueDepth() == 0)
    check(c.activeRequestId == a)
    now = 6000
    check(c.checkWatchdog() == a)
    check(c.stage == InferenceStage.CANCELLING)
    now = 11000
    check(c.checkWatchdog() == null)
    check(c.stage == InferenceStage.RECOVERING)
    check(c.reserve() == null)
    check(c.activeRequestId == a)
    val t = checkNotNull(c.complete(a))
    check(t.cancelled && t.timedOut && t.stage == InferenceStage.FAILED)
    check(c.stage == InferenceStage.IDLE)
    val next = checkNotNull(c.reserve())
    check(c.isCurrent(next))
    check(!c.isCurrent(a))
    check(c.complete(a) == null)
    check(c.complete(next) != null)
    check(LocalCalculator.evaluate("-2^2") == "-4")
    check(LocalCalculator.evaluate("2^3^2") == "512")
    check(LocalCalculator.evaluate("1/1000000000") == "0.000000001")
    val confirm = PendingConfirmation(command = "test", risk = ActionRisk.LOW, title = "test", reason = "test", createdAtNanos = 100L)
    check(!confirm.isExpired(59_000_000_100L))
    check(confirm.isExpired(60_000_000_100L))
    println("PASS: Kotlin coordinator queue expiration, watchdog, recovery/ACK, stale completion, calculator, confirmation TTL")
}
