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

import com.buzbuz.smartautoclicker.core.processing.data.processor.ReactionGate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlin.random.Random

/**
 * The rules a reaction has to follow, written down because every one of them is invisible when broken.
 *
 * A gate that never holds anything back still injects, still logs, still looks healthy -- it just answers in 40ms.
 * A gate that holds too much silently stops playing. Neither shows up anywhere but here.
 */
class ReactionGateTests {

    private var clockMs: Long = 0L

    private fun gate(seed: Int = 7): ReactionGate =
        ReactionGate(random = Random(seed), nowMs = { clockMs })

    /** Off is the default and must behave exactly as before: answer on the frame the conditions appeared. */
    @Test
    fun withoutHumanReaction_actsImmediately() {
        val gate = gate()

        assertTrue(gate.canAct(eventId = 1, fulfilled = true, humanReaction = false))
    }

    @Test
    fun withHumanReaction_doesNotActOnTheFrameTheConditionsAppear() {
        val gate = gate()

        assertFalse(gate.canAct(eventId = 1, fulfilled = true, humanReaction = true))
    }

    @Test
    fun withHumanReaction_actsOnceTheDelayHasPassed() {
        val gate = gate()
        gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)

        clockMs += LONG_ENOUGH_MS

        assertTrue(gate.canAct(eventId = 1, fulfilled = true, humanReaction = true))
    }

    /** Nothing may answer faster than a person can: the whole point is the floor, not the average. */
    @Test
    fun withHumanReaction_neverActsBeforeTheHumanFloor() {
        repeat(SEEDS) { seed ->
            clockMs = 0L
            val gate = gate(seed)
            gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)

            clockMs += HUMAN_FLOOR_MS - 1
            assertFalse(
                "Answered in under ${HUMAN_FLOOR_MS}ms with seed $seed",
                gate.canAct(eventId = 1, fulfilled = true, humanReaction = true),
            )
        }
    }

    /** A lapse is human; a nap is a bug. */
    @Test
    fun withHumanReaction_alwaysActsWithinTheCeiling() {
        repeat(SEEDS) { seed ->
            clockMs = 0L
            val gate = gate(seed)
            gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)

            clockMs += REACTION_CEILING_MS
            assertTrue(
                "Still waiting after ${REACTION_CEILING_MS}ms with seed $seed",
                gate.canAct(eventId = 1, fulfilled = true, humanReaction = true),
            )
        }
    }

    /** Two events waiting at once must not share a deadline. */
    @Test
    fun eachEventWaitsItsOwnReaction() {
        val gate = gate()
        gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)

        clockMs += LONG_ENOUGH_MS
        gate.canAct(eventId = 2, fulfilled = true, humanReaction = true)

        assertTrue(gate.canAct(eventId = 1, fulfilled = true, humanReaction = true))
        assertFalse("Event 2 inherited event 1's deadline", gate.canAct(eventId = 2, fulfilled = true, humanReaction = true))
    }

    /**
     * The miss. A condition gone before it was answered is a play the person did not reach in time, and answering it
     * late would be worse than not answering: the thing that was there is not there any more.
     */
    @Test
    fun conditionsGoneBeforeTheDeadline_areNeverAnswered() {
        val gate = gate()
        gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)

        clockMs += 50
        assertFalse(gate.canAct(eventId = 1, fulfilled = false, humanReaction = true))

        clockMs += LONG_ENOUGH_MS
        // Back on screen: this is a new stimulus and it starts a new reaction rather than collecting the old one.
        assertFalse(
            "Answered using a deadline set for an appearance that had already passed",
            gate.canAct(eventId = 1, fulfilled = true, humanReaction = true),
        )
    }

    /**
     * A condition that stays on screen is answered again, but never faster than a person could.
     *
     * The first draft of this test demanded a single answer per appearance, and the gate disagreed with it. The gate
     * is right: an answer is not proof the thing was dealt with. A menu button that was tapped and did not take is
     * still on screen, and a person looking at it taps again after a beat -- never answering twice would leave the
     * scenario stuck in front of it forever.
     *
     * What has to hold is the spacing. Before the gate, an event whose conditions stayed true was re-fired on every
     * single pass, so the interval was the cost of a pass with a variance near zero -- a metronome, and the thing a
     * histogram of tap intervals finds first. Now every repeat pays its own drawn reaction.
     */
    @Test
    fun conditionsStayingOnScreen_areRefiredNoFasterThanAHumanCould() {
        val gate = gate()
        var lastAnswerAtMs: Long? = null
        var answers = 0

        // Stepped at the pass rate the device actually runs at, so this is the situation the metronome came from.
        repeat(400) {
            clockMs += PASS_MS
            if (!gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)) return@repeat

            lastAnswerAtMs?.let { previous ->
                assertTrue(
                    "Re-fired ${clockMs - previous}ms after the previous answer",
                    clockMs - previous >= HUMAN_FLOOR_MS,
                )
            }
            lastAnswerAtMs = clockMs
            answers++
        }

        assertTrue("Never answered at all", answers > 1)
    }

    @Test
    fun reset_forgetsPendingReactions() {
        val gate = gate()
        gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)

        gate.reset()
        clockMs += LONG_ENOUGH_MS

        assertFalse("A reaction survived the end of the scenario", gate.canAct(eventId = 1, fulfilled = true, humanReaction = true))
    }

    /** Turning the switch off mid life must release the event, not strand it behind a deadline nobody will clear. */
    @Test
    fun switchingHumanReactionOff_releasesAWaitingEvent() {
        val gate = gate()
        gate.canAct(eventId = 1, fulfilled = true, humanReaction = true)

        assertTrue(gate.canAct(eventId = 1, fulfilled = true, humanReaction = false))
    }

    private companion object {
        private const val SEEDS = 200
        private const val HUMAN_FLOOR_MS = 190L
        private const val REACTION_CEILING_MS = 900L
        private const val LONG_ENOUGH_MS = 1_000L
        /** What a pass costs on the target device, measured. */
        private const val PASS_MS = 300L
    }
}
