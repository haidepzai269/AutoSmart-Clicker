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
import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP
import com.buzbuz.smartautoclicker.core.domain.model.action.Action
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.Pause
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.processing.data.processor.RandomActionPicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlin.random.Random

/**
 * The rules for picking between interchangeable actions.
 *
 * The failure that matters is the quiet one: keeping both alternatives means the event taps twice, which in a game
 * is a shot followed by a second shot that was never meant to happen, and nothing anywhere says so.
 */
class RandomActionPickerTests {

    private var nextId = 1L

    private fun click(group: Int = NO_RANDOM_GROUP): Click =
        Click(
            id = Identifier(databaseId = nextId++),
            eventId = Identifier(databaseId = 1L),
            name = "click",
            priority = 0,
            positionType = Click.PositionType.USER_SELECTED,
            randomGroup = group,
        )

    private fun swipe(group: Int = NO_RANDOM_GROUP): Swipe =
        Swipe(
            id = Identifier(databaseId = nextId++),
            eventId = Identifier(databaseId = 1L),
            name = "swipe",
            priority = 0,
            randomGroup = group,
        )

    private fun pause(group: Int = NO_RANDOM_GROUP): Pause =
        Pause(
            id = Identifier(databaseId = nextId++),
            eventId = Identifier(databaseId = 1L),
            name = "pause",
            priority = 0,
            pauseDuration = 100L,
            randomGroup = group,
        )

    private fun picker(seed: Int = 1): RandomActionPicker =
        RandomActionPicker(random = Random(seed))

    /** Off is the default, and an event with no group must come back exactly as it went in. */
    @Test
    fun withoutAnyGroup_theListIsUntouched() {
        val actions: List<Action> = listOf(swipe(), click(), pause())

        assertEquals(actions, picker().pick(actions))
    }

    @Test
    fun emptyList_staysEmpty() {
        assertEquals(emptyList<Action>(), picker().pick(emptyList()))
    }

    /**
     * The case this was built for: `sut` is swipe, click, pause, and only the swipe varies.
     *
     * The click and the pause are shared, which is the whole reason this exists rather than two events -- splitting
     * the event would mean writing the click and the pause twice, and the day one copy is edited and the other is
     * not, the scenario plays two ways depending on a coin toss nobody remembers making.
     */
    @Test
    fun onlyTheGroupedActionsAreDrawnBetween_theSharedOnesAlwaysRun() {
        val swipeRight = swipe(group = 1)
        val swipeLeft = swipe(group = 1)
        val sharedClick = click()
        val sharedPause = pause()
        val actions = listOf(swipeRight, swipeLeft, sharedClick, sharedPause)

        repeat(SEEDS) { seed ->
            val picked = RandomActionPicker(random = Random(seed)).pick(actions)

            assertEquals("Seed $seed did not keep exactly one alternative", 3, picked.size)
            assertTrue("Seed $seed dropped the shared click", picked.contains(sharedClick))
            assertTrue("Seed $seed dropped the shared pause", picked.contains(sharedPause))
            assertEquals(
                "Seed $seed kept the wrong number of swipes",
                1,
                picked.count { action -> action === swipeRight || action === swipeLeft },
            )
        }
    }

    /** The survivor runs where its priority put it, not wherever the filter happened to leave it. */
    @Test
    fun theSurvivorKeepsItsPlaceInTheSequence() {
        val first = click()
        val alternativeA = swipe(group = 1)
        val alternativeB = swipe(group = 1)
        val last = pause()

        repeat(SEEDS) { seed ->
            val picked = RandomActionPicker(random = Random(seed)).pick(listOf(first, alternativeA, alternativeB, last))

            assertSame("Seed $seed moved the first action", first, picked[0])
            assertSame("Seed $seed moved the last action", last, picked[2])
        }
    }

    /** Over many executions the coin has to be a coin, not a preference for whichever was created first. */
    @Test
    fun overManyExecutions_everyAlternativeIsRun() {
        val alternativeA = swipe(group = 1)
        val alternativeB = swipe(group = 1)
        val actions = listOf(alternativeA, alternativeB)
        val picker = picker(seed = 42)
        var aWins = 0

        repeat(DRAWS) {
            if (picker.pick(actions).single() === alternativeA) aWins++
        }

        assertTrue("First alternative won $aWins/$DRAWS times", aWins in (DRAWS / 4)..(DRAWS * 3 / 4))
    }

    /** Three alternatives is not two: the reservoir has to stay uniform as the group grows. */
    @Test
    fun threeAlternatives_areDrawnEvenly() {
        val actions = listOf(click(group = 1), click(group = 1), click(group = 1))
        val picker = picker(seed = 7)
        val wins = IntArray(3)

        repeat(DRAWS * 3) {
            wins[actions.indexOf(picker.pick(actions).single())]++
        }

        val expected = DRAWS
        wins.forEachIndexed { index, count ->
            assertTrue("Alternative $index won $count times, expected around $expected", count in (expected / 2)..(expected * 3 / 2))
        }
    }

    /** Two groups in one event each get their own draw. */
    @Test
    fun groupsAreDrawnIndependently() {
        val actions = listOf(swipe(group = 1), swipe(group = 1), click(group = 2), click(group = 2))

        repeat(SEEDS) { seed ->
            val picked = RandomActionPicker(random = Random(seed)).pick(actions)

            assertEquals("Seed $seed", 2, picked.size)
            assertEquals("Seed $seed kept the wrong number from group 1", 1, picked.count { it.randomGroup == 1 })
            assertEquals("Seed $seed kept the wrong number from group 2", 1, picked.count { it.randomGroup == 2 })
        }
    }

    /** A group of one is not a lottery, and must not become a way of silently dropping an action. */
    @Test
    fun aGroupOfOne_alwaysRuns() {
        val lonely = click(group = 3)

        repeat(SEEDS) { seed ->
            assertEquals(listOf(lonely), RandomActionPicker(random = Random(seed)).pick(listOf(lonely)))
        }
    }

    /**
     * Grouping a gesture with a pause is how "do it only some of the time" is written.
     *
     * Worth pinning down because it is the one combination where the drawn alternative does nothing visible, and a
     * picker that quietly refused to draw a Pause would look like it was working.
     */
    @Test
    fun aGestureGroupedWithAPause_sometimesDoesNothing() {
        val theClick = click(group = 1)
        val doNothing = pause(group = 1)
        val actions = listOf(theClick, doNothing)
        val picker = picker(seed = 11)
        var clicked = 0

        repeat(DRAWS) {
            if (picker.pick(actions).single() === theClick) clicked++
        }

        assertTrue("Clicked $clicked/$DRAWS times", clicked in (DRAWS / 4)..(DRAWS * 3 / 4))
    }

    private companion object {
        private const val SEEDS = 50
        private const val DRAWS = 200
    }
}
