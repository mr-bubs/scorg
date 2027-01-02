package com.ncorti.kotlin.template.app

/** A second identical observation must be separated by a short monotonic interval. */
internal class CandidateStability(private val minimumMs: Long = 100) {
    private var firstSeen = emptyMap<String, Long>()

    fun observe(keys: Set<String>, nowMs: Long): Set<String> {
        firstSeen = keys.associateWith { firstSeen[it] ?: nowMs }
        return firstSeen.filterValues { nowMs - it >= minimumMs }.keys
    }

    fun clear() { firstSeen = emptyMap() }
}
