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
package com.buzbuz.smartautoclicker.core.common.actions.gesture

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Point
import com.buzbuz.smartautoclicker.core.base.extensions.nextIntInOffset
import com.buzbuz.smartautoclicker.core.base.extensions.nextLongInOffset
import com.buzbuz.smartautoclicker.core.base.extensions.safeLineTo
import com.buzbuz.smartautoclicker.core.base.extensions.safeMoveTo
import com.buzbuz.smartautoclicker.core.common.actions.utils.MAXIMUM_STROKE_DURATION_MS
import com.buzbuz.smartautoclicker.core.common.actions.utils.MINIMUM_STROKE_DURATION_MS
import com.buzbuz.smartautoclicker.core.common.actions.utils.RANDOMIZATION_DURATION_MAX_OFFSET_MS
import com.buzbuz.smartautoclicker.core.common.actions.utils.RANDOMIZATION_POSITION_MAX_OFFSET_PX
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random


fun Path.moveTo(position: Point, random: Random?) {
    if (random == null) safeMoveTo(position.x, position.y)
    else safeMoveTo(
        random.nextIntInOffset(position.x, RANDOMIZATION_POSITION_MAX_OFFSET_PX),
        random.nextIntInOffset(position.y, RANDOMIZATION_POSITION_MAX_OFFSET_PX),
    )
}

fun Path.line(from: Point?, to: Point?, random: Random?) {
    if (from == null || to == null) return
    moveTo(from, random)
    lineTo(to, random)
}

fun Path.curve(from: Point?, to: Point?, random: Random?) {
    if (from == null || to == null) return
    moveTo(from, random)
    val dx = (to.x - from.x).toFloat()
    val dy = (to.y - from.y).toFloat()
    val len = hypot(dx, dy).coerceAtLeast(1f)
    val cpX = ((from.x + to.x) / 2f - dy / len * len * 0.25f).coerceAtLeast(0f)
    val cpY = ((from.y + to.y) / 2f + dx / len * len * 0.25f).coerceAtLeast(0f)
    quadTo(cpX, cpY, to.x.toFloat().coerceAtLeast(0f), to.y.toFloat().coerceAtLeast(0f))
}

fun Path.zigzag(from: Point?, to: Point?, random: Random?) {
    if (from == null || to == null) return
    val steps = 6
    val amplitude = 50
    moveTo(from, random)
    val dx = (to.x - from.x).toFloat()
    val dy = (to.y - from.y).toFloat()
    val len = hypot(dx, dy).coerceAtLeast(1f)
    val perpX = -dy / len
    val perpY = dx / len
    for (i in 1..steps) {
        val t = i.toFloat() / steps
        val baseX = from.x + dx * t
        val baseY = from.y + dy * t
        val sign = if (i % 2 == 0) 1f else -1f
        lineTo(Point((baseX + perpX * amplitude * sign).toInt().coerceAtLeast(0),
                     (baseY + perpY * amplitude * sign).toInt().coerceAtLeast(0)), random)
    }
}

fun Path.bounce(from: Point?, to: Point?, random: Random?) {
    if (from == null || to == null) return
    moveTo(from, random)
    val overshootX = (to.x + (to.x - from.x) * 0.2f).toInt().coerceAtLeast(0)
    val overshootY = (to.y + (to.y - from.y) * 0.2f).toInt().coerceAtLeast(0)
    lineTo(Point(overshootX, overshootY), random)
    lineTo(to, random)
}

private fun Path.lineTo(position: Point, random: Random?) {
    if (random == null) safeLineTo(position.x, position.y)
    else safeLineTo(
        random.nextIntInOffset(position.x, RANDOMIZATION_POSITION_MAX_OFFSET_PX),
        random.nextIntInOffset(position.y, RANDOMIZATION_POSITION_MAX_OFFSET_PX),
    )
}

fun GestureDescription.Builder.buildSingleStroke(
    path: Path,
    durationMs: Long,
    startTime: Long = 0,
    random: Random?,
): GestureDescription {
    addSingleStroke(path, durationMs, startTime, random)
    return build()
}

fun GestureDescription.Builder.addSingleStroke(
    path: Path,
    durationMs: Long,
    startTime: Long = 0,
    random: Random?,
): Long {
    val actualDurationMs = getActualStrokeDuration(durationMs, random)

    try {
        addStroke(
            GestureDescription.StrokeDescription(
                path,
                startTime.toNormalizedStrokeStartTime(),
                actualDurationMs.toNormalizedStrokeDurationMs(),
            )
        )
    } catch (ex: IllegalStateException) {
        throw IllegalStateException("Invalid gesture; Duration=$durationMs", ex)
    } catch (ex: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid gesture; Duration=$durationMs", ex)
    }

    return actualDurationMs
}

internal fun getActualStrokeDuration(durationMs: Long, random: Random?): Long =
    (random?.nextLongInOffset(durationMs, RANDOMIZATION_DURATION_MAX_OFFSET_MS) ?: durationMs)
        .toNormalizedStrokeDurationMs()

private fun Long.toNormalizedStrokeStartTime(): Long =
    max(0, this)

private fun Long.toNormalizedStrokeDurationMs(): Long =
    max(MINIMUM_STROKE_DURATION_MS, min(MAXIMUM_STROKE_DURATION_MS, this))
