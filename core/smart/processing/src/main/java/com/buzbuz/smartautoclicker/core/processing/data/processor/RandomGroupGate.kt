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

import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP

import kotlin.random.Random

/**
 * Lets exactly one of a set of interchangeable events act.
 *
 * Two events in the same group answer the same situation two different ways. Without this the ordered loop always
 * runs whichever of them has the lower priority and the other one may as well not exist, which is why the only way to
 * have both today is to write both and switch one off by hand -- a choice made once, at configuration time, instead
 * of a choice made each time the situation comes up.
 *
 * The draw is per *appearance*, not per pass. A pass costs a few hundred milliseconds and a menu or a penalty screen
 * stays up for many of them; redrawing on every frame would pick a different alternative several times while the same
 * thing is still on screen, which is not one player choosing between two plays but two players fighting over the
 * controls. The winner is therefore kept until a whole pass goes by with no member of the group fulfilled -- the
 * situation ended -- and the next appearance draws again.
 */
internal class RandomGroupGate(
    imageEvents: List<ImageEvent>,
    private val isEventEnabled: (Long) -> Boolean = { true },
    private val random: Random = Random(System.nanoTime()),
) {

    /** Every event of each group, whether enabled or not: the enabled check has to be asked at draw time. */
    private val membersByGroup: Map<Int, List<Long>> = imageEvents
        .filter { event -> event.randomGroup != NO_RANDOM_GROUP }
        .groupBy(
            keySelector = { event -> event.randomGroup },
            valueTransform = { event -> event.id.databaseId },
        )

    /** The alternative currently chosen for each group. Survives passes; cleared when the situation ends. */
    private val winners: MutableMap<Int, Long> = HashMap()

    /** Members already looked at during this pass and found not fulfilled, so a draw does not land on them. */
    private val absentThisPass: MutableMap<Int, MutableSet<Long>> = HashMap()
    /** Groups with at least one fulfilled member during this pass. */
    private val presentThisPass: MutableSet<Int> = HashSet()

    /** True when no event of the scenario is grouped, which lets the caller skip the whole thing. */
    fun isEmpty(): Boolean = membersByGroup.isEmpty()

    fun onPassStarted() {
        absentThisPass.clear()
        presentThisPass.clear()
    }

    /**
     * Whether this event is the alternative allowed to act.
     *
     * Must be called for *every* member of a group evaluated during the pass, fulfilled or not: an unfulfilled member
     * is what tells the gate not to hand the situation to something that is not on screen.
     *
     * @param groupId the group of the event, [NO_RANDOM_GROUP] for an ungrouped one.
     * @param eventId the event being considered.
     * @param fulfilled whether its conditions are met on this pass.
     */
    fun canAct(groupId: Int, eventId: Long, fulfilled: Boolean): Boolean {
        if (groupId == NO_RANDOM_GROUP) return fulfilled

        if (!fulfilled) {
            absentThisPass.getOrPut(groupId, ::HashSet).add(eventId)
            return false
        }

        presentThisPass.add(groupId)

        val winner = winners[groupId] ?: draw(groupId, eventId).also { drawn -> winners[groupId] = drawn }
        return winner == eventId
    }

    /**
     * Forget the choice of every group whose situation is over.
     *
     * A group nobody saw this pass is a group whose screen has gone, so the next appearance is a new decision. One
     * still on screen keeps its winner: the same alternative answers it for as long as it lasts.
     */
    fun onPassCompleted() {
        if (winners.isEmpty()) return
        winners.keys.retainAll(presentThisPass)
    }

    /** Forget everything, for a scenario that stops. */
    fun reset() {
        winners.clear()
        absentThisPass.clear()
        presentThisPass.clear()
    }

    /**
     * Pick one alternative among those that could still act.
     *
     * Candidates are the enabled members not already ruled out this pass. Members not looked at yet are candidates:
     * they sit further down the ordered loop and their turn has not come, and excluding them would hand the situation
     * to whichever alternative the user happened to place first -- the exact bias this exists to remove.
     *
     * Uniform, deliberately, and with no memory of the previous draw. Alternating or under-repeating is what a person
     * does and it is precisely what makes a penalty taker readable; against anything that watches, an even coin is
     * the one thing that cannot be anticipated.
     */
    private fun draw(groupId: Int, fallback: Long): Long {
        val candidates = membersByGroup[groupId]
            ?.filter { memberId -> isEventEnabled(memberId) && absentThisPass[groupId]?.contains(memberId) != true }

        if (candidates.isNullOrEmpty()) return fallback
        return candidates[random.nextInt(candidates.size)]
    }
}
