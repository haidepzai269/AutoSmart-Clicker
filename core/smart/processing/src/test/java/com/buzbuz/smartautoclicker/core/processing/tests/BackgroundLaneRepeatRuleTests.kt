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

import android.graphics.Point

import com.buzbuz.smartautoclicker.core.base.identifier.Identifier
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.GestureMode
import com.buzbuz.smartautoclicker.core.domain.model.action.Pause
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.processing.data.processor.lane.backgroundLaneRepeats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What "run in background" does to the number of times a sequence fires.
 *
 * Moving an event off the ordered loop is supposed to change *where* its actions run, not *how many times*. Before
 * this rule existed the lane had only two behaviours -- hold one contact forever, or replay the whole list forever --
 * and neither fits an ordinary event: a two action sequence lost its second action to the first, and got fired
 * endlessly by the second, for as long as its condition stayed on screen.
 */
class BackgroundLaneRepeatRuleTests {

    @Test
    fun singleClicks_runOncePerDetection() {
        assertFalse(backgroundLaneRepeats(listOf(click(1, GestureMode.SINGLE))))
    }

    /** The case that prompted the rule: a long press followed by a tap, both plain single clicks. */
    @Test
    fun aSequenceOfSingleClicks_runsOncePerDetection() {
        assertFalse(
            backgroundLaneRepeats(
                listOf(
                    click(1, GestureMode.SINGLE, pressDuration = 5_000L),
                    click(2, GestureMode.SINGLE, pressDuration = 50L),
                )
            )
        )
    }

    @Test
    fun spamClick_repeats() {
        assertTrue(backgroundLaneRepeats(listOf(click(1, GestureMode.SPAM))))
    }

    @Test
    fun spamSwipe_repeats() {
        assertTrue(backgroundLaneRepeats(listOf(swipe(1, GestureMode.SPAM))))
    }

    /** One spam action is enough: the user asked for a repeat somewhere in the list. */
    @Test
    fun oneSpamAmongSingles_repeats() {
        assertTrue(
            backgroundLaneRepeats(
                listOf(click(1, GestureMode.SINGLE), click(2, GestureMode.SPAM), click(3, GestureMode.SINGLE))
            )
        )
    }

    /** Hold is handled by the held contact path; it must not also be read as a request to replay. */
    @Test
    fun holdClick_doesNotRepeat() {
        assertFalse(backgroundLaneRepeats(listOf(click(1, GestureMode.HOLD))))
    }

    @Test
    fun actionsWithNoGestureMode_doNotRepeat() {
        assertFalse(backgroundLaneRepeats(listOf(pause(1))))
    }

    @Test
    fun noActions_doesNotRepeat() {
        assertFalse(backgroundLaneRepeats(emptyList()))
    }

    private fun click(id: Long, mode: GestureMode, pressDuration: Long? = 50L): Click = Click(
        id = Identifier(databaseId = id),
        eventId = EVENT_ID,
        name = "Click",
        priority = 0,
        pressDuration = pressDuration,
        positionType = Click.PositionType.USER_SELECTED,
        position = Point(10, 10),
        clickOnConditionId = null,
        gestureMode = mode,
    )

    private fun swipe(id: Long, mode: GestureMode): Swipe = Swipe(
        id = Identifier(databaseId = id),
        eventId = EVENT_ID,
        name = "Swipe",
        priority = 0,
        swipeDuration = 100L,
        from = Point(0, 0),
        to = Point(10, 10),
        gestureMode = mode,
    )

    private fun pause(id: Long): Pause = Pause(
        id = Identifier(databaseId = id),
        eventId = EVENT_ID,
        name = "Pause",
        priority = 0,
        pauseDuration = 100L,
    )

    private companion object {
        private val EVENT_ID = Identifier(databaseId = 42L)
    }
}
