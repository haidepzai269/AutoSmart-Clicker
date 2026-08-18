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
package com.buzbuz.smartautoclicker.core.domain.model.action

import com.buzbuz.smartautoclicker.core.database.entity.GestureMode as GestureModeEntity

/**
 * How long a click or a swipe touches the screen.
 *
 * [SPAM] and [HOLD] end with the condition that triggered them rather than after a
 * duration, so they ask nothing of the user: a duration typed once and replayed
 * unchanged for hours is the plainest signature an injected stream can carry, and
 * the injection profile draws better values than a text field can.
 */
enum class GestureMode {
    /** One press and release, lasting the configured duration. */
    SINGLE,
    /** Repeated presses for as long as the condition holds. */
    SPAM,
    /** A single press that is not released while the condition holds. */
    HOLD;

    /** Whether the user has to provide a duration for this mode. */
    val needsDuration: Boolean
        get() = this == SINGLE

    fun toEntity(): GestureModeEntity = GestureModeEntity.valueOf(name)
}

/** Rows written before the mode existed hold no value, and were all single presses. */
fun GestureModeEntity?.toDomainGestureMode(): GestureMode =
    if (this == null) GestureMode.SINGLE else GestureMode.valueOf(name)
