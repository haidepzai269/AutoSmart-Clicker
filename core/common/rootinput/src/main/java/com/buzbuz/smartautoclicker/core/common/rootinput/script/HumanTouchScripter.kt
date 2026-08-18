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
package com.buzbuz.smartautoclicker.core.common.rootinput.script

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Turns a requested tap or stroke into the timeline of events a human hand would
 * have produced, following [profile].
 *
 * Holds no Android type on purpose: everything here is deterministic given a
 * seeded [Random], which is what makes the shape of the generated stream testable.
 */
internal class HumanTouchScripter(
    private val profile: HumanTouchProfile,
    private val random: Random,
) {

    /**
     * Current offset of the hand from the requested position. Carried between
     * strokes and only partially renewed, so successive taps on the same target
     * land close to each other instead of being redrawn uniformly around it.
     */
    private var driftX: Double = 0.0
    private var driftY: Double = 0.0

    /**
     * Delay to apply to the press of each contact of a [contactCount] gesture, the
     * first one starting on time and every next one trailing the previous.
     *
     * Returned as a whole sequence rather than one value at a time: drawing them
     * independently would let a later contact be pressed before an earlier one.
     */
    fun contactStartOffsetsUs(contactCount: Int): List<Long> {
        var offsetUs = 0L

        return List(contactCount) { index ->
            if (index == 0) 0L
            else {
                offsetUs += random.nextLongIn(profile.contactPressStaggerUs)
                offsetUs
            }
        }
    }

    fun tap(
        x: Int,
        y: Int,
        slot: Int = 0,
        startAtUs: Long = 0L,
        requestedHoldUs: Long = 0L,
        pressure: Int = NO_PRESSURE,
    ): List<TouchOp> {
        val position = nextHandPosition()
        val pressX = x + position.x
        val pressY = y + position.y

        val holdUs =
            if (requestedHoldUs > profile.holdUs.last) requestedHoldUs.withSmallVariation()
            else nextHoldUs()

        val ops = ArrayList<TouchOp>()
        ops.add(TouchOp.Down(startAtUs, slot, pressX, pressY, pressure))
        ops.addAll(tremorDuring(startAtUs, holdUs, slot, pressX, pressY))
        ops.add(TouchOp.Up(startAtUs + holdUs, slot))

        return ops
    }

    fun swipe(
        path: TouchPath,
        durationUs: Long,
        slot: Int = 0,
        startAtUs: Long = 0L,
        pressure: Int = NO_PRESSURE,
        multiTouch: Boolean = false,
    ): List<TouchOp> {
        val hand = nextHandPosition()
        val intervalUs = if (multiTouch) profile.multiTouchMoveIntervalUs else profile.moveIntervalUs
        val minMotionUs = intervalUs.last * 3

        var pressToMoveUs = random.nextLongIn(profile.pressToMoveUs)
        var dwellUs = random.nextLongIn(profile.releaseDwellUs)

        // Keep the total equal to the requested duration: the pause before moving
        // and the dwell before releasing are compressed rather than appended.
        val overflow = pressToMoveUs + dwellUs + minMotionUs - durationUs
        if (overflow > 0) {
            val budgetUs = (durationUs - minMotionUs).coerceAtLeast(0)
            val requestedUs = pressToMoveUs + dwellUs
            pressToMoveUs = budgetUs * pressToMoveUs / requestedUs
            dwellUs = budgetUs - pressToMoveUs
        }
        val motionUs = (durationUs - pressToMoveUs - dwellUs).coerceAtLeast(1L)

        val ops = ArrayList<TouchOp>()
        var last = path.pointAt(0f).translatedBy(hand)
        ops.add(TouchOp.Down(startAtUs, slot, last.x, last.y, pressure))

        var elapsedUs = 0L
        while (elapsedUs < motionUs) {
            elapsedUs += nextMoveIntervalUs(intervalUs)
            if (elapsedUs > motionUs) elapsedUs = motionUs

            val point = path.pointAt(minimumJerk(elapsedUs.toFloat() / motionUs)).translatedBy(hand)
            if (point != last) {
                ops.add(TouchOp.Move(startAtUs + pressToMoveUs + elapsedUs, slot, point.x, point.y))
                last = point
            }
        }

        val target = path.pointAt(1f).translatedBy(hand)
        if (target != last) {
            ops.add(TouchOp.Move(startAtUs + pressToMoveUs + motionUs, slot, target.x, target.y))
        }

        ops.add(TouchOp.Up(startAtUs + durationUs, slot))
        return ops
    }

    /**
     * Press and stay down. Unlike [tap] and [swipe] this schedules no release: the
     * contact is meant to outlive the script that opened it, and only [holdRelease]
     * lifts it.
     */
    fun holdPress(x: Int, y: Int, slot: Int, startAtUs: Long = 0L, pressure: Int = NO_PRESSURE): TouchOp.Down {
        val hand = nextHandPosition()
        return TouchOp.Down(startAtUs, slot, x + hand.x, y + hand.y, pressure)
    }

    /**
     * Move a contact that is already down from [from] to [to].
     *
     * Interpolated rather than emitted as a single jump: a contact that travels a
     * long distance between two consecutive samples has a velocity no finger
     * reaches, and engines that sanity check their input discard it outright.
     */
    fun holdTravel(
        from: TouchPoint,
        to: TouchPoint,
        slot: Int,
        startAtUs: Long = 0L,
        durationUs: Long = random.nextLongIn(profile.holdTravelUs),
    ): List<TouchOp> {
        val motionUs = durationUs.coerceAtLeast(1L)
        val path = PolylineTouchPath(listOf(from, to))
        val ops = ArrayList<TouchOp>()

        var last = from
        var elapsedUs = 0L
        while (elapsedUs < motionUs) {
            elapsedUs = (elapsedUs + nextMoveIntervalUs(profile.moveIntervalUs)).coerceAtMost(motionUs)

            val point = path.pointAt(minimumJerk(elapsedUs.toFloat() / motionUs))
            if (point != last) {
                ops.add(TouchOp.Move(startAtUs + elapsedUs, slot, point.x, point.y))
                last = point
            }
        }

        if (last != to) ops.add(TouchOp.Move(startAtUs + motionUs, slot, to.x, to.y))
        return ops
    }

    /**
     * The sample that keeps a held contact alive, placed exactly on the anchor.
     *
     * It used to carry one or two pixels of wobble, on the reasoning that a perfectly motionless contact is not
     * something a hand produces. True of a hand, and beside the point here: on this emulator the person on the other
     * end is holding a *mouse button*, and a mouse held still emits no motion whatsoever. The wobble was therefore
     * modelling finger tremor on a device that has no finger, and it was doing so in the most recognisable way
     * available -- an ACTION_MOVE every few hundred milliseconds whose displacement came from exactly eight possible
     * vectors around a fixed centre, never zero, never larger, forever.
     *
     * With the coordinates unchanged the daemon emits a BTN_TOUCH repeat and a SYN_REPORT; the kernel drops a key
     * event that changes nothing and drops a SYN that reports nothing, so no application sees anything at all. The
     * contact stays down, the daemon's silence watchdog stays fed, and the game sees a finger that does not move --
     * which is exactly what it would see from the person this is imitating.
     *
     * One sample per call rather than a timeline covering the next few seconds: the daemon sleeps through a timeline
     * inside the request carrying it, while the caller waits on a pipe read that neither interruption nor
     * cancellation can break -- so a script worth seconds is seconds nobody can stop the scenario in.
     */
    fun holdKeepAlive(at: TouchPoint, slot: Int): TouchOp.Move =
        TouchOp.Move(
            atUs = 0L,
            slot = slot,
            x = at.x,
            y = at.y,
        )

    /**
     * How long to wait before the next [holdKeepAlive].
     *
     * Only has to stay under the daemon's silence watchdog; it produces nothing observable, so its distribution is
     * not something anyone outside this process can sample.
     */
    fun nextHoldKeepAliveDelayUs(): Long = random.nextLongIn(profile.holdKeepAliveIntervalUs)

    /**
     * Release a held contact after the dwell the reference stream shows: a hand that
     * lifts the instant it stops moving is the tell of something that knew in advance
     * where it was going.
     */
    fun holdRelease(slot: Int, startAtUs: Long = 0L): TouchOp.Up =
        TouchOp.Up(startAtUs + random.nextLongIn(profile.releaseDwellUs), slot)

    /**
     * Hand tremor happening while the finger is already down. The reference stream
     * shows it on a minority of taps only: a stream where every single tap carries
     * noise is as recognizable as one where none of them does.
     */
    private fun tremorDuring(startAtUs: Long, holdUs: Long, slot: Int, x: Int, y: Int): List<TouchOp> {
        if (random.nextDouble() >= profile.tapTremorChance) return emptyList()

        val sampleCount = random.nextIntIn(profile.tapTremorSamples)
        val ops = ArrayList<TouchOp>(sampleCount)

        var currentX = x
        var currentY = y
        for (index in 1..sampleCount) {
            currentX += random.nextSignedIntIn(profile.tapTremorAmplitudePx)
            currentY += random.nextSignedIntIn(profile.tapTremorAmplitudePx)

            val atUs = startAtUs + holdUs * index / (sampleCount + 1)
            ops.add(TouchOp.Move(atUs, slot, currentX, currentY))
        }

        return ops
    }

    private fun nextHoldUs(): Long =
        random.nextSkewedLong(profile.holdMedianUs, profile.holdUs)

    private fun nextMoveIntervalUs(range: LongRange): Long {
        val intervalUs = random.nextLongIn(range)
        return if (random.nextDouble() < profile.moveHiccupChance) intervalUs + profile.moveHiccupUs
        else intervalUs
    }

    /** Advance the drift by one step and return the current hand offset. */
    private fun nextHandPosition(): TouchPoint {
        driftX = driftX * profile.positionDriftRetention + random.nextGaussian() * profile.positionSigmaPx
        driftY = driftY * profile.positionDriftRetention + random.nextGaussian() * profile.positionSigmaPx
        return TouchPoint(driftX.roundToInt(), driftY.roundToInt())
    }

    private fun Long.withSmallVariation(): Long =
        (this + random.nextGaussian() * this * DURATION_VARIATION).roundToLong().coerceAtLeast(1_000L)

    private fun TouchPoint.translatedBy(offset: TouchPoint): TouchPoint =
        TouchPoint(x + offset.x, y + offset.y)
}

/** Position of a minimum jerk movement at [progress], the reach profile of a human limb. */
internal fun minimumJerk(progress: Float): Float {
    val t = progress.coerceIn(0f, 1f)
    return t * t * t * (10f - 15f * t + 6f * t * t)
}

private fun Random.nextLongIn(range: LongRange): Long =
    if (range.first >= range.last) range.first else nextLong(range.first, range.last + 1)

private fun Random.nextIntIn(range: IntRange): Int =
    if (range.first >= range.last) range.first else nextInt(range.first, range.last + 1)

/** Amplitude taken from [range], sign drawn separately, for symmetric noise. */
private fun Random.nextSignedIntIn(range: IntRange): Int =
    nextIntIn(range) * (if (nextBoolean()) 1 else -1)

private fun Random.nextGaussian(): Double {
    val u1 = nextDouble().coerceAtLeast(MIN_UNIFORM)
    val u2 = nextDouble()
    return sqrt(-2.0 * ln(u1)) * cos(2.0 * Math.PI * u2)
}

/**
 * Long drawn around [medianUs] with a right leaning tail, then folded into
 * [range]. Human reaction times are log normal: a uniform draw between two bounds
 * produces a flat histogram no hand ever produced.
 */
private fun Random.nextSkewedLong(medianUs: Long, range: LongRange): Long {
    val spread = (range.last - range.first).coerceAtLeast(1L)
    val sigma = ln(1.0 + spread.toDouble() / medianUs) * LOG_NORMAL_SIGMA_RATIO
    val drawn = medianUs * Math.exp(nextGaussian() * sigma)

    // Fold rather than clamp, so the bounds do not accumulate probability mass.
    val folded = range.first + abs(drawn.roundToLong() - range.first) % (spread * 2)
    return if (folded <= range.last) folded else range.last - (folded - range.last).coerceAtMost(spread)
}

private const val DURATION_VARIATION = 0.04
private const val LOG_NORMAL_SIGMA_RATIO = 0.45
private const val MIN_UNIFORM = 1e-12
