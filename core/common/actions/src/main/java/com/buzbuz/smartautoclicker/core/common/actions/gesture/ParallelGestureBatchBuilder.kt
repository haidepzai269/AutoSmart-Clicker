package com.buzbuz.smartautoclicker.core.common.actions.gesture

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

data class ParallelGestureBatch(
    val gesture: GestureDescription,
    val tailDelayMs: Long,
    /** End time of the last stroke of the batch: how long the gesture itself should take. */
    val gestureDurationMs: Long = 0L,
)

class ParallelGestureBatchBuilder(
    private val random: Random?,
) {

    private var builder: GestureDescription.Builder? = null
    private var strokeCount: Int = 0
    private val trackTimelineMs: MutableMap<Int, Long> = mutableMapOf()
    private val trackStrokeTimelineMs: MutableMap<Int, Long> = mutableMapOf()

    /**
     * Identifies a batch in the logs, so the strokes of one dispatch can be told apart.
     *
     * The id is taken from a process wide counter: a builder is created for each event execution, so
     * a per instance counter would restart at 1 on every event and tell nothing apart.
     */
    private var batchId: Int = nextBatchId.getAndIncrement()

    fun hasPendingStrokes(): Boolean = builder != null

    fun addGesture(trackIndex: Int, path: Path, durationMs: Long): Boolean {
        val normalizedTrackIndex = trackIndex.normalizeGestureTrack()
        val actualDurationMs = getActualStrokeDuration(durationMs, random)
        val startTimeMs = trackTimelineMs[normalizedTrackIndex] ?: 0L

        /*
         * One stroke per track and no more. A batch exists to make the tracks of an
         * event press at the same moment; a second stroke on a track already used is
         * not simultaneous with anything, it just follows.
         *
         * Packing those into the same gesture is what turns an event with a dozen
         * clicks into a single description spanning seconds, and the system turns
         * that into a pointer stream whose action index outruns its pointer count.
         * Whoever receives it then dies on `pointerIndex out of range` -- the game,
         * the system ui, anything on screen. Flushing keeps each press its own
         * gesture, which is what it always was before batching existed.
         */
        if (trackStrokeTimelineMs.containsKey(normalizedTrackIndex)) return false

        if (strokeCount >= GestureDescription.getMaxStrokeCount()) return false
        if (startTimeMs + actualDurationMs > GestureDescription.getMaxGestureDuration()) return false

        val currentBuilder = builder ?: GestureDescription.Builder().also { builder = it }
        currentBuilder.addSingleStroke(
            path = path,
            durationMs = actualDurationMs,
            startTime = startTimeMs,
            random = null,
        )

        val strokeEndTimeMs = startTimeMs + actualDurationMs
        trackTimelineMs[normalizedTrackIndex] = strokeEndTimeMs
        trackStrokeTimelineMs[normalizedTrackIndex] = strokeEndTimeMs
        strokeCount++

        if (Log.isLoggable(TAG, Log.VERBOSE)) {
            Log.v(
                TAG,
                "batch#$batchId stroke$strokeCount: track=$normalizedTrackIndex " +
                        "startTime=${startTimeMs}ms duration=${actualDurationMs}ms"
            )
        }

        return true
    }

    fun addDelay(trackIndex: Int, durationMs: Long) {
        if (durationMs <= 0L) return

        val normalizedTrackIndex = trackIndex.normalizeGestureTrack()
        val trackCurrentTimeMs = trackTimelineMs[normalizedTrackIndex] ?: 0L
        trackTimelineMs[normalizedTrackIndex] = trackCurrentTimeMs + durationMs
    }

    fun build(): ParallelGestureBatch? {
        val gesture = builder?.build() ?: return null
        val maxStrokeEndTimeMs = trackStrokeTimelineMs.maxOfOrNull { it.value } ?: 0L
        val maxTrackEndTimeMs = trackTimelineMs.maxOfOrNull { it.value } ?: maxStrokeEndTimeMs
        val tailDelayMs = (maxTrackEndTimeMs - maxStrokeEndTimeMs).coerceAtLeast(0L)

        /*
         * Strokes sharing a start time are dispatched as a single multi touch gesture:
         * this is what makes the tracks of one event run in parallel.
         *
         * Verbose rather than debug: a running scenario dispatches dozens of times a
         * second, and Android's chatty throttling starts dropping lines from the whole
         * process once it does -- taking the rare lines that actually explain a
         * problem with it. Turn on when needed:
         *   adb shell setprop log.tag.GestureBatch VERBOSE
         */
        if (Log.isLoggable(TAG, Log.VERBOSE)) {
            Log.v(
                TAG,
                "batch#$batchId DISPATCH: ${gesture.strokeCount} stroke(s) on " +
                        "track(s) ${trackTimelineMs.keys.sorted()}, tailDelay=${tailDelayMs}ms"
            )
        }

        clear()
        batchId = nextBatchId.getAndIncrement()

        return ParallelGestureBatch(
            gesture = gesture,
            tailDelayMs = tailDelayMs,
            gestureDurationMs = maxStrokeEndTimeMs,
        )
    }

    private fun clear() {
        builder = null
        strokeCount = 0
        trackTimelineMs.clear()
        trackStrokeTimelineMs.clear()
    }
}

/** Process wide batch counter, so every dispatched gesture batch gets its own id in the logs. */
private val nextBatchId = AtomicInteger(1)

/** Tag for logs. */
private const val TAG = "GestureBatch"
