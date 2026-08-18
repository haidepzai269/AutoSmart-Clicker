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
package com.buzbuz.smartautoclicker.core.common.rootinput.script

import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF

import kotlin.math.roundToInt

/**
 * Reads an accessibility stroke geometry, so the scripter can sample it at its own
 * pace instead of letting the system interpolate it.
 */
internal class PathTouchPath(path: Path) : TouchPath {

    private val measure = PathMeasure(path, false)
    private val coordinates = FloatArray(2)

    /** Center of the path, used when it has no length: a click is a single point. */
    private val center: TouchPoint

    val lengthPx: Float = measure.length

    init {
        val bounds = RectF()
        @Suppress("DEPRECATION")
        path.computeBounds(bounds, true)
        center = TouchPoint(bounds.centerX().roundToInt(), bounds.centerY().roundToInt())
    }

    override fun pointAt(progress: Float): TouchPoint {
        if (lengthPx <= 0f) return center

        return if (measure.getPosTan(lengthPx * progress.coerceIn(0f, 1f), coordinates, null)) {
            TouchPoint(coordinates[0].roundToInt(), coordinates[1].roundToInt())
        } else {
            center
        }
    }
}
