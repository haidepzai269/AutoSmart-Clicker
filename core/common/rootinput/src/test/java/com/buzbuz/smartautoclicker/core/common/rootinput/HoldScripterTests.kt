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
import com.buzbuz.smartautoclicker.core.common.rootinput.script.TouchOp
import com.buzbuz.smartautoclicker.core.common.rootinput.script.TouchPoint
import com.buzbuz.smartautoclicker.core.common.rootinput.script.toDaemonScript

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlin.math.abs
import kotlin.random.Random

/**
 * A held contact outlives the script that opened it, so the usual guarantee that
 * every press has a matching release inside the same batch does not apply here.
 */
class HoldScripterTests {

    private val profile = HumanTouchProfile.EMULATOR_MOUSE

    private fun scripter(seed: Int = 7): HumanTouchScripter =
        HumanTouchScripter(profile, Random(seed))

    /**
     * The rule that replaced the wobble, and the reason it is a rule rather than a value.
     *
     * The keep alive used to carry one or two pixels of movement, so that a held contact would not be perfectly
     * still. That is right for a finger and wrong here: the person being imitated is holding a mouse button, and a
     * mouse held still produces no motion at all. The wobble was the more recognisable of the two -- a move every
     * few hundred milliseconds, displaced by one of exactly eight vectors around a fixed centre, forever.
     */
    @Test
    fun keepAlive_doesNotMoveTheContact() {
        val scripter = scripter()
        val anchor = TouchPoint(480, 270)

        repeat(KEEP_ALIVE_SAMPLES) {
            val sample = scripter.holdKeepAlive(anchor, slot = 10)

            assertEquals("The keep alive moved the contact", anchor.x, sample.x)
            assertEquals("The keep alive moved the contact", anchor.y, sample.y)
        }
    }

    /** Feeding its own output back in must stay just as still: no drift can accumulate out of nothing. */
    @Test
    fun keepAlive_chainedOnItself_neverDrifts() {
        val scripter = scripter()
        val start = TouchPoint(480, 270)
        var current = start

        repeat(KEEP_ALIVE_SAMPLES) {
            val sample = scripter.holdKeepAlive(current, slot = 10)
            current = TouchPoint(sample.x, sample.y)
        }

        assertEquals(start.x, current.x)
        assertEquals(start.y, current.y)
    }

    @Test
    fun press_neverSchedulesARelease() {
        val press = scripter().holdPress(x = 480, y = 270, slot = 0)

        val script = listOf<TouchOp>(press).toDaemonScript()
        assertTrue(script.none { line -> line.startsWith("u") })
    }

    @Test
    fun press_landsNearTheRequestedPoint() {
        val press = scripter().holdPress(x = 480, y = 270, slot = 0)

        // The hand offset is noise around the target, not a relocation of it.
        assertTrue(abs(press.x - 480) <= MAX_HAND_OFFSET_PX)
        assertTrue(abs(press.y - 270) <= MAX_HAND_OFFSET_PX)
    }

    @Test
    fun travel_reachesTheTarget() {
        val moves = scripter().holdTravel(TouchPoint(100, 100), TouchPoint(300, 200), slot = 0)

        val last = moves.last() as TouchOp.Move
        assertEquals(300, last.x)
        assertEquals(200, last.y)
    }

    @Test
    fun travel_isInterpolatedRatherThanJumped() {
        val moves = scripter().holdTravel(TouchPoint(100, 100), TouchPoint(300, 200), slot = 0)

        // A single move to the target would be a velocity no finger reaches.
        assertTrue("expected several samples, got ${moves.size}", moves.size > 3)
    }

    @Test
    fun travel_neverStepsBackwards() {
        val moves = scripter().holdTravel(TouchPoint(0, 0), TouchPoint(400, 0), slot = 0)

        var previousX = 0
        moves.forEach { operation ->
            val x = (operation as TouchOp.Move).x
            assertTrue("x went from $previousX back to $x", x >= previousX)
            previousX = x
        }
    }

    @Test
    fun travel_easesInAndOut() {
        val moves = scripter().holdTravel(TouchPoint(0, 0), TouchPoint(600, 0), slot = 0)
            .map { operation -> operation as TouchOp.Move }
        assertTrue("only ${moves.size} samples, too few to judge a velocity profile", moves.size >= 4)

        // Velocity, not pixel delta: the sampling interval jitters and the profile
        // drops a late sample now and then, so a raw delta describes the clock as
        // much as the motion, and the widest step is not always the fastest one.
        val velocities = moves.zipWithNext { from, to ->
            (to.x - from.x).toDouble() / (to.atUs - from.atUs)
        }

        // Minimum jerk peaks halfway: a hand accelerates and decelerates, it does
        // not leave at full speed nor arrive at it.
        val fastest = velocities.indexOf(velocities.max())
        assertTrue(
            "peak velocity at sample $fastest of ${velocities.lastIndex}, expected an interior one",
            fastest in 1 until velocities.lastIndex,
        )
    }

    @Test
    fun travel_staysWithinTheProfileDuration() {
        val moves = scripter().holdTravel(TouchPoint(0, 0), TouchPoint(600, 0), slot = 0)

        assertTrue(moves.last().atUs <= profile.holdTravelUs.last)
    }

    @Test
    fun keepAlive_isImmediate() {
        // The caller paces the samples; a delay inside the script would be time the
        // daemon spends asleep in a request nobody can cancel.
        assertEquals(0L, scripter().holdKeepAlive(TouchPoint(480, 270), slot = 0).atUs)
    }

    @Test
    fun keepAlive_delayStaysWithinTheProfile() {
        val scripter = scripter()

        repeat(20) {
            val delayUs = scripter.nextHoldKeepAliveDelayUs()
            assertTrue("$delayUs out of range", delayUs in profile.holdKeepAliveIntervalUs)
        }
    }

    @Test
    fun release_dwellsBeforeLifting() {
        val release = scripter().holdRelease(slot = 0)

        // Lifting the instant the lane decides to stop is the tell of something that
        // knew in advance where it was going.
        assertTrue(release.atUs >= profile.releaseDwellUs.first)
        assertTrue(release.atUs <= profile.releaseDwellUs.last)
    }

    @Test
    fun script_omitsPressureWhenNoneIsAsked() {
        val press = scripter().holdPress(x = 480, y = 270, slot = 0)
        val down = listOf<TouchOp>(press).toDaemonScript().single { line -> line.startsWith("d") }

        assertTrue("expected the no-pressure marker in \"$down\"", down.trim().endsWith("-1"))
    }

    @Test
    fun script_carriesTheRequestedPressure() {
        val press = scripter().holdPress(x = 480, y = 270, slot = 0, pressure = 2)
        val down = listOf<TouchOp>(press).toDaemonScript().single { line -> line.startsWith("d") }

        // Measured on the device: without a pressure the input reader tracks the
        // contact with isHovering=true and no application ever receives it.
        assertTrue("expected pressure 2 in \"$down\"", down.trim().endsWith(" 2"))
    }
}

private const val MAX_HAND_OFFSET_PX = 20

/** Roughly a quarter of an hour of keep alive at the profile's interval. */
private const val KEEP_ALIVE_SAMPLES = 2_000
private const val MAX_JITTER_DRIFT_PX = 60
