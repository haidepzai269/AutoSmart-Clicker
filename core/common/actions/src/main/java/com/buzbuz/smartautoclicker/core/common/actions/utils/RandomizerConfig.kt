/*
 * Copyright (C) 2025 Kevin Buzeau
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

import com.buzbuz.smartautoclicker.core.common.actions.GESTURE_DURATION_MAX_VALUE

import kotlin.math.absoluteValue
import kotlin.math.roundToLong

internal const val MINIMUM_STROKE_DURATION_MS = 1L
internal const val MAXIMUM_STROKE_DURATION_MS = GESTURE_DURATION_MAX_VALUE

/**
 * Jitter applied around a requested position, in pixels.
 *
 * Absolute, unlike the duration one below, and deliberately so: a ratio here would scale with the
 * distance of the point from the origin of the screen, so the same button would be hit precisely
 * near the top left corner and missed entirely near the bottom right one.
 */
internal const val RANDOMIZATION_POSITION_MAX_OFFSET_PX = 5

/**
 * Jitter applied around a requested duration, as a ratio of that duration.
 *
 * A ratio rather than the fixed offset it replaces. An absolute offset is whatever share of the
 * value it happens to land on: the same 5ms that visibly varied a 30ms stroke moved a one second
 * pause by 0.3% of itself, and a five second one by 0.06%. The randomization is documented as
 * making the actions vary, and below a ratio it only did so for the shortest of them.
 */
internal const val RANDOMIZATION_DURATION_RATIO = 0.15

/** Floor of [randomizationDurationOffsetMs], so short durations keep the jitter the ratio alone rounds away. */
internal const val RANDOMIZATION_DURATION_MIN_OFFSET_MS = 5L

/** Ceiling of [randomizationDurationOffsetMs], so a pause counted in tens of seconds stays the pause that was asked for. */
internal const val RANDOMIZATION_DURATION_MAX_OFFSET_MS = 2_000L

/**
 * Jitter to draw the actual value of [durationMs] within, in milliseconds.
 *
 * Scaled by [InstallProfile], so this installation's delays do not share a distribution with every other copy running
 * the same scenario. The scale applies before the floor and ceiling, which stay fixed: they bound what the action still
 * means, and no installation gets to widen that.
 */
internal fun randomizationDurationOffsetMs(durationMs: Long): Long =
    (durationMs.absoluteValue * RANDOMIZATION_DURATION_RATIO * InstallProfile.durationScale)
        .roundToLong()
        .coerceIn(RANDOMIZATION_DURATION_MIN_OFFSET_MS, RANDOMIZATION_DURATION_MAX_OFFSET_MS)