/*
 * Copyright (C) 2024 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.core.domain.model.action

import android.graphics.Point
import com.buzbuz.smartautoclicker.core.base.identifier.Identifier
import com.buzbuz.smartautoclicker.core.database.entity.SwipePositionType as DbSwipePositionType
import com.buzbuz.smartautoclicker.core.database.entity.SwipeType as DbSwipeType
import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP

/**
 * Swipe action.
 *
 * @param id the unique identifier for the action.
 * @param eventId the identifier of the event for this action.
 * @param name the name of the action.
 * @param swipeDuration the duration between the swipe start and end in milliseconds.
 * @param from the x position of the swipe start.
 * @param to the x position of the swipe end.
 * @param swipeType the type of path drawn between from and to.
 */
data class Swipe(
    override val id: Identifier,
    override val eventId: Identifier,
    override val name: String? = null,
    override var priority: Int,
    val swipeDuration: Long? = null,
    val from: Point? = null,
    val to: Point? = null,
    val swipeType: SwipeType = SwipeType.LINEAR,
    val toPositionType: PositionType = PositionType.USER_SELECTED,
    val toConditionId: Identifier? = null,
    val fromZone: RandomZone? = null,
    val toZone: RandomZone? = null,
    val trackIndex: Int = DEFAULT_TRACK_INDEX,
    val gestureMode: GestureMode = GestureMode.SINGLE,
    override val randomGroup: Int = NO_RANDOM_GROUP,
) : Action() {

    enum class SwipeType {
        LINEAR,
        CURVE,
        ZIGZAG,
        BOUNCE;

        fun toEntity(): DbSwipeType = DbSwipeType.valueOf(name)
    }

    enum class PositionType {
        USER_SELECTED,
        ON_DETECTED_CONDITION;

        fun toEntity(): DbSwipePositionType = DbSwipePositionType.valueOf(name)
    }

    override fun isComplete(): Boolean {
        if (!super.isComplete()) return false
        if (gestureMode.needsDuration && swipeDuration == null) return false
        if (from == null && fromZone == null) return false
        return when (toPositionType) {
            PositionType.USER_SELECTED -> to != null || toZone != null
            PositionType.ON_DETECTED_CONDITION -> true
        }
    }

    override fun hashCodeNoIds(): Int =
        name.hashCode() + swipeDuration.hashCode() + from.hashCode() + to.hashCode() +
                swipeType.hashCode() + toPositionType.hashCode() + toConditionId.hashCode() +
                fromZone.hashCode() + toZone.hashCode() + trackIndex.hashCode() + gestureMode.hashCode() +
                randomGroup.hashCode()

    override fun deepCopy(): Swipe = copy(name = "" + name)
}

private const val DEFAULT_TRACK_INDEX = 1
