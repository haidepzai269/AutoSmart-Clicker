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
package com.buzbuz.smartautoclicker.core.common.rootinput

import com.buzbuz.smartautoclicker.core.common.rootinput.script.HumanTouchProfile
import com.buzbuz.smartautoclicker.core.common.rootinput.script.HumanTouchScripter
import com.buzbuz.smartautoclicker.core.common.rootinput.script.NO_PRESSURE
import com.buzbuz.smartautoclicker.core.common.rootinput.script.PolylineTouchPath
import com.buzbuz.smartautoclicker.core.common.rootinput.script.TouchOp
import com.buzbuz.smartautoclicker.core.common.rootinput.script.TouchPoint
import com.buzbuz.smartautoclicker.core.common.rootinput.script.minimumJerk
import com.buzbuz.smartautoclicker.core.common.rootinput.script.toDaemonScript

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Checks that the generated event stream keeps the shape measured on a real user,
 * see [HumanTouchProfile.EMULATOR_MOUSE].
 */
class HumanTouchScripterTests {

    private val profile = HumanTouchProfile.EMULATOR_MOUSE

    private fun scripter(seed: Int = 42): HumanTouchScripter =
        HumanTouchScripter(profile, Random(seed))

    @Test
    fun tap_pressesThenReleases() {
        val operations = scripter().tap(x = 480, y = 270)

        assertTrue("First operation must be a press", operations.first() is TouchOp.Down)
        assertTrue("Last operation must be a release", operations.last() is TouchOp.Up)
        assertEquals("A tap uses a single slot", setOf(0), operations.map(TouchOp::slot).toSet())
    }

    @Test
    fun tap_holdDurationStaysWithinMeasuredBounds() {
        val scripter = scripter()

        repeat(TRIALS) {
            val operations = scripter.tap(x = 480, y = 270)
            val holdUs = operations.last().atUs - operations.first().atUs

            assertTrue(
                "Hold of ${holdUs}us is outside the measured 57ms..104ms",
                holdUs in profile.holdUs,
            )
        }
    }

    @Test
    fun tap_holdDurationIsCenteredOnTheMeasuredMedian() {
        val scripter = scripter()

        val holds = (0 until TRIALS).map { scripter.tap(x = 480, y = 270).holdUs() }.sorted()
        val median = holds[holds.size / 2]

        assertTrue(
            "Median hold of ${median}us drifted away from the measured 80ms",
            abs(median - profile.holdMedianUs) < profile.holdMedianUs / 10,
        )
        assertTrue("Holds must not all be identical", holds.first() != holds.last())
    }

    /**
     * The point of the profile: successive taps on the same target must land in a
     * slowly drifting cluster. Independent noise, uniform or not, would show no
     * correlation between one tap and the next.
     */
    @Test
    fun tap_positionsDriftInsteadOfBeingRedrawnEveryTime() {
        val scripter = scripter()
        val targetX = 480

        val offsets = (0 until TRIALS).map { index ->
            val press = scripter.tap(x = targetX, y = 270).first() as TouchOp.Down
            (press.x - targetX).toDouble().also { assertTrue("Tap $index drifted too far", abs(it) < 25) }
        }

        val mean = offsets.average()
        val variance = offsets.sumOf { (it - mean) * (it - mean) } / offsets.size
        val covariance = offsets.zipWithNext().sumOf { (a, b) -> (a - mean) * (b - mean) } / (offsets.size - 1)
        val autocorrelation = covariance / variance

        assertTrue("Positions are not drifting, autocorrelation is $autocorrelation", autocorrelation > 0.5)
        assertTrue("Cluster is too tight to be a hand, deviation is ${sqrt(variance)}", sqrt(variance) > 1.5)
    }

    @Test
    fun swipe_keepsTheRequestedTotalDuration() {
        val operations = scripter().swipe(horizontalPath(), durationUs = 1_000_000L)

        assertEquals(0L, operations.first().atUs)
        assertEquals(1_000_000L, operations.last().atUs)
    }

    @Test
    fun swipe_waitsBeforeMovingAndDwellsBeforeReleasing() {
        val operations = scripter().swipe(horizontalPath(), durationUs = 2_000_000L)

        val firstMove = operations.first { it is TouchOp.Move }
        val lastMove = operations.last { it is TouchOp.Move }
        val release = operations.last()

        assertTrue(
            "Movement started ${firstMove.atUs}us after the press, too soon to be a hand",
            firstMove.atUs >= profile.pressToMoveUs.first,
        )
        assertTrue(
            "Released ${release.atUs - lastMove.atUs}us after the last move, a hand pauses first",
            release.atUs - lastMove.atUs >= profile.releaseDwellUs.first,
        )
    }

    @Test
    fun swipe_sampleIntervalsMatchTheMeasuredCadence() {
        val moves = scripter().swipe(horizontalPath(), durationUs = 2_000_000L)
            .filterIsInstance<TouchOp.Move>()

        val intervals = moves.zipWithNext { previous, next -> next.atUs - previous.atUs }
        val maxIntervalUs = profile.moveIntervalUs.last + profile.moveHiccupUs

        // Samples that would repeat the previous position are dropped, exactly as
        // the driver drops unchanged axes, so the slow ends of the stroke are
        // sparser than the cadence. The cadence still rules everything else.
        assertTrue(
            "Samples must never be closer than the measured cadence",
            intervals.all { it >= profile.moveIntervalUs.first },
        )
        assertTrue(
            "Median interval of ${intervals.sorted()[intervals.size / 2]}us is outside the measured cadence",
            intervals.sorted()[intervals.size / 2] <= maxIntervalUs,
        )
    }

    /** Measured steps ramp up then down (5, 8, 9, 9, 9, 8, 9, 9, 9, 4, 4 px). */
    @Test
    fun swipe_acceleratesThenDecelerates() {
        val moves = scripter().swipe(horizontalPath(), durationUs = 2_000_000L)
            .filterIsInstance<TouchOp.Move>()

        val steps = moves.zipWithNext { previous, next -> abs(next.x - previous.x) }
        val middleStep = steps[steps.size / 2]

        assertTrue("Movement should start slowly", steps.first() < middleStep)
        assertTrue("Movement should end slowly", steps.last() < middleStep)
    }

    @Test
    fun minimumJerk_isBoundedAndSymmetric() {
        assertEquals(0f, minimumJerk(0f), 1e-6f)
        assertEquals(1f, minimumJerk(1f), 1e-6f)
        assertEquals(0.5f, minimumJerk(0.5f), 1e-6f)
    }

    @Test
    fun script_isSerializedWithDelaysBetweenOperations() {
        val operations = listOf(
            TouchOp.Down(atUs = 0, slot = 0, x = 10, y = 20),
            TouchOp.Move(atUs = 8_000, slot = 0, x = 12, y = 22),
            TouchOp.Up(atUs = 80_000, slot = 0),
        )

        assertEquals(
            listOf("b", "d 0 0 10 20 -1", "m 8000 0 12 22", "u 72000 0", "s"),
            operations.toDaemonScript(),
        )
    }

    /**
     * A plain tap must carry no pressure at all, and the first contact of a multi
     * touch gesture must carry it: that is what the reference streams show.
     */
    @Test
    fun script_carriesPressureOnlyWhereTheReferenceStreamDoes() {
        val scripter = scripter()

        val tap = scripter.tap(x = 100, y = 100).first() as TouchOp.Down
        assertEquals(NO_PRESSURE, tap.pressure)

        val firstContact = scripter
            .tap(x = 100, y = 100, slot = 0, pressure = profile.multiTouchPressure)
            .first() as TouchOp.Down
        assertEquals(profile.multiTouchPressure, firstContact.pressure)
    }

    @Test
    fun multiTouch_pressesContactsOneAfterTheOther() {
        val scripter = scripter()

        val offsets = scripter.contactStartOffsetsUs(4)

        assertEquals("The first contact must not be delayed", 0L, offsets.first())
        offsets.zipWithNext { previous, next ->
            val staggerUs = next - previous
            assertTrue(
                "Contacts pressed ${staggerUs}us apart, outside the measured stagger",
                staggerUs in profile.contactPressStaggerUs,
            )
        }
    }

    @Test
    fun multiTouch_samplesSlowerThanAMouseDrag() {
        val moves = scripter()
            .swipe(horizontalPath(), durationUs = 2_000_000L, multiTouch = true)
            .filterIsInstance<TouchOp.Move>()

        val intervals = moves.zipWithNext { previous, next -> next.atUs - previous.atUs }

        assertTrue(
            "Multi contact samples must never be closer than the measured cadence",
            intervals.all { it >= profile.multiTouchMoveIntervalUs.first },
        )
        assertTrue(
            "Multi contact cadence must be slower than the mouse drag one",
            profile.multiTouchMoveIntervalUs.first > profile.moveIntervalUs.last,
        )
    }

    @Test
    fun script_interleavesConcurrentStrokesByTime() {
        val scripter = scripter()
        val operations = scripter.tap(x = 100, y = 100, slot = 0, startAtUs = 0L) +
                scripter.tap(x = 300, y = 300, slot = 1, startAtUs = 0L)

        val script = operations.toDaemonScript()
        val presses = script.filter { it.startsWith("d ") }

        assertEquals("Both contacts must be pressed", 2, presses.size)
        assertTrue("Both contacts must go down at once", presses.all { it.split(' ')[1] == "0" })
        assertEquals(
            "Each stroke must own its slot",
            listOf("0", "1"),
            presses.map { it.split(' ')[2] }.sorted(),
        )
    }

    private fun List<TouchOp>.holdUs(): Long = last().atUs - first().atUs

    private fun horizontalPath(): PolylineTouchPath =
        PolylineTouchPath(listOf(TouchPoint(100, 300), TouchPoint(800, 300)))
}

private const val TRIALS = 300
