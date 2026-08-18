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

import com.buzbuz.smartautoclicker.core.base.identifier.Identifier
import com.buzbuz.smartautoclicker.core.domain.model.AND
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP
import com.buzbuz.smartautoclicker.core.processing.data.processor.RandomGroupGate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlin.random.Random

/**
 * The rules a set of alternatives has to follow.
 *
 * Every one of them fails silently: a gate that lets both through double taps, a gate that lets neither through does
 * nothing at all and reads exactly like conditions that stopped matching, and a gate that redraws too eagerly answers
 * the same screen twice with two different plays. None of that shows up anywhere but here.
 */
class RandomGroupGateTests {

    private fun event(id: Long, group: Int): ImageEvent =
        ImageEvent(
            id = Identifier(databaseId = id),
            scenarioId = Identifier(databaseId = 1L),
            name = "event$id",
            conditionOperator = AND,
            priority = id.toInt(),
            keepDetecting = false,
            randomGroup = group,
        )

    private fun gate(
        vararg events: ImageEvent,
        seed: Int = 1,
        enabled: Set<Long>? = null,
    ): RandomGroupGate =
        RandomGroupGate(
            imageEvents = events.toList(),
            isEventEnabled = { id -> enabled?.contains(id) ?: true },
            random = Random(seed),
        )

    /** An ungrouped event must behave exactly as before: its conditions alone decide. */
    @Test
    fun ungroupedEvents_areUntouched() {
        val gate = gate(event(1, NO_RANDOM_GROUP), event(2, NO_RANDOM_GROUP))
        gate.onPassStarted()

        assertTrue(gate.canAct(NO_RANDOM_GROUP, eventId = 1, fulfilled = true))
        assertFalse(gate.canAct(NO_RANDOM_GROUP, eventId = 2, fulfilled = false))
    }

    @Test
    fun noGroupedEvent_leavesTheGateEmpty() {
        assertTrue(gate(event(1, NO_RANDOM_GROUP)).isEmpty())
        assertFalse(gate(event(1, 1)).isEmpty())
    }

    /** The whole point: two alternatives, one answer. Never both, and never neither. */
    @Test
    fun withBothAlternativesOnScreen_exactlyOneActs() {
        repeat(SEEDS) { seed ->
            val gate = gate(event(1, 1), event(2, 1), seed = seed)
            gate.onPassStarted()

            val acted = listOf(1L, 2L).count { id -> gate.canAct(groupId = 1, eventId = id, fulfilled = true) }

            assertEquals("Seed $seed let $acted alternatives act", 1, acted)
        }
    }

    /** Over many appearances the coin has to be a coin, not a preference for whoever comes first in the list. */
    @Test
    fun overManyAppearances_bothAlternativesAreChosen() {
        val gate = gate(event(1, 1), event(2, 1), seed = 42)
        var firstWins = 0

        repeat(DRAWS) {
            gate.onPassStarted()
            if (gate.canAct(groupId = 1, eventId = 1, fulfilled = true)) firstWins++
            gate.canAct(groupId = 1, eventId = 2, fulfilled = true)
            // No member fulfilled next pass: the situation ends, so the next one is a new decision.
            gate.onPassCompleted()
            gate.onPassStarted()
            gate.onPassCompleted()
        }

        assertTrue("First alternative won $firstWins/$DRAWS times", firstWins in (DRAWS / 4)..(DRAWS * 3 / 4))
    }

    /**
     * An alternative whose own conditions are not on screen must not be handed the situation.
     *
     * This is the shape the feature was asked for: two events answering the same screen, one of them with an extra
     * condition telling it apart. Drawing the one that cannot see its cue would leave the screen unanswered.
     */
    @Test
    fun anAlternativeThatIsNotOnScreen_isNeverChosen() {
        repeat(SEEDS) { seed ->
            val gate = gate(event(1, 1), event(2, 1), seed = seed)
            gate.onPassStarted()

            assertFalse(gate.canAct(groupId = 1, eventId = 1, fulfilled = false))
            assertTrue(
                "Seed $seed handed the situation to an event that was not on screen",
                gate.canAct(groupId = 1, eventId = 2, fulfilled = true),
            )
        }
    }

    /** A disabled event is not an alternative: nothing will ever evaluate it, so drawing it silences the group. */
    @Test
    fun aDisabledAlternative_isNeverChosen() {
        repeat(SEEDS) { seed ->
            val gate = gate(event(1, 1), event(2, 1), seed = seed, enabled = setOf(2L))
            gate.onPassStarted()

            assertTrue(
                "Seed $seed drew a disabled alternative",
                gate.canAct(groupId = 1, eventId = 2, fulfilled = true),
            )
        }
    }

    /**
     * The decision is per appearance, not per frame.
     *
     * A pass costs a few hundred milliseconds and a penalty screen lasts many of them. Redrawing on each one is not a
     * player choosing between two plays, it is two players fighting over the controls -- and the loser of the first
     * draw firing on the second pass is the double tap this whole thing exists to prevent.
     */
    @Test
    fun whileTheSituationLasts_theSameAlternativeKeepsAnswering() {
        val gate = gate(event(1, 1), event(2, 1), seed = 3)

        gate.onPassStarted()
        val chosen = if (gate.canAct(groupId = 1, eventId = 1, fulfilled = true)) 1L else 2L
        gate.canAct(groupId = 1, eventId = 2, fulfilled = true)
        gate.onPassCompleted()

        repeat(20) { pass ->
            gate.onPassStarted()
            val actedNow = listOf(1L, 2L).filter { id -> gate.canAct(groupId = 1, eventId = id, fulfilled = true) }
            gate.onPassCompleted()

            assertEquals("Pass $pass switched alternatives mid situation", listOf(chosen), actedNow)
        }
    }

    /** And once it is over, the next one is decided again rather than inherited. */
    @Test
    fun onceTheSituationIsOver_theChoiceIsForgotten() {
        val gate = gate(event(1, 1), event(2, 1))

        gate.onPassStarted()
        gate.canAct(groupId = 1, eventId = 1, fulfilled = true)
        gate.canAct(groupId = 1, eventId = 2, fulfilled = true)
        gate.onPassCompleted()

        // Nothing on screen for a whole pass.
        gate.onPassStarted()
        gate.canAct(groupId = 1, eventId = 1, fulfilled = false)
        gate.canAct(groupId = 1, eventId = 2, fulfilled = false)
        gate.onPassCompleted()

        // Only the second one is on screen now, and it must be free to answer rather than still be the loser.
        gate.onPassStarted()
        assertTrue(gate.canAct(groupId = 1, eventId = 2, fulfilled = true))
    }

    /** Two groups on screen at once each get their own answer. */
    @Test
    fun groupsDoNotShareADecision() {
        val gate = gate(event(1, 1), event(2, 1), event(3, 2), event(4, 2))
        gate.onPassStarted()

        val groupOne = listOf(1L, 2L).count { id -> gate.canAct(groupId = 1, eventId = id, fulfilled = true) }
        val groupTwo = listOf(3L, 4L).count { id -> gate.canAct(groupId = 2, eventId = id, fulfilled = true) }

        assertEquals(1, groupOne)
        assertEquals(1, groupTwo)
    }

    /** A group with a single member is not a lottery: it always acts. */
    @Test
    fun aGroupOfOne_alwaysActs() {
        val gate = gate(event(1, 1))

        repeat(10) {
            gate.onPassStarted()
            assertTrue(gate.canAct(groupId = 1, eventId = 1, fulfilled = true))
            gate.onPassCompleted()
        }
    }

    @Test
    fun reset_forgetsEveryChoice() {
        val gate = gate(event(1, 1), event(2, 1), seed = 3)

        gate.onPassStarted()
        val chosen = if (gate.canAct(groupId = 1, eventId = 1, fulfilled = true)) 1L else 2L
        gate.onPassCompleted()

        gate.reset()

        // The loser of the previous scenario must be free to win the first draw of the next one.
        var loserEverWon = false
        repeat(SEEDS) {
            gate.onPassStarted()
            val other = if (chosen == 1L) 2L else 1L
            if (gate.canAct(groupId = 1, eventId = other, fulfilled = true)) loserEverWon = true
            gate.onPassCompleted()
            gate.onPassStarted()
            gate.onPassCompleted()
        }

        assertTrue("A choice survived the end of the scenario", loserEverWon)
    }

    private companion object {
        private const val SEEDS = 50
        private const val DRAWS = 200
    }
}
