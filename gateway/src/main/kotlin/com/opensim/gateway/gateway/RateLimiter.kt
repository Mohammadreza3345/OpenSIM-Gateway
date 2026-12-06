package com.opensim.gateway.gateway

/**
 * Simple in-memory token bucket used for API clients, login attempts and
 * outbound sending limits. It is intentionally dependency free and testable.
 */
class RateLimiter(
    private val capacity: Int,
    private val refillPerSecond: Double,
    private val clock: GatewayClock,
) {
    private var tokens: Double = capacity.toDouble()
    private var lastRefill: Long = clock.now()

    @Synchronized
    fun tryAcquire(cost: Int = 1): Boolean {
        refill()
        if (tokens >= cost) {
            tokens -= cost
            return true
        }
        return false
    }

    @Synchronized
    fun retryAfterSeconds(cost: Int = 1): Long {
        refill()
        val missing = cost - tokens
        if (missing <= 0) return 0
        return kotlin.math.ceil(missing / refillPerSecond).toLong().coerceAtLeast(1)
    }

    @Synchronized
    fun available(): Int {
        refill()
        return tokens.toInt()
    }

    private fun refill() {
        val now = clock.now()
        val elapsed = (now - lastRefill).coerceAtLeast(0) / 1000.0
        if (elapsed > 0) {
            tokens = (tokens + elapsed * refillPerSecond).coerceAtMost(capacity.toDouble())
            lastRefill = now
        }
    }
}

/**
 * Per-client throttle for outbound sending.
 *
 * Authentication already allows 60 requests/minute per key; sending is far more
 * expensive (it spends real credit and can annoy real people), so it has its own
 * smaller budget. The state is in memory and therefore resets with the process,
 * which is acceptable for a loopback-first gateway.
 */
class SendThrottle(
    private val clock: GatewayClock,
    private val capacity: Int = 30,
    private val refillPerSecond: Double = 0.5,
) {
    private val limiters = java.util.concurrent.ConcurrentHashMap<String, RateLimiter>()

    fun allow(clientId: String): Boolean = limiterFor(clientId).tryAcquire()

    fun retryAfterSeconds(clientId: String): Long = limiterFor(clientId).retryAfterSeconds()

    private fun limiterFor(clientId: String): RateLimiter =
        limiters.getOrPut(clientId) { RateLimiter(capacity = capacity, refillPerSecond = refillPerSecond, clock = clock) }
}

/**
 * Brute force protection for the web panel login: after [maxAttempts] failures
 * the account is locked for an increasing amount of time.
 */
class LoginThrottle(
    private val maxAttempts: Int = 5,
    private val baseLockSeconds: Long = 60,
    private val clock: GatewayClock,
) {
    private var failures = 0
    private var lockedUntil = 0L

    @Synchronized
    fun isLocked(): Boolean = clock.now() < lockedUntil

    @Synchronized
    fun lockRemainingSeconds(): Long = ((lockedUntil - clock.now()) / 1000).coerceAtLeast(0)

    @Synchronized
    fun recordFailure() {
        failures += 1
        if (failures >= maxAttempts) {
            val factor = (failures - maxAttempts + 1).coerceAtMost(6)
            lockedUntil = clock.now() + baseLockSeconds * 1000 * factor
        }
    }

    @Synchronized
    fun recordSuccess() {
        failures = 0
        lockedUntil = 0
    }
}
