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
package com.buzbuz.smartautoclicker.core.common.actions.utils

import com.buzbuz.smartautoclicker.core.common.actions.gesture.getActualStrokeDuration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlin.math.sqrt
import kotlin.random.Random

/** Tests for the jitter applied to the durations of the actions when a scenario randomizes them. */
class RandomizerConfigTests {

    @Test
    fun offset_scalesWithTheDuration() {
        assertEquals(15L, randomizationDurationOffsetMs(100L))
        assertEquals(75L, randomizationDurationOffsetMs(500L))
        assertEquals(150L, randomizationDurationOffsetMs(1_000L))
    }

    @Test
    fun offset_shortDurationsKeepTheFloor() {
        // 15% of 10ms rounds to 2ms, which the floor lifts back to the offset used before the ratio.
        assertEquals(RANDOMIZATION_DURATION_MIN_OFFSET_MS, randomizationDurationOffsetMs(10L))
        assertEquals(RANDOMIZATION_DURATION_MIN_OFFSET_MS, randomizationDurationOffsetMs(0L))
    }

    @Test
    fun offset_longDurationsHitTheCeiling() {
        assertEquals(RANDOMIZATION_DURATION_MAX_OFFSET_MS, randomizationDurationOffsetMs(60_000L))
    }

    @Test
    fun getPauseDurationMs_withoutRandomIsUnchanged() {
        assertEquals(1_000L, 1_000L.getPauseDurationMs(null))
    }

    @Test
    fun getPauseDurationMs_staysWithinTheOffset() {
        val random = Random(SEED)
        val offset = randomizationDurationOffsetMs(1_000L)

        repeat(SAMPLE_COUNT) {
            val drawn = 1_000L.getPauseDurationMs(random)
            assertTrue("$drawn is outside 1000 +-$offset", drawn in (1_000L - offset)..(1_000L + offset))
        }
    }

    /** A short pause was already varying by a visible share of itself, and must keep doing so. */
    @Test
    fun getPauseDurationMs_shortPausesKeepTheirPreviousRange() {
        val random = Random(SEED)

        repeat(SAMPLE_COUNT) {
            val drawn = 20L.getPauseDurationMs(random)
            assertTrue("$drawn is outside 20 +-5", drawn in 15L..25L)
        }
    }

    /**
     * The regression this ratio exists for: the fixed offset it replaced left a one second pause
     * varying by 0.3% of itself, which is not a variation anything measuring the result can see.
     */
    @Test
    fun getPauseDurationMs_variationStaysVisibleOnLongPauses() {
        val random = Random(SEED)
        val samples = List(SAMPLE_COUNT) { 1_000L.getPauseDurationMs(random).toDouble() }

        assertTrue(
            "Relative deviation of ${samples.relativeDeviation()} is back down to the fixed offset one",
            samples.relativeDeviation() > MINIMUM_RELATIVE_DEVIATION,
        )
    }

    /** The stroke durations are randomized by the same offset, and share the same regression. */
    @Test
    fun getActualStrokeDuration_variationStaysVisibleOnLongStrokes() {
        val random = Random(SEED)
        val samples = List(SAMPLE_COUNT) { getActualStrokeDuration(1_000L, random).toDouble() }

        assertTrue(
            "Relative deviation of ${samples.relativeDeviation()} is back down to the fixed offset one",
            samples.relativeDeviation() > MINIMUM_RELATIVE_DEVIATION,
        )
    }

    @Test
    fun getActualStrokeDuration_withoutRandomIsUnchanged() {
        assertEquals(1_000L, getActualStrokeDuration(1_000L, null))
    }

    @Test
    fun getActualStrokeDuration_staysWithinTheStrokeBounds() {
        val random = Random(SEED)

        repeat(SAMPLE_COUNT) {
            val drawn = getActualStrokeDuration(MAXIMUM_STROKE_DURATION_MS, random)
            assertTrue("$drawn is outside the stroke bounds", drawn in MINIMUM_STROKE_DURATION_MS..MAXIMUM_STROKE_DURATION_MS)
        }
    }

    private fun List<Double>.relativeDeviation(): Double {
        val mean = average()
        return sqrt(sumOf { (it - mean) * (it - mean) } / size) / mean
    }
}

private const val SEED = 42
private const val SAMPLE_COUNT = 2_000

/** Well above the 0.003 the fixed offset produced on a one second value, well below the 0.087 a ratio of 0.15 does. */
private const val MINIMUM_RELATIVE_DEVIATION = 0.05
