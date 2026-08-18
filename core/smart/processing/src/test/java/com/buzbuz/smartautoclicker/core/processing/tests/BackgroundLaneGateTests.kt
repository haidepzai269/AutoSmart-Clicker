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
package com.buzbuz.smartautoclicker.core.processing.tests

import com.buzbuz.smartautoclicker.core.processing.data.processor.lane.BackgroundLaneGate
import com.buzbuz.smartautoclicker.core.processing.data.processor.lane.BackgroundLaneGate.Transition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decides when a background lane holds the screen and when it lets go. */
class BackgroundLaneGateTests {

    private fun gate(missesBeforeStop: Int = 3): BackgroundLaneGate =
        BackgroundLaneGate(missesBeforeStop)

    private fun BackgroundLaneGate.detected(): Transition =
        onFrame(conditionFulfilled = true, eventEnabled = true)

    private fun BackgroundLaneGate.missed(): Transition =
        onFrame(conditionFulfilled = false, eventEnabled = true)

    @Test
    fun idle_staysIdleWithoutCondition() {
        assertEquals(Transition.IDLE, gate().missed())
    }

    @Test
    fun idle_startsOnFirstDetection() {
        val gate = gate()

        assertEquals(Transition.START, gate.detected())
        assertTrue(gate.isRunning)
    }

    @Test
    fun idle_doesNotStartWhileTheEventIsDisabled() {
        val gate = gate()

        assertEquals(Transition.IDLE, gate.onFrame(conditionFulfilled = true, eventEnabled = false))
        assertFalse(gate.isRunning)
    }

    @Test
    fun running_continuesWhileDetected() {
        val gate = gate().apply { detected() }

        assertEquals(Transition.CONTINUE, gate.detected())
        assertEquals(Transition.CONTINUE, gate.detected())
        assertTrue(gate.isRunning)
    }

    @Test
    fun running_survivesFewerMissesThanTheThreshold() {
        val gate = gate(missesBeforeStop = 3).apply { detected() }

        assertEquals(Transition.CONTINUE, gate.missed())
        assertEquals(Transition.CONTINUE, gate.missed())
        assertTrue(gate.isRunning)
    }

    @Test
    fun running_stopsOnTheThresholdMiss() {
        val gate = gate(missesBeforeStop = 3).apply { detected() }
        gate.missed()
        gate.missed()

        assertEquals(Transition.STOP, gate.missed())
        assertFalse(gate.isRunning)
    }

    @Test
    fun running_oneDetectionResetsTheMissCount() {
        val gate = gate(missesBeforeStop = 3).apply { detected() }
        gate.missed()
        gate.missed()

        gate.detected()

        assertEquals(Transition.CONTINUE, gate.missed())
        assertEquals(Transition.CONTINUE, gate.missed())
        assertEquals(Transition.STOP, gate.missed())
    }

    @Test
    fun running_stopsImmediatelyWhenDisabled() {
        val gate = gate(missesBeforeStop = 3).apply { detected() }

        // A disable is a decision, not a detection miss: no hysteresis applies.
        assertEquals(Transition.STOP, gate.onFrame(conditionFulfilled = true, eventEnabled = false))
        assertFalse(gate.isRunning)
    }

    @Test
    fun running_stopsWhenTheScenarioStops() {
        val gate = gate().apply { detected() }

        assertEquals(Transition.STOP, gate.onScenarioStopped())
        assertFalse(gate.isRunning)
    }

    @Test
    fun idle_scenarioStopIsANoOp() {
        assertEquals(Transition.IDLE, gate().onScenarioStopped())
    }

    @Test
    fun stopped_canStartAgain() {
        val gate = gate(missesBeforeStop = 1).apply { detected() }
        gate.missed()

        assertEquals(Transition.START, gate.detected())
        assertTrue(gate.isRunning)
    }

    @Test
    fun stopped_missCountDoesNotLeakIntoTheNextRun() {
        val gate = gate(missesBeforeStop = 2).apply { detected() }
        gate.missed()
        gate.missed()
        gate.detected()

        assertEquals(Transition.CONTINUE, gate.missed())
        assertEquals(Transition.STOP, gate.missed())
    }

    @Test
    fun threshold_ofOneStopsOnTheFirstMiss() {
        val gate = gate(missesBeforeStop = 1).apply { detected() }

        assertEquals(Transition.STOP, gate.missed())
    }

    @Test
    fun threshold_belowOneIsTreatedAsOne() {
        val gate = gate(missesBeforeStop = 0).apply { detected() }

        assertEquals(Transition.STOP, gate.missed())
    }
}
