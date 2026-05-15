package com.buzbuz.smartautoclicker.core.common.actions.gesture

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import kotlin.random.Random

data class ParallelGestureBatch(
    val gesture: GestureDescription,
    val tailDelayMs: Long,
)

class ParallelGestureBatchBuilder(
    private val random: Random?,
) {

    private var builder: GestureDescription.Builder? = null
    private var strokeCount: Int = 0
    private val trackTimelineMs: MutableMap<Int, Long> = mutableMapOf()
    private val trackStrokeTimelineMs: MutableMap<Int, Long> = mutableMapOf()

    fun hasPendingStrokes(): Boolean = builder != null

    fun addGesture(trackIndex: Int, path: Path, durationMs: Long): Boolean {
        val normalizedTrackIndex = trackIndex.normalizeGestureTrack()
        val actualDurationMs = getActualStrokeDuration(durationMs, random)
        val startTimeMs = trackTimelineMs[normalizedTrackIndex] ?: 0L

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

        clear()
        return ParallelGestureBatch(
            gesture = gesture,
            tailDelayMs = (maxTrackEndTimeMs - maxStrokeEndTimeMs).coerceAtLeast(0L),
        )
    }

    private fun clear() {
        builder = null
        strokeCount = 0
        trackTimelineMs.clear()
        trackStrokeTimelineMs.clear()
    }
}
