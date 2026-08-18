/*
 * Copyright (C) 2026 Kevin Buzeau
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.buzbuz.smartautoclicker.core.processing.data

import android.os.SystemClock
import android.util.Log

import java.util.concurrent.atomic.AtomicLong

/**
 * One line per second describing what the detection loop actually did.
 *
 * It exists because every question asked about this loop so far -- is it re-reading the same frame, how much of a
 * second goes into injecting rather than looking -- was answered by reading code and guessing at the magnitude. The
 * numbers below are the ones that settle it, and they are cheap enough to leave in: a handful of atomic adds per
 * pass, and a single log line per second, well under the rate at which Android starts dropping an app's logs.
 *
 * Enable with: adb shell setprop log.tag.ProcessingMetrics INFO
 */
internal object ProcessingMetrics {

    /** Upper bounds of the reaction histogram, in milliseconds. Anything above the last one lands in the overflow. */
    private val REACTION_BUCKETS_MS = longArrayOf(100, 200, 300, 500)

    private val passes = AtomicLong(0)
    private val freshFrames = AtomicLong(0)
    private val processNs = AtomicLong(0)
    private val actionNs = AtomicLong(0)
    private val actionCount = AtomicLong(0)

    /**
     * How long after the screen was captured the app acted on it, bucketed.
     *
     * The one number that decides whether a reaction floor is worth its cost. A person cannot answer a stimulus in
     * under ~200ms and their spread is wide and right skewed; if this histogram already has a thin left tail, the
     * gap is a matter of trimming it rather than of delaying everything, which is a far cheaper thing to buy.
     */
    private val reactionBuckets = Array(REACTION_BUCKETS_MS.size + 1) { AtomicLong(0) }

    /** When the screen the current pass is looking at was captured. */
    @Volatile private var frameAcquiredAtNs: Long = 0L

    @Volatile private var windowStartMs: Long = 0L

    /**
     * Gated on VERBOSE, not INFO: INFO is on by default, and this would then write a line every second of every run
     * for everyone -- the exact rate at which Android starts dropping this app's logs, which has cost this project
     * two debugging sessions already.
     */
    val isEnabled: Boolean
        get() = Log.isLoggable(TAG, Log.VERBOSE)

    fun reset() {
        reactionBuckets.forEach { bucket -> bucket.set(0) }
        frameAcquiredAtNs = 0L
        passes.set(0)
        freshFrames.set(0)
        processNs.set(0)
        actionNs.set(0)
        actionCount.set(0)
        windowStartMs = SystemClock.elapsedRealtime()
    }

    /** Called with the screen in hand, before anything looks at it. */
    fun onFrameAcquired(atNs: Long) {
        if (!isEnabled) return
        frameAcquiredAtNs = atNs
    }

    /**
     * An event's actions are about to run because its condition was just seen.
     *
     * Measured from the capture rather than from the match: what a game can subtract is the moment it drew the thing
     * against the moment the touch arrived, and everything in between is ours.
     */
    fun onReaction(atNs: Long) {
        if (!isEnabled) return

        val acquiredAt = frameAcquiredAtNs
        if (acquiredAt == 0L) return

        val latencyMs = (atNs - acquiredAt) / 1_000_000L
        val bucket = REACTION_BUCKETS_MS.indexOfFirst { limit -> latencyMs < limit }
        reactionBuckets[if (bucket < 0) REACTION_BUCKETS_MS.size else bucket].incrementAndGet()
    }

    /** One turn of the detection loop, and whether the screen it looked at was actually a new one. */
    fun onPass(frameWasFresh: Boolean, durationNs: Long) {
        if (!isEnabled) return

        passes.incrementAndGet()
        if (frameWasFresh) freshFrames.incrementAndGet()
        processNs.addAndGet(durationNs)

        maybeLog()
    }

    /** Time the loop spent executing actions rather than looking at the screen. */
    fun onActionsExecuted(durationNs: Long) {
        if (!isEnabled) return

        actionNs.addAndGet(durationNs)
        actionCount.incrementAndGet()
    }

    private fun maybeLog() {
        val now = SystemClock.elapsedRealtime()
        val start = windowStartMs
        if (start == 0L) {
            windowStartMs = now
            return
        }

        val elapsedMs = now - start
        if (elapsedMs < WINDOW_MS) return
        windowStartMs = now

        val passCount = passes.getAndSet(0)
        val fresh = freshFrames.getAndSet(0)
        val process = processNs.getAndSet(0)
        val actions = actionNs.getAndSet(0)
        val actionRuns = actionCount.getAndSet(0)
        if (passCount == 0L) return

        val reactions = reactionBuckets.joinToString("/") { bucket -> bucket.getAndSet(0).toString() }

        Log.i(
            TAG,
            "passes=$passCount fresh=$fresh (${fresh * 100 / passCount}%) " +
                    "reactMs[<100/<200/<300/<500/500+]=$reactions " +
                    "avgPass=${process / passCount / 1_000_000}ms " +
                    "inActions=${actions * 100 / (elapsedMs * 1_000_000)}% of wall (${actionRuns} runs) " +
                    "busy=${process * 100 / (elapsedMs * 1_000_000)}% of wall"
        )
    }

    private const val TAG = "ProcessingMetrics"
    private const val WINDOW_MS = 1_000L
}
