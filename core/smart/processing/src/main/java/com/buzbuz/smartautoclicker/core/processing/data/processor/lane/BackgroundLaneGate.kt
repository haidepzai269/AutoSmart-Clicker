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
package com.buzbuz.smartautoclicker.core.processing.data.processor.lane

/**
 * Decides, frame by frame, whether a background lane should be injecting.
 *
 * A lane runs outside the ordered event loop, so nothing else tells it when to
 * let go of the screen: this gate is the only thing between a lane and a
 * contact that never lifts.
 *
 * @param missesBeforeStop how many consecutive frames without the condition are
 * tolerated before the lane is stopped. Values below one are raised to one.
 */
internal class BackgroundLaneGate(missesBeforeStop: Int = DEFAULT_MISSES_BEFORE_STOP) {

    enum class Transition {
        /** The lane was idle and must now acquire the screen. */
        START,
        /** The lane keeps whatever it is doing. */
        CONTINUE,
        /** The lane must finish the gesture in flight and release. */
        STOP,
        /** The lane was idle and stays idle. */
        IDLE,
    }

    private val missesBeforeStop: Int = missesBeforeStop.coerceAtLeast(1)

    var isRunning: Boolean = false
        private set

    private var consecutiveMisses: Int = 0

    /**
     * @param conditionFulfilled whether the gating condition was detected on this frame.
     * @param eventEnabled whether the event is still enabled, as another event may have
     * disabled it through a toggle action.
     */
    fun onFrame(conditionFulfilled: Boolean, eventEnabled: Boolean): Transition {
        // A disable is a decision, unlike a detection miss which is noise, so it
        // bypasses the hysteresis entirely.
        if (!eventEnabled) return release()

        if (conditionFulfilled) {
            consecutiveMisses = 0
            if (isRunning) return Transition.CONTINUE

            isRunning = true
            return Transition.START
        }

        if (!isRunning) return Transition.IDLE

        // Detection drops a frame often enough that stopping on the first miss would
        // make the lane stutter, and a start/stop cadence locked to the frame rate is
        // exactly the pattern a human hand never produces.
        consecutiveMisses++
        return if (consecutiveMisses < missesBeforeStop) Transition.CONTINUE else release()
    }

    fun onScenarioStopped(): Transition = release()

    private fun release(): Transition {
        consecutiveMisses = 0
        if (!isRunning) return Transition.IDLE

        isRunning = false
        return Transition.STOP
    }
}

/** Tolerated detection misses before a lane releases the screen. */
internal const val DEFAULT_MISSES_BEFORE_STOP: Int = 3
