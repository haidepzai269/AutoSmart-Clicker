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
package com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live

import android.graphics.Point

/**
 * Where a gesture Action was enqueued for injection during a live debugging session.
 *
 * Enqueue time, not dispatch time: these are the pixels handed to the injection path. On a device where the gesture is
 * then dropped -- no root path and no accessibility service -- this still describes a press that never reached the
 * screen. That case already reports a degradation of its own.
 *
 * @param executionId a number that only ever goes up, so that two executions are never equal to each other.
 *                    It does not by itself make an execution undroppable; that is the delivery channel's job.
 * @param eventId identifies the Event the action belongs to, so a panel row can find its own coordinates.
 * @param actionId identifies the action within that Event.
 * @param points the pixels: one for a Click, start and end for a Swipe.
 */
data class DebugLiveActionExecution(
    val executionId: Long,
    val eventId: Long,
    val actionId: Long,
    val points: List<Point>,
)
