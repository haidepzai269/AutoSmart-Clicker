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
package com.buzbuz.smartautoclicker.core.processing.data.processor

import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP
import com.buzbuz.smartautoclicker.core.domain.model.action.Action

import kotlin.random.Random

/**
 * Keeps one action per random group and drops the rest, for one execution of an event.
 *
 * The counterpart of grouping whole events, for the case grouping events cannot serve: an event whose sequence is
 * mostly shared and where only one step varies. Splitting `swipe, click, pause` into two events to randomise the
 * swipe means writing the click and the pause twice, and the day one copy is edited and the other is not, the
 * scenario plays two different ways depending on a coin toss nobody remembers making.
 *
 * Unlike the event level draw, this one is redrawn on every execution and remembers nothing. There is no situation
 * lasting across frames to be consistent with here: an execution of an event starts, runs its actions and ends, so
 * every execution is a whole decision of its own.
 */
internal class RandomActionPicker(
    private val random: Random = Random(System.nanoTime()),
) {

    /**
     * @param actions the event's actions, in the order they are meant to run.
     * @return the same list minus the alternatives not drawn, order preserved.
     */
    fun pick(actions: List<Action>): List<Action> {
        // Overwhelmingly the common case, and it must cost nothing: this runs on every execution of every event.
        if (actions.none { action -> action.randomGroup != NO_RANDOM_GROUP }) return actions

        val winners: MutableMap<Int, Action> = HashMap()
        val counts: MutableMap<Int, Int> = HashMap()

        /*
         * Reservoir sampling, one pass, no intermediate lists per group. The nth member of a group replaces the
         * current winner with probability 1/n, which leaves every member equally likely without knowing in advance
         * how many there are.
         */
        actions.forEach { action ->
            val group = action.randomGroup
            if (group == NO_RANDOM_GROUP) return@forEach

            val seen = (counts[group] ?: 0) + 1
            counts[group] = seen
            if (seen == 1 || random.nextInt(seen) == 0) winners[group] = action
        }

        // Filtered rather than rebuilt, so the survivor keeps the place in the sequence its priority gave it.
        return actions.filter { action ->
            action.randomGroup == NO_RANDOM_GROUP || winners[action.randomGroup] === action
        }
    }
}
