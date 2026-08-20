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
import com.buzbuz.smartautoclicker.core.common.actions.utils.InstallProfile
import com.buzbuz.smartautoclicker.core.common.actions.utils.randomizationDurationOffsetMs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random


/**
 * Records the pixels a gesture path is actually built from.
 *
 * The jitter is applied here, inside the path helpers, and the resulting floats are never readable again once they are
 * inside a [Path]. A sink is the only way to learn where a gesture will really press without moving the jitter
 * somewhere else -- which would change how many values are drawn from the generator, and in which order, and therefore
 * change every gesture the app injects.
 *
 * Null unless something is listening, so a run with debugging off allocates nothing.
 */
typealias GesturePointSink = MutableList<Point>

/**
 * Record a pixel the way [safeMoveTo] and [safeLineTo] will use it.
 *
 * Clamped, because they clamp: the jitter reaches as far as `value - offset`, so a click configured within the jitter
 * radius of the left or top edge draws a negative coordinate that the path silently pulls back to zero. Reporting the
 * raw draw would name a pixel that was never pressed, and put its marker off-canvas.
 */
private fun GesturePointSink?.record(x: Int, y: Int) {
    this?.add(Point(max(0, x), max(0, y)))
}

fun Path.moveTo(position: Point, random: Random?, sink: GesturePointSink? = null) {
    if (random == null) {
        sink.record(position.x, position.y)
        safeMoveTo(position.x, position.y)
    } else {
        // Drawn in this order, and only these two: see the note on GesturePointSink.
        val x = random.nextIntInOffset(position.x, InstallProfile.positionOffsetPx())
        val y = random.nextIntInOffset(position.y, InstallProfile.positionOffsetPx())
        sink.record(x, y)
        safeMoveTo(x, y)
    }
}

fun Path.line(from: Point?, to: Point?, random: Random?, sink: GesturePointSink? = null) {
    if (from == null || to == null) return
    moveTo(from, random, sink)
    lineTo(to, random, sink)
}

fun Path.curve(from: Point?, to: Point?, random: Random?, sink: GesturePointSink? = null) {
    if (from == null || to == null) return
    moveTo(from, random, sink)
    val dx = (to.x - from.x).toFloat()
    val dy = (to.y - from.y).toFloat()
    val len = hypot(dx, dy).coerceAtLeast(1f)
    val cpX = ((from.x + to.x) / 2f - dy / len * len * 0.25f).coerceAtLeast(0f)
    val cpY = ((from.y + to.y) / 2f + dx / len * len * 0.25f).coerceAtLeast(0f)
    val endX = to.x.toFloat().coerceAtLeast(0f)
    val endY = to.y.toFloat().coerceAtLeast(0f)
    quadTo(cpX, cpY, endX, endY)
    // Unjittered on purpose: quadTo receives the raw destination, so that is the pixel this curve ends on.
    sink.record(endX.toInt(), endY.toInt())
}

fun Path.zigzag(from: Point?, to: Point?, random: Random?, sink: GesturePointSink? = null) {
    if (from == null || to == null) return
    val steps = 6
    val amplitude = 50
    moveTo(from, random, sink)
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
                     (baseY + perpY * amplitude * sign).toInt().coerceAtLeast(0)), random, sink)
    }
}

fun Path.bounce(from: Point?, to: Point?, random: Random?, sink: GesturePointSink? = null) {
    if (from == null || to == null) return
    moveTo(from, random, sink)
    val overshootX = (to.x + (to.x - from.x) * 0.2f).toInt().coerceAtLeast(0)
    val overshootY = (to.y + (to.y - from.y) * 0.2f).toInt().coerceAtLeast(0)
    lineTo(Point(overshootX, overshootY), random, sink)
    lineTo(to, random, sink)
}

private fun Path.lineTo(position: Point, random: Random?, sink: GesturePointSink? = null) {
    if (random == null) {
        sink.record(position.x, position.y)
        safeLineTo(position.x, position.y)
    } else {
        val x = random.nextIntInOffset(position.x, InstallProfile.positionOffsetPx())
        val y = random.nextIntInOffset(position.y, InstallProfile.positionOffsetPx())
        sink.record(x, y)
        safeLineTo(x, y)
    }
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
    (random?.nextLongInOffset(durationMs, randomizationDurationOffsetMs(durationMs)) ?: durationMs)
        .toNormalizedStrokeDurationMs()

private fun Long.toNormalizedStrokeStartTime(): Long =
    max(0, this)

private fun Long.toNormalizedStrokeDurationMs(): Long =
    max(MINIMUM_STROKE_DURATION_MS, min(MAXIMUM_STROKE_DURATION_MS, this))
