package com.opensim.gateway.core.common

/** Indirection over wall clock time so queue logic is testable. */
interface TimeSource {
    fun nowMillis(): Long
}

object SystemTimeSource : TimeSource {
    override fun nowMillis(): Long = System.currentTimeMillis()
}
